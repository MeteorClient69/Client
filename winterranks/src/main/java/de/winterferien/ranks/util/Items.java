package de.winterferien.ranks.util;

import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Hilfen zum Bauen von GUI-Items. */
public final class Items {

    private Items() {
    }

    /** Name und Lore werden mit Farbcodes übersetzt. */
    public static ItemStack make(Material mat, String name, String... lore) {
        List<String> lines = new ArrayList<>();
        for (String l : lore) lines.add(Colors.color(l));
        return build(mat, Colors.color(name), lines);
    }

    /** Name wird übersetzt, die Lore ist schon fertig (z. B. mit rohen Codes zum Anzeigen). */
    public static ItemStack makeRaw(Material mat, String name, List<String> finishedLore) {
        return build(mat, Colors.color(name), finishedLore);
    }

    public static ItemStack head(OfflinePlayer owner, String name, List<String> finishedLore) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        if (meta != null) {
            meta.setOwningPlayer(owner);
            meta.setDisplayName(Colors.color("&r" + name));
            meta.setLore(finishedLore);
            it.setItemMeta(meta);
        }
        return it;
    }

    public static ItemStack glow(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            it.setItemMeta(meta);
        }
        return it;
    }

    public static ItemStack filler() {
        return make(Material.GRAY_STAINED_GLASS_PANE, "&r ");
    }

    /** Zeigt einen Rohtext (mit sichtbaren &-Codes) in mehreren Zeilen an. */
    public static List<String> rawLines(String label, String raw) {
        List<String> out = new ArrayList<>();
        String value = raw == null || raw.isEmpty() ? "(leer)" : raw;
        int width = 38;
        boolean first = true;
        for (int i = 0; i < value.length(); i += width) {
            String part = value.substring(i, Math.min(value.length(), i + width));
            out.add(Colors.color(first ? "&7" + label + " &f" : "&f  ") + part);
            first = false;
        }
        return out;
    }

    public static List<String> lines(String... colored) {
        List<String> out = new ArrayList<>();
        Arrays.stream(colored).forEach(l -> out.add(Colors.color(l)));
        return out;
    }

    private static ItemStack build(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name.startsWith("\u00a7") ? name : "\u00a7r" + name);
            meta.setLore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP, ItemFlag.HIDE_ENCHANTS);
            it.setItemMeta(meta);
        }
        return it;
    }
}
