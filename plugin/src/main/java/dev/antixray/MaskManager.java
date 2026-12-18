package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Merkt sich pro Spieler, welche Blöcke ihm als Stein (o.ä.) vorgetäuscht wurden,
 * und deckt sie auf, sobald er nah genug ist oder der Block freigelegt wird.
 * Alle Methoden außer dem asynchronen Scan laufen auf dem Haupt-Thread.
 */
final class MaskManager {

    /** Masken eines Spielers in einer Welt. */
    private static final class PlayerMasks {
        final UUID world;
        final Map<Long, Set<Long>> byChunk = new HashMap<>();

        PlayerMasks(UUID world) {
            this.world = world;
        }

        int size() {
            int n = 0;
            for (Set<Long> s : byChunk.values()) n += s.size();
            return n;
        }
    }

    private final AntiXrayPlugin plugin;
    private final Map<UUID, PlayerMasks> masks = new HashMap<>();

    MaskManager(AntiXrayPlugin plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- Maskieren

    /** Ein Chunk wurde (vermutlich) an den Spieler gesendet: Erze darin maskieren. */
    void maskChunk(Player player, World world, int chunkX, int chunkZ) {
        if (!player.isOnline() || !player.getWorld().equals(world)) return;
        if (player.hasPermission("antixray.bypass") || plugin.isBypassed(player.getName())) return;
        Settings.Env env = plugin.settings().forWorld(world);
        if (env == null || !world.isChunkLoaded(chunkX, chunkZ)) return;

        ChunkSnapshot[][] snaps = new ChunkSnapshot[3][3];
        snaps[1][1] = world.getChunkAt(chunkX, chunkZ).getChunkSnapshot(false, false, false);
        snaps[0][1] = neighbour(world, chunkX - 1, chunkZ);
        snaps[2][1] = neighbour(world, chunkX + 1, chunkZ);
        snaps[1][0] = neighbour(world, chunkX, chunkZ - 1);
        snaps[1][2] = neighbour(world, chunkX, chunkZ + 1);

        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        UUID playerId = player.getUniqueId();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            ChunkScanner.Result res = ChunkScanner.scan(snaps, chunkX, chunkZ, minY, maxY, env);
            if (res.isEmpty()) return;
            Bukkit.getScheduler().runTask(plugin, () -> applyMask(playerId, world, chunkX, chunkZ, res, env));
        });
    }

    private static ChunkSnapshot neighbour(World world, int x, int z) {
        return world.isChunkLoaded(x, z) ? world.getChunkAt(x, z).getChunkSnapshot(false, false, false) : null;
    }

    private void applyMask(UUID playerId, World world, int chunkX, int chunkZ,
                           ChunkScanner.Result res, Settings.Env env) {
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.getWorld().equals(world)) return;

        Location loc = player.getLocation();
        int px = loc.getBlockX(), py = loc.getBlockY(), pz = loc.getBlockZ();
        int r = plugin.settings().revealRadius;

        PlayerMasks pm = masksFor(player);
        Set<Long> set = new HashSet<>();
        List<BlockState> changes = new ArrayList<>();

        // Echte Erze verstecken (durch Stein ersetzen).
        for (long key : res.hide) {
            int x = BlockKey.x(key), y = BlockKey.y(key), z = BlockKey.z(key);
            if (within(x, y, z, px, py, pz, r)) continue; // in der Nähe sichtbar lassen
            Block block = world.getBlockAt(x, y, z);
            if (!env.isHidden(block.getType())) continue;   // hat sich seit dem Scan geändert
            if (!enclosedNow(block, env)) continue;
            BlockState fake = block.getState();
            fake.setBlockData(env.fakeFor(block.getType(), y));
            changes.add(fake);
            set.add(key);
        }

        // Fake-Erze vortäuschen (Stein -> Erz, nur für diesen Spieler).
        for (int i = 0; i < res.fake.length; i++) {
            long key = res.fake[i];
            int x = BlockKey.x(key), y = BlockKey.y(key), z = BlockKey.z(key);
            if (within(x, y, z, px, py, pz, r)) continue; // in der Nähe nicht vortäuschen
            Block block = world.getBlockAt(x, y, z);
            if (!env.isStoneLike(block.getType())) continue; // hat sich seit dem Scan geändert
            if (!enclosedNow(block, env)) continue;
            BlockState fake = block.getState();
            fake.setBlockData(res.fakeData[i]);
            changes.add(fake);
            set.add(key);
        }

        if (set.isEmpty()) return;
        pm.byChunk.put(BlockKey.chunk(chunkX, chunkZ), set);
        player.sendBlockChanges(changes);
    }

    /** Nachprüfung auf dem Haupt-Thread, falls sich seit dem Snapshot etwas geändert hat. */
    private static boolean enclosedNow(Block b, Settings.Env env) {
        World w = b.getWorld();
        for (int[] d : DIRS) {
            int x = b.getX() + d[0], y = b.getY() + d[1], z = b.getZ() + d[2];
            if (y < w.getMinHeight() || y >= w.getMaxHeight()) return false;
            if (!w.isChunkLoaded(x >> 4, z >> 4)) return false;
            Material t = w.getBlockAt(x, y, z).getType();
            if (!t.isOccluding() && !env.isHidden(t)) return false;
        }
        return true;
    }

    private PlayerMasks masksFor(Player player) {
        UUID worldId = player.getWorld().getUID();
        PlayerMasks pm = masks.get(player.getUniqueId());
        if (pm == null || !pm.world.equals(worldId)) {
            pm = new PlayerMasks(worldId);
            masks.put(player.getUniqueId(), pm);
        }
        return pm;
    }

    // ---------------------------------------------------------------- Aufdecken

    private static final int[][] DIRS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    /** Regelmäßig: Blöcke in der Nähe des Spielers aufdecken, ferne Chunks vergessen. */
    void tick() {
        int r = plugin.settings().revealRadius;
        int forgetDist = Bukkit.getViewDistance() + 3;

        Iterator<Map.Entry<UUID, PlayerMasks>> it = masks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, PlayerMasks> e = it.next();
            Player player = Bukkit.getPlayer(e.getKey());
            PlayerMasks pm = e.getValue();
            if (player == null || !player.getWorld().getUID().equals(pm.world)) {
                it.remove();
                continue;
            }
            World world = player.getWorld();
            Location loc = player.getLocation();
            int px = loc.getBlockX(), py = loc.getBlockY(), pz = loc.getBlockZ();
            int pcx = px >> 4, pcz = pz >> 4;

            // Ferne Chunks: Client hat sie entladen, Maske verwerfen.
            pm.byChunk.keySet().removeIf(ck ->
                    Math.abs(BlockKey.chunkX(ck) - pcx) > forgetDist
                            || Math.abs(BlockKey.chunkZ(ck) - pcz) > forgetDist);

            List<BlockState> reveal = new ArrayList<>();
            for (int cx = (px - r) >> 4; cx <= (px + r) >> 4; cx++) {
                for (int cz = (pz - r) >> 4; cz <= (pz + r) >> 4; cz++) {
                    Set<Long> set = pm.byChunk.get(BlockKey.chunk(cx, cz));
                    if (set == null) continue;
                    Iterator<Long> bit = set.iterator();
                    while (bit.hasNext()) {
                        long key = bit.next();
                        int x = BlockKey.x(key), y = BlockKey.y(key), z = BlockKey.z(key);
                        if (within(x, y, z, px, py, pz, r)) {
                            bit.remove();
                            reveal.add(world.getBlockAt(x, y, z).getState());
                        }
                    }
                    if (set.isEmpty()) pm.byChunk.remove(BlockKey.chunk(cx, cz));
                }
            }
            if (!reveal.isEmpty()) player.sendBlockChanges(reveal);
            if (pm.byChunk.isEmpty()) it.remove();
        }
    }

    /**
     * Ein Block hat sich geändert (abgebaut, Explosion, ...). Er selbst und seine
     * Nachbarn werden für alle Spieler aufgedeckt, die sie maskiert haben.
     */
    void revealAround(Block block) {
        revealAround(List.of(block));
    }

    void revealAround(Iterable<Block> blocks) {
        if (masks.isEmpty()) return;
        Map<Player, List<BlockState>> toSend = new HashMap<>();
        for (Block b : blocks) {
            World world = b.getWorld();
            UUID worldId = world.getUID();
            revealSingle(b, worldId, toSend);
            for (int[] d : DIRS) {
                revealSingle(b.getRelative(d[0], d[1], d[2]), worldId, toSend);
            }
        }
        // Eine Tick später senden, damit die echte Blockänderung schon durch ist.
        if (!toSend.isEmpty()) {
            Bukkit.getScheduler().runTask(plugin, () -> toSend.forEach((p, states) -> {
                if (!p.isOnline()) return;
                List<BlockState> fresh = new ArrayList<>(states.size());
                for (BlockState s : states) fresh.add(s.getBlock().getState());
                p.sendBlockChanges(fresh);
            }));
        }
    }

    private void revealSingle(Block b, UUID worldId, Map<Player, List<BlockState>> toSend) {
        long chunkKey = BlockKey.chunk(b.getX() >> 4, b.getZ() >> 4);
        long key = BlockKey.pack(b.getX(), b.getY(), b.getZ());
        for (Map.Entry<UUID, PlayerMasks> e : masks.entrySet()) {
            PlayerMasks pm = e.getValue();
            if (!pm.world.equals(worldId)) continue;
            Set<Long> set = pm.byChunk.get(chunkKey);
            if (set == null || !set.remove(key)) continue;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) toSend.computeIfAbsent(p, k -> new ArrayList<>()).add(b.getState());
        }
    }

    /** Alles für einen Spieler aufdecken (z.B. nach Bypass-Rechtevergabe). */
    void revealAll(Player player) {
        PlayerMasks pm = masks.remove(player.getUniqueId());
        if (pm == null || !player.getWorld().getUID().equals(pm.world)) return;
        World world = player.getWorld();
        List<BlockState> states = new ArrayList<>();
        for (Map.Entry<Long, Set<Long>> e : pm.byChunk.entrySet()) {
            if (!world.isChunkLoaded(BlockKey.chunkX(e.getKey()), BlockKey.chunkZ(e.getKey()))) continue;
            for (long key : e.getValue()) {
                states.add(world.getBlockAt(BlockKey.x(key), BlockKey.y(key), BlockKey.z(key)).getState());
            }
        }
        if (!states.isEmpty()) player.sendBlockChanges(states);
    }

    void forget(Player player) {
        masks.remove(player.getUniqueId());
    }

    void clear() {
        masks.clear();
    }

    int maskedCount() {
        int n = 0;
        for (PlayerMasks pm : masks.values()) n += pm.size();
        return n;
    }

    private static boolean within(int x, int y, int z, int px, int py, int pz, int r) {
        return Math.abs(x - px) <= r && Math.abs(y - py) <= r + 1 && Math.abs(z - pz) <= r;
    }
}
