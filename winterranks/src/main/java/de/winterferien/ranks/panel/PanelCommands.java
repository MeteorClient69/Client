package de.winterferien.ranks.panel;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.rank.RankManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Befehle, die das Niko-Panel schickt ("wrpanel ..."). Laufen auf dem Haupt-Thread
 * und geben immer JSON zurück. Änderungen antworten mit dem neuen Zustand.
 */
final class PanelCommands {

    private PanelCommands() {
    }

    static String handle(WinterRanks plugin, String cmd) {
        String[] a = cmd.split("\\s+", 3);
        String verb = a[0].toLowerCase(Locale.ROOT);
        return switch (verb) {
            case "state" -> state(plugin);
            case "rank" -> rank(plugin, decode(arg(a, 1)));
            case "delete" -> delete(plugin, arg(a, 1));
            case "default" -> setDefault(plugin, arg(a, 1));
            case "setplayer" -> setPlayer(plugin, arg(a, 1), arg(a, 2));
            case "settings" -> settings(plugin, decode(arg(a, 1)));
            default -> error("Unbekannter Befehl");
        };
    }

    private static String arg(String[] a, int i) {
        if (a.length <= i || a[i].isBlank()) throw new IllegalArgumentException("Angabe fehlt");
        return a[i].trim();
    }

