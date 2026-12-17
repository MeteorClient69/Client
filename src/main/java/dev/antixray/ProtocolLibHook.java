package dev.antixray;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Erkennt mit ProtocolLib exakt, wann ein Chunk-Paket an einen Spieler geht,
 * und maskiert den Chunk direkt danach. Wird nur geladen, wenn ProtocolLib da ist.
 */
final class ProtocolLibHook {

    private final AntiXrayPlugin plugin;
    private PacketAdapter adapter;

    ProtocolLibHook(AntiXrayPlugin plugin) {
        this.plugin = plugin;
    }

    void register(MaskManager masks) {
        adapter = new PacketAdapter(plugin, ListenerPriority.MONITOR, PacketType.Play.Server.MAP_CHUNK) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (event.isCancelled() || event.isPlayerTemporary()) return;
                Player player = event.getPlayer();
                int cx = event.getPacket().getIntegers().read(0);
                int cz = event.getPacket().getIntegers().read(1);
                // Nächster Tick auf dem Haupt-Thread: unser Paket geht garantiert nach dem Chunk raus.
                Bukkit.getScheduler().runTask(plugin, () -> {
                    World world = player.getWorld();
                    masks.maskChunk(player, world, cx, cz);
                });
            }
        };
        ProtocolLibrary.getProtocolManager().addPacketListener(adapter);
    }

    void unregister() {
        if (adapter != null) {
            ProtocolLibrary.getProtocolManager().removePacketListener(adapter);
            adapter = null;
        }
    }
}
