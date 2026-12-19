package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import de.winterferien.ranks.util.SmallCaps;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;

/** Baut einen Prefix ohne Codes zu tippen: Text, Farbe/Verlauf, Kleinschrift, Fett, Trennzeichen. */
public class PrefixWizardMenu extends Menu {

    private static final List<String[]> SEPARATORS = List.of(
            new String[]{" &8┃ ", "Strich ┃"},
            new String[]{" &8» ", "Pfeil »"},
            new String[]{" &8| ", "Strich |"},
            new String[]{" &8• ", "Punkt •"},
            new String[]{" ", "Nur Leerzeichen"}
    );

    private final Rank rank;
    private String text;
    private String color = "&b";
    private boolean smallCaps = true;
    private boolean bold = false;
    private int separator = 0;
    private boolean brackets = false;

    public PrefixWizardMenu(WinterRanks plugin, Player viewer, Rank rank) {
        super(plugin, viewer, 6, "&8Prefix-Assistent: &b" + rank.getId());
        this.rank = rank;
        this.text = rank.getId().substring(0, 1).toUpperCase() + rank.getId().substring(1);
    }

    private String result() {
        String t = smallCaps ? SmallCaps.convert(text) : text;
        String styled;
        if (Colors.isGradientSpec(color)) {
            styled = color.trim() + (bold ? "&l" : "") + t + "</gradient>";
        } else {
            styled = color + (bold ? "&l" : "") + t;
        }
        if (brackets) styled = "&8[" + styled + "&8]";
        return styled + SEPARATORS.get(separator)[0];
    }

    @Override
    protected void build() {
        String res = result();
        set(4, Items.makeRaw(Material.NAME_TAG, "&b&lVorschau",
                concat(Items.lines("", "&7Tab / Kopf:", "  &r" + res + Colors.applyTo(rank.getNameColor(), viewer.getName()), ""),
                        Items.rawLines("Code:", res))), null);

        for (int i = 0; i < Palette.COLORS.size(); i++) {
            Palette.Choice c = Palette.COLORS.get(i);
            set(Palette.COLOR_SLOTS[i], mark(Items.make(c.icon(), c.code() + c.name(), "&eKlick: &7diese Farbe"), c.code()),
                    t -> { color = c.code(); render(); });
        }
        for (int i = 0; i < Palette.GRADIENTS.size(); i++) {
            Palette.Choice c = Palette.GRADIENTS.get(i);
            set(Palette.GRADIENT_SLOTS[i], mark(Items.make(c.icon(), Colors.applyTo(c.code(), "&l" + c.name()),
                    "&7Farbverlauf", "&eKlick: &7diesen Verlauf"), c.code()), t -> { color = c.code(); render(); });
        }
        set(38, Items.make(Material.NAME_TAG, "&a&lEigene Farbe",
                "&7Hex-Code oder Verlauf eintippen,", "&7z. B. &f&\u200b#FF8800 &7oder", "&f<gradient:#F42020:#00D48A>"),
                t -> plugin.input().ask(viewer, "Farbe für den Prefix eingeben", color, v -> {
                    if (!v.isEmpty()) color = v;
                    open();
                }, this::open));

        set(46, Items.make(Material.OAK_SIGN, "&e&lText ändern", "&7Aktuell: &f" + text, "", "&eKlick: &7neuen Text eintippen"),
                t -> plugin.input().ask(viewer, "Text des Rangs eingeben (z. B. VIP)", text, v -> {
                    if (!v.isEmpty()) text = v;
                    open();
                }, this::open));
        set(47, toggle(Material.FEATHER, "Kleinschrift (" + SmallCaps.convert("abc") + ")", smallCaps),
                t -> { smallCaps = !smallCaps; render(); });
        set(48, toggle(Material.IRON_INGOT, "Fett", bold), t -> { bold = !bold; render(); });
        set(49, Items.make(Material.LEAD, "&e&lTrennzeichen",
                        "&7Aktuell: &f" + SEPARATORS.get(separator)[1], "", "&eKlick: &7nächstes"),
                t -> { separator = (separator + 1) % SEPARATORS.size(); render(); });
        set(50, toggle(Material.IRON_BARS, "Eckige Klammern [ ]", brackets), t -> { brackets = !brackets; render(); });

        set(53, Items.make(Material.LIME_CONCRETE, "&a&lÜbernehmen", "&7Setzt diesen Prefix für &f" + rank.getId()),
                t -> {
                    rank.setPrefix(result());
                    plugin.saveAndRefresh();
                    plugin.msg(viewer, "&aPrefix gesetzt: &r" + result() + viewer.getName());
                    new RankEditMenu(plugin, viewer, rank).open();
                });
        back(45, () -> new RankEditMenu(plugin, viewer, rank).open());
    }

    private org.bukkit.inventory.ItemStack mark(org.bukkit.inventory.ItemStack it, String code) {
        return code.equals(color) ? Items.glow(it) : it;
    }

    private org.bukkit.inventory.ItemStack toggle(Material mat, String name, boolean on) {
        return Items.make(on ? Material.LIME_DYE : Material.GRAY_DYE,
                (on ? "&a&l" : "&7&l") + name, on ? "&aAn" : "&cAus", "", "&eKlick: &7umschalten");
    }

    private static List<String> concat(List<String> a, List<String> b) {
        a.addAll(b);
        return a;
    }
}
