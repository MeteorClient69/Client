package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.List;

public class PermissionMenu extends Menu {

    private final Rank rank;

    public PermissionMenu(WinterRanks plugin, Player viewer, Rank rank) {
        super(plugin, viewer, 6, "&8Rechte: &b" + rank.getId());
        this.rank = rank;
    }

    @Override
    protected void build() {
        List<String> perms = rank.getPermissions();
        for (int i = 0; i < Math.min(45, perms.size()); i++) {
            String node = perms.get(i);
            boolean neg = node.startsWith("-");
            set(i, Items.make(neg ? Material.RED_DYE : Material.PAPER,
                    (neg ? "&c" : "&a") + node,
                    neg ? "&7Wird verboten" : "&7Wird erlaubt", "", "&cShift+Rechtsklick: &7entfernen"), t -> {
                if (t == ClickType.SHIFT_RIGHT) {
                    rank.getPermissions().remove(node);
                    plugin.saveAndRefresh();
                    render();
                } else {
                    plugin.msg(viewer, "&7Zum Entfernen &cShift+Rechtsklick&7.");
                }
            });
        }
        set(49, Items.make(Material.LIME_DYE, "&a&l+ Recht hinzufügen",
                "&7Mehrere mit Leerzeichen trennen.", "&7Mit &f- &7davor wird es verboten.", "",
                "&7Beispiel: &fessentials.fly essentials.home", "", "&eKlick: &7eintippen"),
                t -> ask("Recht(e) eingeben, z. B. essentials.fly", null, v -> {
                    for (String n : v.trim().split("\\s+")) {
                        if (!n.isEmpty() && !rank.getPermissions().contains(n)) rank.getPermissions().add(n);
                    }
                    plugin.saveAndRefresh();
                }));
        back(45, () -> new RankEditMenu(plugin, viewer, rank).open());
    }
}
