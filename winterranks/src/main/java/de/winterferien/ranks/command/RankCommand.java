package de.winterferien.ranks.command;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.gui.MainMenu;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.rank.RankManager;
import de.winterferien.ranks.util.Colors;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

public class RankCommand implements TabExecutor {

    private static final List<String> SUBS = List.of(
            "set", "info", "list", "create", "delete", "prefix", "suffix", "namecolor", "chatcolor",
            "weight", "perm", "default", "preview", "colors", "reload", "status", "key", "help");

    private final WinterRanks plugin;

    public RankCommand(WinterRanks plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        // Key setzen und Status abfragen: Konsole oder OP, auch ohne gültige Lizenz
        if (a.length >= 1 && (a[0].equalsIgnoreCase("key") || a[0].equalsIgnoreCase("status"))
                && (!(s instanceof Player pl) || pl.isOp())) {
            if (a[0].equalsIgnoreCase("key")) {
                if (a.length < 2) return usage(s, label + " key <Key>");
                plugin.getConfig().set("license-key", a[1].trim());
                plugin.saveConfig();
                plugin.license().checkNow();
                plugin.msg(s, "&aKey gespeichert, Lizenz wird geprüft ...");
            } else {
                plugin.msg(s, "&7Lizenz: &f" + plugin.license().state().text);
                if (plugin.license().systemOn()) {
                    plugin.msg(s, "&7Rang-Admins aus dem Panel: &f" + (plugin.license().rankAdmins().isEmpty()
                            ? "keine" : String.join(", ", plugin.license().rankAdmins()))
                            + " &8| &7OPs erlaubt: &f" + (plugin.license().opsAllowed() ? "ja" : "nein"));
                }
            }
            return true;
        }
        if (!plugin.license().mayManage(s)) {
            plugin.msg(s, "&cDu darfst die Rang-Befehle nicht benutzen.");
            return true;
        }
        if (!plugin.active()) {
            plugin.msg(s, "&cWinterRanks ist nicht freigeschaltet. Lizenz: &f" + plugin.license().state().text);
            return true;
        }
        if (a.length == 0) {
            if (s instanceof Player p) {
                new MainMenu(plugin, p).open();
            } else {
                help(s, label);
            }
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "set" -> {
                if (a.length < 3) return usage(s, label + " set <Spieler> <Rang>");
                Rank r = rank(s, a[2]);
                if (r == null) return true;
                UUID id = plugin.ranks().findByName(a[1]);
                String name = a[1];
                if (id == null) {
                    @SuppressWarnings("deprecation")
                    OfflinePlayer op = Bukkit.getOfflinePlayer(a[1]);
                    id = op.getUniqueId();
                    if (op.getName() != null) name = op.getName();
                }
                plugin.ranks().setRank(id, name, r);
                Player online = Bukkit.getPlayer(id);
                if (online != null) {
                    name = online.getName();
                    plugin.display().refresh(online);
                    plugin.msg(online, "&7Dein Rang ist jetzt &r" + r.getPrefix() + "&7(" + r.getId() + ")");
                }
                plugin.msg(s, "&f" + name + " &7hat jetzt den Rang &b" + r.getId() + "&7.");
            }
            case "info" -> {
                if (a.length < 2) return usage(s, label + " info <Spieler>");
                UUID id = plugin.ranks().findByName(a[1]);
                if (id == null) {
                    plugin.msg(s, "&cSpieler nicht gefunden (war noch nie online?).");
                    return true;
                }
                Rank r = plugin.ranks().getRank(id);
                plugin.msg(s, "&f" + plugin.ranks().nameOf(id) + " &7hat den Rang &b" + r.getId()
                        + " &7(" + Colors.color(r.getPrefix()) + "&7)");
            }
            case "list" -> {
                plugin.msg(s, "&7Ränge (nach Gewicht):");
                for (Rank r : plugin.ranks().sorted()) {
                    int c = plugin.ranks().count(r);
                    s.sendMessage(Colors.color("&8 • &f" + r.getId() + " &8(" + r.getWeight() + ") &r")
                            + Colors.color(r.getPrefix()) + Colors.color("&7Beispiel")
                            + Colors.color(r.isDefault() ? " &a[Standard]" : " &7" + c + " Spieler"));
                }
            }
            case "create" -> {
                if (a.length < 2) return usage(s, label + " create <Name>");
                if (!RankManager.validId(a[1])) {
                    plugin.msg(s, "&cUngültiger Name. Erlaubt: a-z, 0-9, _ (max. 16 Zeichen).");
                    return true;
                }
                if (plugin.ranks().get(a[1]) != null) {
                    plugin.msg(s, "&cDiesen Rang gibt es schon.");
                    return true;
                }
                plugin.ranks().create(a[1]);
                plugin.display().refreshAll();
                plugin.msg(s, "&aRang &f" + a[1].toLowerCase(Locale.ROOT) + " &aerstellt.");
            }
            case "delete" -> {
                if (a.length < 2) return usage(s, label + " delete <Rang>");
                Rank r = rank(s, a[1]);
                if (r == null) return true;
                if (plugin.ranks().all().size() <= 1) {
                    plugin.msg(s, "&cDer letzte Rang kann nicht gelöscht werden.");
                    return true;
                }
                plugin.ranks().delete(r);
                plugin.display().refreshAll();
                plugin.msg(s, "&aRang &f" + r.getId() + " &agelöscht.");
            }
            case "prefix", "suffix", "namecolor", "chatcolor" -> {
                if (a.length < 2) return usage(s, label + " " + sub + " <Rang> <Text>   (ohne Text = leer)");
                Rank r = rank(s, a[1]);
                if (r == null) return true;
                String text = a.length > 2 ? joinRaw(a, 2) : "";
                switch (sub) {
                    case "prefix" -> r.setPrefix(text);
                    case "suffix" -> r.setSuffix(text);
                    case "namecolor" -> r.setNameColor(text);
                    default -> r.setChatColor(text);
                }
                plugin.saveAndRefresh();
                plugin.msg(s, "&a" + sub + " von &f" + r.getId() + " &agesetzt: &r" + text + "Beispiel");
            }
            case "weight" -> {
                if (a.length < 3) return usage(s, label + " weight <Rang> <0-999>");
                Rank r = rank(s, a[1]);
                if (r == null) return true;
                try {
                    r.setWeight(Integer.parseInt(a[2]));
                } catch (NumberFormatException e) {
                    plugin.msg(s, "&cDas ist keine Zahl.");
                    return true;
                }
                plugin.saveAndRefresh();
                plugin.msg(s, "&aGewicht von &f" + r.getId() + " &aist jetzt &f" + r.getWeight() + "&a.");
            }
            case "perm" -> {
                if (a.length < 4) return usage(s, label + " perm <Rang> add|remove <Recht>");
                Rank r = rank(s, a[1]);
                if (r == null) return true;
                String node = a[3];
                if (a[2].equalsIgnoreCase("add")) {
                    if (!r.getPermissions().contains(node)) r.getPermissions().add(node);
                } else if (a[2].equalsIgnoreCase("remove")) {
                    r.getPermissions().remove(node);
                } else {
                    return usage(s, label + " perm <Rang> add|remove <Recht>");
                }
                plugin.saveAndRefresh();
                plugin.msg(s, "&aRechte von &f" + r.getId() + " &aaktualisiert.");
            }
            case "default" -> {
                if (a.length < 2) return usage(s, label + " default <Rang>");
                Rank r = rank(s, a[1]);
                if (r == null) return true;
                plugin.ranks().setDefault(r);
                plugin.display().refreshAll();
                plugin.msg(s, "&f" + r.getId() + " &aist jetzt der Standard-Rang.");
            }
            case "preview" -> {
                if (a.length < 2) return usage(s, label + " preview <Text mit Farbcodes>");
                String text = joinRaw(a, 1);
                plugin.msg(s, "&7Vorschau: &r" + text);
            }
            case "colors" -> plugin.sendColorHelp(s);
            case "reload" -> {
                plugin.reloadAll();
                plugin.msg(s, "&aAlles neu geladen.");
            }
            default -> help(s, label);
        }
        return true;
    }

