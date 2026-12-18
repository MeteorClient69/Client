package dev.antixray;

import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Sammelt, was Spieler im Spiel tun (Blöcke abbauen/setzen, Chat, Befehle,
 * Beitritt/Verlassen, Tod), als kurze Live-Meldungen. Das Plugin schickt sie
 * mit der Telemetrie ans Panel, wo sie als Live-Feed erscheinen. Nur aktiv,
 * wenn admin-panel.enabled und live-monitor.enabled gesetzt sind.
 */
final class ActionMonitor implements Listener {

    private final Queue<String> q = new ConcurrentLinkedQueue<>();
    private final boolean blocks, chat, commands, joins;

    ActionMonitor(AntiXrayPlugin plugin) {
        var c = plugin.getConfig();
        this.blocks = c.getBoolean("live-monitor.blocks", true);
        this.chat = c.getBoolean("live-monitor.chat", true);
        this.commands = c.getBoolean("live-monitor.commands", true);
        this.joins = c.getBoolean("live-monitor.joins", true);
    }

    private void add(String who, String kind, String text) {
        if (q.size() > 400) q.poll();
        q.add("{\"t\":" + System.currentTimeMillis() + ",\"who\":" + js(who)
                + ",\"kind\":" + js(kind) + ",\"text\":" + js(text) + "}");
    }

    private static String at(Location l) {
        return l == null ? "" : " (" + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + ")";
    }

    /** Baut das JSON-Array der gesammelten Ereignisse und leert die Queue. */
    String drain(int max) {
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        int n = 0;
        String s;
        while (n < max && (s = q.poll()) != null) {
            if (!first) b.append(',');
            first = false;
            b.append(s);
            n++;
        }
        return b.append(']').toString();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (blocks) add(e.getPlayer().getName(), "break",
                "baute " + e.getBlock().getType().name() + " ab" + at(e.getBlock().getLocation()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (blocks) add(e.getPlayer().getName(), "place",
                "setzte " + e.getBlock().getType().name() + at(e.getBlock().getLocation()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        if (chat) add(e.getPlayer().getName(), "chat", e.getMessage());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (commands) add(e.getPlayer().getName(), "command", e.getMessage());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        if (joins) add(e.getPlayer().getName(), "join", "ist beigetreten");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        if (joins) add(e.getPlayer().getName(), "quit", "hat verlassen");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        String msg = e.getDeathMessage();
        add(e.getEntity().getName(), "death", (msg == null || msg.isBlank()) ? "ist gestorben" : msg);
    }

    private static String js(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }
}
