package dev.antixray;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Random;

/**
 * Findet in einem ChunkSnapshot alle versteckbaren Blöcke (echte Erze, die
 * vollständig von undurchsichtigen Blöcken umgeben sind) und erzeugt zusätzlich
 * deterministische Fake-Erz-Adern in eingeschlossenem Füllstein. Läuft asynchron.
 */
final class ChunkScanner {

    private ChunkScanner() {}

    private static final long[] EMPTY = new long[0];
    private static final BlockData[] EMPTY_DATA = new BlockData[0];
    private static final long FAKE_SALT = 0x9E3779B97F4A7C15L;

    private static final int[] DIRX = {1, -1, 0, 0, 0, 0};
    private static final int[] DIRY = {0, 0, 1, -1, 0, 0};
    private static final int[] DIRZ = {0, 0, 0, 0, 1, -1};

    /** Ergebnis eines Scans: echte Erze zum Verstecken + Fake-Erze zum Vortäuschen. */
    static final class Result {
        final long[] hide;
        final long[] fake;
        final BlockData[] fakeData;

        Result(long[] hide, long[] fake, BlockData[] fakeData) {
            this.hide = hide;
            this.fake = fake;
            this.fakeData = fakeData;
        }

        boolean isEmpty() {
            return hide.length == 0 && fake.length == 0;
        }
    }