    private Rank rank(CommandSender s, String id) {
        Rank r = plugin.ranks().get(id);
        if (r == null) plugin.msg(s, "&cRang &f" + id + " &cgibt es nicht. &7/rang list");
        return r;
    }

    private static String joinRaw(String[] a, int from) {
        return String.join(" ", Arrays.copyOfRange(a, from, a.length));
    }

    private boolean usage(CommandSender s, String text) {
        plugin.msg(s, "&cBenutzung: &f/" + text);
        return true;
    }

    private void help(CommandSender s, String label) {
        String l = "/" + label;
        plugin.msg(s, "&b&lWinterRanks &7Befehle:");
        String[] lines = {
                l + " &8» &7Menü öffnen",
                l + " set <Spieler> <Rang>",
                l + " info <Spieler>",
                l + " list",
                l + " create <Name> &8/ &f" + l + " delete <Rang>",
                l + " prefix <Rang> <Text>",
                l + " suffix <Rang> <Text>",
                l + " namecolor <Rang> <Farbe>",
                l + " chatcolor <Rang> <Farbe>",
                l + " weight <Rang> <Zahl>",
                l + " perm <Rang> add|remove <Recht>",
                l + " default <Rang>",
                l + " preview <Text> &8» &7Farben testen",
                l + " colors &8» &7Farb-Hilfe",
                l + " reload",
                l + " status &8» &7Lizenz anzeigen",
                l + " key <Key> &8» &7Lizenz-Key setzen"
        };
        for (String line : lines) s.sendMessage(Colors.color("&8 • &f" + line));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (!plugin.license().mayManage(s)) return Collections.emptyList();
        if (a.length == 1) return filter(SUBS, a[0]);
        String sub = a[0].toLowerCase(Locale.ROOT);
        List<String> rankIds = new ArrayList<>();
        for (Rank r : plugin.ranks().sorted()) rankIds.add(r.getId());
        if (a.length == 2) {
            if (sub.equals("set") || sub.equals("info")) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
                return filter(names, a[1]);
            }
            if (List.of("delete", "prefix", "suffix", "namecolor", "chatcolor", "weight", "perm", "default").contains(sub)) {
                return filter(rankIds, a[1]);
            }
        }
        if (a.length == 3) {
            if (sub.equals("set")) return filter(rankIds, a[2]);
            if (sub.equals("perm")) return filter(List.of("add", "remove"), a[2]);
            if (List.of("prefix", "suffix", "namecolor", "chatcolor").contains(sub)) {
                Rank r = plugin.ranks().get(a[1]);
                if (r != null) {
                    String cur = switch (sub) {
                        case "prefix" -> r.getPrefix();
                        case "suffix" -> r.getSuffix();
                        case "namecolor" -> r.getNameColor();
                        default -> r.getChatColor();
                    };
                    if (!cur.isEmpty()) return List.of(cur);
                }
            }
        }
        if (a.length == 4 && sub.equals("perm") && a[2].equalsIgnoreCase("remove")) {
            Rank r = plugin.ranks().get(a[1]);
            if (r != null) return filter(r.getPermissions(), a[3]);
        }
        return Collections.emptyList();
    }

    private static List<String> filter(Collection<String> options, String start) {
        List<String> out = new ArrayList<>();
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(start.toLowerCase(Locale.ROOT))) out.add(o);
        return out;
    }
}
