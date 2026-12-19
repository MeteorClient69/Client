package de.winterferien.ranks.listener;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Colors;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class PlayerListener implements Listener {

    private static final String MSG_TOKEN = "\u0001WRMSG\u0001";

    private final WinterRanks plugin;

    public PlayerListener(WinterRanks plugin) {
        this.plugin = plugin;
    }

    /** GUI-Eingaben zuerst abfangen, damit sie nicht im Chat landen. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInput(AsyncPlayerChatEvent e) {
        if (plugin.input().handle(e.getPlayer(), e.getMessage())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        if (!plugin.active() || !plugin.getConfig().getBoolean("chat.enabled", true)) return;
        Player p = e.getPlayer();
        Rank r = plugin.ranks().getRank(p.getUniqueId());
        String fmt = plugin.getConfig().getString("chat.format", "{prefix}{name}{suffix} &8» {chatcolor}{message}");
        fmt = fmt.replace("{message}", MSG_TOKEN).replace("{chatcolor}", "");
        String built = Colors.color(plugin.display().placeholders(p, r, fmt));
        built = built.replace("%", "%%").replace(MSG_TOKEN, "%2$s");
        boolean codes = r.isChatColors() || p.hasPermission("winterranks.chatcolor");
        e.setMessage(Colors.message(r.getChatColor(), e.getMessage(), codes));
        e.setFormat(built);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.ranks().remember(p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && plugin.active()) plugin.display().refresh(p);
        }, 2L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.input().cancel(e.getPlayer().getUniqueId());
        plugin.display().quit(e.getPlayer());
    }
}
