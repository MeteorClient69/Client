package de.winterferien.ranks.display;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Colors;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Kümmert sich um Nametag, Tabliste, Header/Footer und Rechte. */
public class DisplayManager {

    public static final String TEAM_PREFIX = "wrk";

    private final WinterRanks plugin;
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private volatile double tps = 20.0;
    private long lastTick = 0;
    private BukkitTask tpsTask;
    private BukkitTask tabTask;

    public DisplayManager(WinterRanks plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stopTasks();
        tpsTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.nanoTime();
            if (lastTick != 0) {
                double secs = (now - lastTick) / 1_000_000_000.0;
                double cur = Math.min(20.0, 20.0 / Math.max(secs, 0.0001));
                tps = tps * 0.7 + cur * 0.3;
            }
            lastTick = now;
        }, 20L, 20L);
        long every = Math.max(5L, plugin.getConfig().getLong("tab.update-ticks", 20L));
        tabTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                Rank r = plugin.ranks().getRank(p.getUniqueId());
                applyTab(p, r);
                applyHeaderFooter(p);
            }
        }, every, every);
    }

    private void stopTasks() {
        if (tpsTask != null) tpsTask.cancel();
        if (tabTask != null) tabTask.cancel();
    }

    public void shutdown() {
        stopTasks();
        for (Map.Entry<UUID, PermissionAttachment> e : attachments.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) {
                try {
                    p.removeAttachment(e.getValue());
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        attachments.clear();
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team t : new ArrayList<>(sb.getTeams())) {
            if (t.getName().startsWith(TEAM_PREFIX)) t.unregister();
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.setPlayerListName(null);
            p.setPlayerListHeaderFooter("", "");
        }
    }

    /** Setzt Tab zurück, wenn es ausgeschaltet wurde. */
    public void resetDisabled() {
        if (plugin.getConfig().getBoolean("tab.enabled", true)) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.setPlayerListName(null);
            p.setPlayerListHeaderFooter("", "");
        }
    }

    public void refreshAll() {
        cleanupTeams();
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
    }

    public void refresh(Player p) {
        Rank r = plugin.ranks().getRank(p.getUniqueId());
        applyPermissions(p, r);
        applyNametag(p, r);
        applyTab(p, r);
        applyHeaderFooter(p);
    }

    public void quit(Player p) {
        PermissionAttachment a = attachments.remove(p.getUniqueId());
        if (a != null) {
            try {
                p.removeAttachment(a);
            } catch (IllegalArgumentException ignored) {
            }
        }
        Team t = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(p.getName());
        if (t != null && t.getName().startsWith(TEAM_PREFIX)) t.removeEntry(p.getName());
    }

    public double tps() {
        return tps;
    }

    // ------------------------------------------------------------------ Platzhalter

    public String placeholders(Player p, Rank r, String s) {
        if (s == null) return "";
        String name = Colors.applyTo(r.getNameColor(), p.getName());
        LocalDateTime now = LocalDateTime.now();
        return s.replace("{prefix}", r.getPrefix())
                .replace("{suffix}", r.getSuffix())
                .replace("{name}", name)
                .replace("{player}", p.getName())
                .replace("{rank}", r.getId())
                .replace("{online}", String.valueOf(Bukkit.getOnlinePlayers().size()))
                .replace("{max}", String.valueOf(Bukkit.getMaxPlayers()))
                .replace("{ping}", String.valueOf(p.getPing()))
                .replace("{tps}", String.format(Locale.ROOT, "%.1f", tps))
                .replace("{world}", p.getWorld().getName())
                .replace("{time}", now.format(DateTimeFormatter.ofPattern("HH:mm")))
                .replace("{date}", now.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")));
    }

    // ------------------------------------------------------------------ Rechte

    private void applyPermissions(Player p, Rank r) {
        PermissionAttachment old = attachments.remove(p.getUniqueId());
        if (old != null) {
            try {
                p.removeAttachment(old);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (r.getPermissions().isEmpty()) {
            p.recalculatePermissions();
            return;
        }
        PermissionAttachment a = p.addAttachment(plugin);
        for (String node : r.getPermissions()) {
            String n = node.trim();
            if (n.isEmpty()) continue;
            if (n.startsWith("-")) a.setPermission(n.substring(1), false);
            else a.setPermission(n, true);
        }
        attachments.put(p.getUniqueId(), a);
        p.recalculatePermissions();
    }

    // ------------------------------------------------------------------ Nametag

    public static String teamName(Rank r) {
        return TEAM_PREFIX + String.format(Locale.ROOT, "%03d", 999 - r.getWeight()) + "_" + r.getId();
    }

    private void applyNametag(Player p, Rank r) {
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team current = sb.getEntryTeam(p.getName());
        if (!plugin.getConfig().getBoolean("nametag.enabled", true)) {
            if (current != null && current.getName().startsWith(TEAM_PREFIX)) current.removeEntry(p.getName());
            return;
        }
        String name = teamName(r);
        Team t = sb.getTeam(name);
        if (t == null) t = sb.registerNewTeam(name);
        t.setPrefix(Colors.color(r.getPrefix()));
        t.setSuffix(Colors.color(r.getSuffix()));
        t.setColor(Colors.nearestLegacy(r.getNameColor()));
        if (!t.hasEntry(p.getName())) t.addEntry(p.getName());
    }

    private void cleanupTeams() {
        Set<String> valid = new HashSet<>();
        for (Rank r : plugin.ranks().all()) valid.add(teamName(r));
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team t : new ArrayList<>(sb.getTeams())) {
            if (t.getName().startsWith(TEAM_PREFIX) && !valid.contains(t.getName())) t.unregister();
        }
    }

    // ------------------------------------------------------------------ Tabliste

    private void applyTab(Player p, Rank r) {
        if (!plugin.getConfig().getBoolean("tab.enabled", true)) return;
        String fmt = plugin.getConfig().getString("tab.name-format", "{prefix}{name}{suffix}");
        p.setPlayerListName(Colors.color(placeholders(p, r, fmt)));
        try {
            p.setPlayerListOrder(r.getWeight());
        } catch (Throwable ignored) {
            // ältere Server kennen das nicht, die Sortierung läuft dann über die Teams
        }
    }

    private void applyHeaderFooter(Player p) {
        if (!plugin.getConfig().getBoolean("tab.enabled", true)) return;
        Rank r = plugin.ranks().getRank(p.getUniqueId());
        String header = String.join("\n", plugin.getConfig().getStringList("tab.header"));
        String footer = String.join("\n", plugin.getConfig().getStringList("tab.footer"));
        p.setPlayerListHeaderFooter(Colors.color(placeholders(p, r, header)), Colors.color(placeholders(p, r, footer)));
    }
}
