package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class PlayerListMenu extends Menu {

    public PlayerListMenu(WinterRanks plugin, Player viewer) {
        super(plugin, viewer, 6, "&8Spieler");
    }

    @Override
    protected void build() {
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
        for (int i = 0; i < Math.min(45, online.size()); i++) {
            Player p = online.get(i);
            Rank r = plugin.ranks().getRank(p.getUniqueId());
            List<String> lore = new ArrayList<>();
            lore.add(Colors.color("&7Rang: &r") + Colors.color(r.getPrefix()) + Colors.color("&7(" + r.getId() + ")"));
            lore.addAll(Items.lines("", "&eKlick: &7Rang ändern"));
            set(i, Items.head(p, "&f" + p.getName(), lore), t -> new RankChooseMenu(plugin, viewer, p.getUniqueId(), p.getName()).open());
        }
        set(49, Items.make(Material.BOOK, "&e&lSpieler offline?",
                "&7Offline-Spieler bekommen ihren Rang", "&7mit dem Befehl:", "&f/rang set <Name> <Rang>"), null);
        back(45, () -> new MainMenu(plugin, viewer).open());
    }
}
