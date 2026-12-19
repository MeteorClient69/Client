package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class SettingsMenu extends Menu {

    private static final String[] PLACEHOLDERS = {
            "&8Platzhalter:",
            "&f{prefix} {name} {suffix} {rank}",
            "&f{player} {online} {max} {ping}",
            "&f{tps} {world} {time} {date}"
    };

    public SettingsMenu(WinterRanks plugin, Player viewer) {
        super(plugin, viewer, 5, "&8Einstellungen");
    }

    @Override
    protected void build() {
        FileConfiguration c = plugin.getConfig();

        textItem(10, Material.WRITABLE_BOOK, "&b&lChat-Format", "chat.format",
                "Chat-Format eingeben. {message} = Nachricht, {chatcolor} = Chatfarbe des Rangs",
                "&7Wie eine Chatzeile aussieht.", "&f{message} &7= die Nachricht");
        textItem(11, Material.NAME_TAG, "&b&lTab-Name", "tab.name-format",
                "Format für den Namen in der Tabliste eingeben",
                "&7Wie ein Spieler in der Tabliste steht.");
        linesItem(12, Material.OAK_HANGING_SIGN, "&b&lTab oben (Header)", "tab.header");
        linesItem(13, Material.OAK_SIGN, "&b&lTab unten (Footer)", "tab.footer");

        toggle(15, "Rang im Chat", "chat.enabled");
        toggle(16, "Rang über dem Kopf", "nametag.enabled");
        toggle(24, "Tabliste", "tab.enabled");

        set(25, Items.make(Material.CLOCK, "&e&lAktualisierung: &f" + c.getLong("tab.update-ticks", 20) + " Ticks",
                "&7Wie oft Tab (Ping, TPS, Online) neu", "&7berechnet wird. 20 Ticks = 1 Sekunde.", "",
                "&eLinks: &7+10   &eRechts: &7-10"), t -> {
            long v = c.getLong("tab.update-ticks", 20) + (t.isLeftClick() ? 10 : -10);
            c.set("tab.update-ticks", Math.max(10, Math.min(200, v)));
            plugin.saveConfig();
            plugin.display().start();
            render();
        });

        set(22, Items.make(Material.SUNFLOWER, "&a&lNeu laden",
                "&7Lädt config.yml, ranks.yml und", "&7players.yml neu (z. B. nach Änderungen", "&7direkt in den Dateien)."), t -> {
            plugin.reloadAll();
            plugin.msg(viewer, "&aAlles neu geladen.");
            render();
        });

        back(36, () -> new MainMenu(plugin, viewer).open());
    }

    private void textItem(int slot, Material mat, String name, String path, String question, String... info) {
        String raw = plugin.getConfig().getString(path, "");
        List<String> lore = new ArrayList<>(Items.lines(info));
        lore.add("");
        lore.addAll(Items.rawLines("Code:", raw));
        lore.addAll(Items.lines(""));
        lore.addAll(Items.lines(PLACEHOLDERS));
        lore.addAll(Items.lines("", "&eKlick: &7ändern"));
        set(slot, Items.makeRaw(mat, name, lore), t -> ask(question, raw, v -> {
            plugin.getConfig().set(path, v);
            plugin.saveConfig();
            plugin.display().refreshAll();
        }));
    }

    private void linesItem(int slot, Material mat, String name, String path) {
        List<String> lines = plugin.getConfig().getStringList(path);
        List<String> lore = new ArrayList<>(Items.lines("&7Vorschau:"));
        for (String l : lines) lore.add(Colors.color("&r  ") + Colors.color(plugin.display().placeholders(viewer,
                plugin.ranks().getRank(viewer.getUniqueId()), l)));
        lore.addAll(Items.lines("", "&7Neue Zeile mit &f| &7trennen.", ""));
        lore.addAll(Items.lines(PLACEHOLDERS));
        lore.addAll(Items.lines("", "&eKlick: &7ändern"));
        String joined = String.join("|", lines);
        set(slot, Items.makeRaw(mat, name, lore), t -> ask(name.replaceAll("&.", "") + " eingeben, Zeilen mit | trennen", joined, v -> {
            plugin.getConfig().set(path, new ArrayList<>(Arrays.asList(v.split("\\|", -1))));
            plugin.saveConfig();
            plugin.display().refreshAll();
        }));
    }

    private void toggle(int slot, String name, String path) {
        boolean on = plugin.getConfig().getBoolean(path, true);
        set(slot, Items.make(on ? Material.LIME_DYE : Material.GRAY_DYE, (on ? "&a&l" : "&7&l") + name,
                on ? "&aAn" : "&cAus", "", "&eKlick: &7umschalten"), t -> {
            plugin.getConfig().set(path, !on);
            plugin.saveConfig();
            plugin.display().resetDisabled();
            plugin.display().refreshAll();
            render();
        });
    }
}
