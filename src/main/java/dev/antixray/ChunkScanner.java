package dev.antixray;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;

/**
 * Findet in einem ChunkSnapshot alle versteckbaren Blöcke, die vollständig
 * von undurchsichtigen Blöcken umgeben sind. Läuft asynchron.
 */
final class ChunkScanner {

    private ChunkScanner() {}

    /**
     * @param snaps 3x3-Raster: snaps[1][1] ist der Chunk selbst, [0][1] ist x-1, [2][1] x+1,
     *              [1][0] z-1, [1][2] z+1. Nicht geladene Nachbarn sind null.
     * @return gepackte Blockpositionen (siehe {@link BlockKey})
     */
    static long[] scan(ChunkSnapshot[][] snaps, int chunkX, int chunkZ,
                       int minY, int worldMaxY, Settings.Env env) {
        ChunkSnapshot self = snaps[1][1];
        int top = Math.min(env.maxY, worldMaxY - 1);
        LongList out = new LongList();
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;

        for (int y = minY; y <= top; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    Material m = self.getBlockType(x, y, z);
                    if (!env.isHidden(m)) continue;
                    if (isEnclosed(snaps, x, y, z, minY, worldMaxY, env)) {
                        out.add(BlockKey.pack(baseX + x, y, baseZ + z));
                    }
                }
            }
        }
        return out.toArray();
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