    private static Map<String, Object> decode(String b64) {
        String json = new String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8);
        return Json.parseObject(json);
    }

    private static String error(String msg) {
        return Json.write(Map.of("ok", false, "error", msg));
    }

    // ------------------------------------------------------------------ Zustand

    static String state(WinterRanks plugin) {
        RankManager rm = plugin.ranks();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);

        List<Object> ranks = new ArrayList<>();
        for (Rank r : rm.sorted()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("prefix", r.getPrefix());
            m.put("suffix", r.getSuffix());
            m.put("nameColor", r.getNameColor());
            m.put("chatColor", r.getChatColor());
            m.put("weight", r.getWeight());
            m.put("icon", r.getIcon());
            m.put("default", r.isDefault());
            m.put("chatColors", r.isChatColors());
            m.put("permissions", new ArrayList<>(r.getPermissions()));
            m.put("members", rm.members(r));
            ranks.add(m);
        }
        out.put("ranks", ranks);

        List<Object> players = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            seen.add(p.getUniqueId());
            players.add(player(p.getName(), rm.getRank(p.getUniqueId()), true));
        }
        for (Map.Entry<UUID, String> e : rm.assignments().entrySet()) {
            if (players.size() >= 500) break;
            if (!seen.add(e.getKey())) continue;
            players.add(player(rm.nameOf(e.getKey()), rm.getRank(e.getKey()), false));
        }
        out.put("players", players);

        FileConfiguration c = plugin.getConfig();
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("chatEnabled", c.getBoolean("chat.enabled", true));
        s.put("chatFormat", c.getString("chat.format", ""));
        s.put("nametagEnabled", c.getBoolean("nametag.enabled", true));
        s.put("tabEnabled", c.getBoolean("tab.enabled", true));
        s.put("tabFormat", c.getString("tab.name-format", ""));
        s.put("header", c.getStringList("tab.header"));
        s.put("footer", c.getStringList("tab.footer"));
        s.put("updateTicks", c.getLong("tab.update-ticks", 20));
        s.put("messagePrefix", c.getString("messages.prefix", ""));
        out.put("settings", s);
        return Json.write(out);
    }

    private static Map<String, Object> player(String name, Rank r, boolean online) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("rank", r == null ? "" : r.getId());
        m.put("online", online);
        return m;
    }

    // ------------------------------------------------------------------ Ändern

    private static String rank(WinterRanks plugin, Map<String, Object> req) {
        RankManager rm = plugin.ranks();
        String id = Json.str(req, "id", "").trim().toLowerCase(Locale.ROOT);
        if (!RankManager.validId(id)) return error("Ungültiger Name. Erlaubt: a-z, 0-9, _ (max. 16 Zeichen).");
        Rank r = rm.get(id);
        if (r == null) {
            if (!Json.bool(req, "create", false)) return error("Rang nicht gefunden");
            r = rm.create(id);
        } else if (Json.bool(req, "create", false)) {
            return error("Diesen Rang gibt es schon");
        }
        if (req.containsKey("prefix")) r.setPrefix(cut(Json.str(req, "prefix", ""), 2000));
        if (req.containsKey("suffix")) r.setSuffix(cut(Json.str(req, "suffix", ""), 2000));
        if (req.containsKey("nameColor")) r.setNameColor(cut(Json.str(req, "nameColor", ""), 200));
        if (req.containsKey("chatColor")) r.setChatColor(cut(Json.str(req, "chatColor", ""), 200));
        if (req.containsKey("weight")) r.setWeight((int) Json.num(req, "weight", r.getWeight()));
        if (req.containsKey("icon")) {
            String icon = Json.str(req, "icon", "PAPER").trim().toUpperCase(Locale.ROOT);
            if (icon.matches("[A-Z0-9_]{1,64}")) r.setIcon(icon);
        }
        if (req.containsKey("chatColors")) r.setChatColors(Json.bool(req, "chatColors", false));
        if (req.get("permissions") instanceof List<?> l) {
            r.getPermissions().clear();
            for (Object o : l) {
                if (o instanceof String p && !p.isBlank() && r.getPermissions().size() < 200) r.getPermissions().add(cut(p.trim(), 120));
            }
        }
        if (Json.bool(req, "default", false) && !r.isDefault()) rm.setDefault(r);
        plugin.saveAndRefresh();
        return state(plugin);
    }

    private static String delete(WinterRanks plugin, String id) {
        RankManager rm = plugin.ranks();
        Rank r = rm.get(id);
        if (r == null) return error("Rang nicht gefunden");
        if (rm.all().size() <= 1) return error("Der letzte Rang kann nicht gelöscht werden");
        rm.delete(r);
        plugin.display().refreshAll();
        return state(plugin);
    }

    private static String setDefault(WinterRanks plugin, String id) {
        Rank r = plugin.ranks().get(id);
        if (r == null) return error("Rang nicht gefunden");
        plugin.ranks().setDefault(r);
        plugin.display().refreshAll();
        return state(plugin);
    }

    private static String setPlayer(WinterRanks plugin, String name, String rankId) {
        RankManager rm = plugin.ranks();
        Rank r = rm.get(rankId);
        if (r == null) return error("Rang nicht gefunden");
        if (!name.matches("[A-Za-z0-9_.]{1,20}")) return error("Ungültiger Spielername");
        UUID id = rm.findByName(name);
        String realName = name;
        if (id == null) {
            @SuppressWarnings("deprecation")
            OfflinePlayer op = Bukkit.getOfflinePlayer(name);
            id = op.getUniqueId();
            if (op.getName() != null) realName = op.getName();
        } else {
            realName = rm.nameOf(id);
        }
        rm.setRank(id, realName, r);
        Player online = Bukkit.getPlayer(id);
        if (online != null) {
            plugin.display().refresh(online);
            plugin.msg(online, "&7Dein Rang ist jetzt &r" + r.getPrefix() + "&7(" + r.getId() + ")");
        }
        return state(plugin);
    }

    private static String settings(WinterRanks plugin, Map<String, Object> req) {
        FileConfiguration c = plugin.getConfig();
        if (req.containsKey("chatEnabled")) c.set("chat.enabled", Json.bool(req, "chatEnabled", true));
        if (req.containsKey("chatFormat")) c.set("chat.format", cut(Json.str(req, "chatFormat", ""), 1000));
        if (req.containsKey("nametagEnabled")) c.set("nametag.enabled", Json.bool(req, "nametagEnabled", true));
        if (req.containsKey("tabEnabled")) c.set("tab.enabled", Json.bool(req, "tabEnabled", true));
        if (req.containsKey("tabFormat")) c.set("tab.name-format", cut(Json.str(req, "tabFormat", ""), 1000));
        if (req.get("header") instanceof List<?> l) c.set("tab.header", lines(l));
        if (req.get("footer") instanceof List<?> l) c.set("tab.footer", lines(l));
        if (req.containsKey("updateTicks")) c.set("tab.update-ticks", Math.max(10, Math.min(200, Json.num(req, "updateTicks", 20))));
        if (req.containsKey("messagePrefix")) c.set("messages.prefix", cut(Json.str(req, "messagePrefix", ""), 200));
        plugin.saveConfig();
        plugin.display().start();
        plugin.display().resetDisabled();
        plugin.display().refreshAll();
        return state(plugin);
    }

    private static List<String> lines(List<?> l) {
        List<String> out = new ArrayList<>();
        for (Object o : l) {
            if (out.size() >= 20) break;
            out.add(cut(String.valueOf(o), 1000));
        }
        return out;
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
