package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class RankChooseMenu extends Menu {

    private final UUID target;
    private final String targetName;

    public RankChooseMenu(WinterRanks plugin, Player viewer, UUID target, String targetName) {
        super(plugin, viewer, 6, "&8Rang für &b" + targetName);
        this.target = target;
        this.targetName = targetName;
    }

    @Override
    protected void build() {
        Rank current = plugin.ranks().getRank(target);
        List<Rank> ranks = plugin.ranks().sorted();
        for (int i = 0; i < Math.min(45, ranks.size()); i++) {
            Rank r = ranks.get(i);
            List<String> lore = new ArrayList<>();
            lore.add(Colors.color(r.getPrefix()) + Colors.color(Colors.applyTo(r.getNameColor(), targetName)) + Colors.color(r.getSuffix()));
            lore.addAll(Items.lines("", r == current ? "&a✔ Hat diesen Rang" : "&eKlick: &7diesen Rang geben"));
            ItemStack it = Items.makeRaw(RankEditMenu.icon(r), "&b&l" + r.getId(), lore);
            if (r == current) Items.glow(it);
            set(i, it, t -> {
                plugin.ranks().setRank(target, targetName, r);
                Player online = Bukkit.getPlayer(target);
                if (online != null) {
                    plugin.display().refresh(online);
                    plugin.msg(online, "&7Dein Rang ist jetzt &r" + r.getPrefix() + "&7(" + r.getId() + ")");
                }
                plugin.msg(viewer, "&f" + targetName + " &7hat jetzt den Rang &b" + r.getId() + "&7.");
                new PlayerListMenu(plugin, viewer).open();
            });
        }
        back(45, () -> new PlayerListMenu(plugin, viewer).open());
    }
}
