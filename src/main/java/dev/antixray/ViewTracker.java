package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reiner Spigot-Modus (ohne ProtocolLib): verfolgt, welche Chunks in die Sichtweite
 * eines Spielers kommen, und maskiert sie mehrfach mit Verzögerung, weil Spigot
 * Chunks gestaffelt sendet und eine zu frühe Maske vom Chunk überschrieben würde.
 */
final class ViewTracker {

    /** Verzögerungen (Ticks), nach denen ein neuer Chunk erneut maskiert wird. */
    private static final long[] DELAYS = {5L, 30L, 100L};

    private final AntiXrayPlugin plugin;
    private final MaskManager masks;
    private final Map<UUID, Set<Long>> known = new HashMap<>();
    private final Map<UUID, UUID> knownWorld = new HashMap<>();

    ViewTracker(AntiXrayPlugin plugin, MaskManager masks) {
        this.plugin = plugin;
        this.masks = masks;
    }

    void tick() {
        int view = Bukkit.getViewDistance();
        Set<UUID> online = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            online.add(id);
            World world = player.getWorld();
            if (!world.getUID().equals(knownWorld.get(id))) {
                known.remove(id);
                knownWorld.put(id, world.getUID());
            }
            if (plugin.settings().forWorld(world) == null) continue;

            Location loc = player.getLocation();
            int pcx = loc.getBlockX() >> 4, pcz = loc.getBlockZ() >> 4;
            Set<Long> previous = known.getOrDefault(id, Set.of());
            Set<Long> now = new HashSet<>();
            for (int cx = pcx - view; cx <= pcx + view; cx++) {
                for (int cz = pcz - view; cz <= pcz + view; cz++) {
                    long key = BlockKey.chunk(cx, cz);
                    now.add(key);
                    if (!previous.contains(key)) schedule(player, world, cx, cz);
                }
            }
            known.put(id, now);
        }
        known.keySet().retainAll(online);
        knownWorld.keySet().retainAll(online);
    }

    private void schedule(Player player, World world, int cx, int cz) {
        for (long delay : DELAYS) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> masks.maskChunk(player, world, cx, cz), delay);
        }
    }

    void reset() {
        known.clear();
        knownWorld.clear();
    }
}
