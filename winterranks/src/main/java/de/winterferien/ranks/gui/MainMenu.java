package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;

public class MainMenu extends Menu {

    public MainMenu(WinterRanks plugin, Player viewer) {
        super(plugin, viewer, 3, "<gradient:#5BC8FF:#FFFFFF>&lWinterRanks</gradient>");
    }

    @Override
    protected void build() {
        set(10, Items.make(Material.NAME_TAG, "&b&lRänge",
                "&7Prefix, Farben, Gewicht", "&7und Rechte einstellen.", "",
                "&f" + plugin.ranks().all().size() + " &7Ränge", "", "&eKlick: &7öffnen"),
                t -> new RankListMenu(plugin, viewer).open());
        set(12, Items.make(Material.PLAYER_HEAD, "&a&lSpieler",
                "&7Spielern einen Rang geben.", "", "&eKlick: &7öffnen"),
                t -> new PlayerListMenu(plugin, viewer).open());
        set(14, Items.make(Material.COMPARATOR, "&e&lEinstellungen",
                "&7Chat-Format, Tabliste,", "&7Header und Footer.", "", "&eKlick: &7öffnen"),
                t -> new SettingsMenu(plugin, viewer).open());
        set(16, Items.make(Material.BOOK, "&d&lFarb-Hilfe",
                "&7Zeigt alle Farbcodes und", "&7Beispiele im Chat.", "", "&eKlick: &7anzeigen"),
                t -> {
                    viewer.closeInventory();
                    plugin.sendColorHelp(viewer);
                });
        set(22, Items.make(Material.BARRIER, "&c&lSchliessen"), t -> viewer.closeInventory());
    }
}