    /**
     * @param snaps 3x3-Raster: snaps[1][1] ist der Chunk selbst.
     */
    static Result scan(ChunkSnapshot[][] snaps, int chunkX, int chunkZ,
                       int minY, int worldMaxY, Settings.Env env) {
        ChunkSnapshot self = snaps[1][1];
        int top = Math.min(env.maxY, worldMaxY - 1);
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;

        ChunkScanner.LongList hide = new LongList();

        boolean doFake = env.canFake();
        Random rng = doFake ? new Random(chunkSeed(chunkX, chunkZ)) : null;
        // Reservoir deutlich größer als die Zielmenge ziehen (ohne teure Einschluss-
        // Prüfung); den Einschluss testen wir erst für die wenigen Saaten unten.
        int k2 = doFake ? Math.min(env.fakePerChunk * 4, 512) : 0;
        int[] resX = doFake ? new int[k2] : null;
        int[] resY = doFake ? new int[k2] : null;
        int[] resZ = doFake ? new int[k2] : null;
        int seen = 0, rsize = 0;

        for (int y = minY; y <= top; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    Material m = self.getBlockType(x, y, z);
                    if (env.isHidden(m)) {
                        if (isEnclosed(snaps, x, y, z, minY, worldMaxY, env)) {
                            hide.add(BlockKey.pack(baseX + x, y, baseZ + z));
                        }
                        continue;
                    }
                    if (doFake && env.isStoneLike(m)) {
                        seen++;
                        if (rsize < k2) {
                            resX[rsize] = x; resY[rsize] = y; resZ[rsize] = z; rsize++;
                        } else {
                            int j = rng.nextInt(seen);
                            if (j < k2) { resX[j] = x; resY[j] = y; resZ[j] = z; }
                        }
                    }
                }
            }
        }

        long[] hideArr = hide.toArray();
        if (!doFake || rsize == 0) {
            return new Result(hideArr, EMPTY, EMPTY_DATA);
        }

        HashSet<Long> placed = new HashSet<>();
        LongList fake = new LongList();
        ArrayList<BlockData> fakeData = new ArrayList<>();
        int budget = env.fakePerChunk;

        for (int i = 0; i < rsize && budget > 0; i++) {
            int sx = resX[i], sy = resY[i], sz = resZ[i];
            // Einschluss erst jetzt prüfen (nur für die Saaten).
            if (!isEnclosed(snaps, sx, sy, sz, minY, worldMaxY, env)) continue;
            long sk = BlockKey.pack(baseX + sx, sy, baseZ + sz);
            if (!placed.add(sk)) continue;
            boolean deep = sy < 0 || self.getBlockType(sx, sy, sz).name().startsWith("DEEPSLATE");
            BlockData data = env.pickFake(deep, rng);
            int vein = 1 + rng.nextInt(env.fakeMaxVein);

            fake.add(sk); fakeData.add(data); budget--;

            int cx = sx, cy = sy, cz = sz;
            for (int step = 1; step < vein && budget > 0; step++) {
                int dir = rng.nextInt(6);
                int nx = cx + DIRX[dir], ny = cy + DIRY[dir], nz = cz + DIRZ[dir];
                if (nx < 0 || nx > 15 || nz < 0 || nz > 15 || ny < minY || ny > top) break;
                Material nm = self.getBlockType(nx, ny, nz);
                if (!env.isStoneLike(nm)) break;
                if (!isEnclosed(snaps, nx, ny, nz, minY, worldMaxY, env)) break;
                long nk = BlockKey.pack(baseX + nx, ny, baseZ + nz);
                if (!placed.add(nk)) break;
                fake.add(nk); fakeData.add(data); budget--;
                cx = nx; cy = ny; cz = nz;
            }
        }

        // Fake-Strukturen (Höhlen, Spawner, Ancient City, Schätze, Unsinn).
        if (env.structures != null && env.structures.canUse()) {
            int want = env.structures.perChunk;
            int structBudget = Math.min(want * 50, 200);
            int made = 0;
            int off = rng.nextInt(Math.max(1, rsize));
            for (int t = 0; t < rsize && made < want && structBudget > 0; t++) {
                int i = (off + t) % rsize;
                int sx = resX[i], sy = resY[i], sz = resZ[i];
                long sk = BlockKey.pack(baseX + sx, sy, baseZ + sz);
                if (placed.contains(sk)) continue;
                if (!isEnclosed(snaps, sx, sy, sz, minY, worldMaxY, env)) continue;
                Settings.Feature f = env.structures.pick(rng);
                if (f.deepOnly && sy >= 0) continue;
                int size = Math.min(f.size(rng), structBudget);
                int n = growStructure(snaps, env, baseX, baseZ, sx, sy, sz, size, minY, top,
                        worldMaxY, placed, fake, fakeData, f, rng);
                if (n > 0) { made++; structBudget -= n; }
            }
        }

        // Fake-Layers: komplett gefüllte 1-Block-Scheiben, damit man nichts mehr durchblickt.
        if (env.layers != null && env.layers.canUse()) {
            int count = env.layers.perChunk;
            int layerBudget = Math.min(count * 256, 1024);
            int span = top - minY + 1;
            for (int li = 0; li < count && layerBudget > 0 && span > 0; li++) {
                int y = minY + rng.nextInt(span);
                Settings.Feature f = env.layers.pick(rng);
                if (f.deepOnly && y >= 0) continue;
                for (int z = 0; z < 16 && layerBudget > 0; z++) {
                    for (int x = 0; x < 16 && layerBudget > 0; x++) {
                        Material m = self.getBlockType(x, y, z);
                        if (!env.isStoneLike(m)) continue;
                        if (!isEnclosed(snaps, x, y, z, minY, worldMaxY, env)) continue;
                        long nk = BlockKey.pack(baseX + x, y, baseZ + z);
                        if (!placed.add(nk)) continue;
                        fake.add(nk);
                        fakeData.add(f.block(rng));
                        layerBudget--;
                    }
                }
            }
        }

        return new Result(hideArr, fake.toArray(), fakeData.toArray(new BlockData[0]));
    }

    /** Lässt eine Fake-Struktur als Blob aus eingeschlossenem Füllstein wachsen. */
    private static int growStructure(ChunkSnapshot[][] snaps, Settings.Env env, int baseX, int baseZ,
                                     int sx, int sy, int sz, int size, int minY, int top, int worldMaxY,
                                     HashSet<Long> placed, LongList fake, ArrayList<BlockData> fakeData,
                                     Settings.Feature f, Random rng) {
        long sk = BlockKey.pack(baseX + sx, sy, baseZ + sz);
        if (!placed.add(sk)) return 0;
        fake.add(sk);
        fakeData.add(f.block(rng));
        int count = 1;

        ChunkSnapshot self = snaps[1][1];
        java.util.ArrayDeque<int[]> frontier = new java.util.ArrayDeque<>();
        frontier.add(new int[]{sx, sy, sz});
        int[] order = {0, 1, 2, 3, 4, 5};

        while (count < size && !frontier.isEmpty()) {
            int[] c = frontier.poll();
            for (int a = 5; a > 0; a--) {
                int b = rng.nextInt(a + 1);
                int tmp = order[a]; order[a] = order[b]; order[b] = tmp;
            }
            for (int d : order) {
                int nx = c[0] + DIRX[d], ny = c[1] + DIRY[d], nz = c[2] + DIRZ[d];
                if (nx < 0 || nx > 15 || nz < 0 || nz > 15 || ny < minY || ny > top) continue;
                Material nm = self.getBlockType(nx, ny, nz);
                if (!env.isStoneLike(nm)) continue;
                if (!isEnclosed(snaps, nx, ny, nz, minY, worldMaxY, env)) continue;
                long nk = BlockKey.pack(baseX + nx, ny, baseZ + nz);
                if (!placed.add(nk)) continue;
                fake.add(nk);
                fakeData.add(f.block(rng));
                frontier.add(new int[]{nx, ny, nz});
                if (++count >= size) break;
            }
        }
        return count;
    }

    private static long chunkSeed(int cx, int cz) {
        return (cx * 341873128712L + cz * 132897987541L) ^ FAKE_SALT;
    }

    private static boolean isEnclosed(ChunkSnapshot[][] snaps, int x, int y, int z,
                                      int minY, int maxY, Settings.Env env) {
        return solid(snaps, x + 1, y, z, minY, maxY, env)
                && solid(snaps, x - 1, y, z, minY, maxY, env)
                && solid(snaps, x, y + 1, z, minY, maxY, env)
                && solid(snaps, x, y - 1, z, minY, maxY, env)
                && solid(snaps, x, y, z + 1, minY, maxY, env)
                && solid(snaps, x, y, z - 1, minY, maxY, env);
    }

    /** Gilt der Block als "verdeckend"? Unbekannte Blöcke zählen als offen (sicher). */
    private static boolean solid(ChunkSnapshot[][] snaps, int x, int y, int z,
                                 int minY, int maxY, Settings.Env env) {
        if (y < minY || y >= maxY) return false;
        int cx = 1, cz = 1;
        if (x < 0) { cx = 0; x += 16; } else if (x > 15) { cx = 2; x -= 16; }
        if (z < 0) { cz = 0; z += 16; } else if (z > 15) { cz = 2; z -= 16; }
        ChunkSnapshot s = snaps[cx][cz];
        if (s == null) return false;
        Material m = s.getBlockType(x, y, z);
        return m.isOccluding() || env.isHidden(m);
    }

    /** Minimale wachsende long-Liste ohne Boxing. */
    static final class LongList {
        private long[] data = new long[64];
        private int size;

        void add(long v) {
            if (size == data.length) {
                long[] n = new long[size * 2];
                System.arraycopy(data, 0, n, 0, size);
                data = n;
            }
            data[size++] = v;
        }

        long[] toArray() {
            long[] r = new long[size];
            System.arraycopy(data, 0, r, 0, size);
            return r;
        }
    }
}
