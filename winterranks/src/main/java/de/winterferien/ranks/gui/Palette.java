package de.winterferien.ranks.gui;

import org.bukkit.Material;

import java.util.List;

/** Farben und Verläufe, die in den Menüs zur Auswahl stehen. */
public final class Palette {

    private Palette() {
    }

    public record Choice(Material icon, String code, String name) {
    }

    public static final List<Choice> COLORS = List.of(
            new Choice(Material.WHITE_CONCRETE, "&f", "Weiss"),
            new Choice(Material.LIGHT_GRAY_CONCRETE, "&7", "Grau"),
            new Choice(Material.GRAY_CONCRETE, "&8", "Dunkelgrau"),
            new Choice(Material.BLACK_CONCRETE, "&0", "Schwarz"),
            new Choice(Material.RED_WOOL, "&c", "Rot"),
            new Choice(Material.RED_CONCRETE, "&4", "Dunkelrot"),
            new Choice(Material.ORANGE_CONCRETE, "&6", "Gold"),
            new Choice(Material.YELLOW_CONCRETE, "&e", "Gelb"),
            new Choice(Material.LIME_CONCRETE, "&a", "Grün"),
            new Choice(Material.GREEN_CONCRETE, "&2", "Dunkelgrün"),
            new Choice(Material.LIGHT_BLUE_CONCRETE, "&b", "Hellblau"),
            new Choice(Material.CYAN_CONCRETE, "&3", "Türkis"),
            new Choice(Material.BLUE_WOOL, "&9", "Blau"),
            new Choice(Material.BLUE_CONCRETE, "&1", "Dunkelblau"),
            new Choice(Material.MAGENTA_CONCRETE, "&d", "Pink"),
            new Choice(Material.PURPLE_CONCRETE, "&5", "Lila")
    );

    public static final List<Choice> GRADIENTS = List.of(
            new Choice(Material.BLAZE_POWDER, "<gradient:#F42020:#FFB800>", "Feuer"),
            new Choice(Material.HEART_OF_THE_SEA, "<gradient:#00BDD9:#546BFF>", "Ozean"),
            new Choice(Material.SNOWBALL, "<gradient:#5BC8FF:#FFFFFF>", "Eis"),
            new Choice(Material.NETHER_STAR, "<gradient:#F42020:#C021AA:#0090FF:#00D48A>", "Regenbogen"),
            new Choice(Material.AMETHYST_SHARD, "<gradient:#C021AA:#FF7EE6>", "Amethyst"),
            new Choice(Material.EMERALD, "<gradient:#00D48A:#B6FF3B>", "Smaragd")
    );

    /** Slots für die 16 Farben in einem Menü (2 Reihen à 7, dann 2). */
    public static final int[] COLOR_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29};
    /** Slots für die Verläufe. */
    public static final int[] GRADIENT_SLOTS = {30, 31, 32, 33, 34, 37};
}
