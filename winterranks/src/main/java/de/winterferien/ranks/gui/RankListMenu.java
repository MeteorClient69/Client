package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.rank.RankManager;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

public class RankListMenu extends Menu {

    public RankListMenu(WinterRanks plugin, Player viewer) {
        super(plugin, viewer, 6, "&8Ränge");
    }

    @Override
    protected void build() {
        List<Rank> ranks = plugin.ranks().sorted();
        for (int i = 0; i < Math.min(45, ranks.size()); i++) {
            Rank r = ranks.get(i);
            int count = plugin.ranks().count(r);
            List<String> lore = new ArrayList<>();
            lore.add(Colors.color("&r") + Colors.color(r.getPrefix()) + Colors.color(Colors.applyTo(r.getNameColor(), viewer.getName())) + Colors.color(r.getSuffix()));
            lore.addAll(Items.lines("",
                    "&7ID: &f" + r.getId(),
                    "&7Gewicht: &f" + r.getWeight(),
                    "&7Spieler: &f" + (count < 0 ? "alle ohne Rang" : String.valueOf(count)),
                    r.isDefault() ? "&a✔ Standard-Rang" : "",
                    "",
                    "&eKlick: &7bearbeiten"));
            ItemStack_set(i, r, lore);
        }
        set(49, Items.make(Material.LIME_DYE, "&a&l+ Neuer Rang", "&7Legt einen neuen Rang an.", "", "&eKlick: &7Namen eintippen"),
                t -> plugin.input().ask(viewer, "Name des neuen Rangs (nur Buchstaben, Zahlen, _)", null, v -> {
                    String id = v.trim();
                    if (!RankManager.validId(id)) {
                        plugin.msg(viewer, "&cUngültiger Name. Erlaubt: a-z, 0-9, _ (max. 16 Zeichen).");
                        open();
                        return;
                    }
                    if (plugin.ranks().get(id) != null) {
                        plugin.msg(viewer, "&cDiesen Rang gibt es schon.");
                        open();
                        return;
                    }
                    Rank r = plugin.ranks().create(id);
                    plugin.display().refreshAll();
                    plugin.msg(viewer, "&aRang &f" + r.getId() + " &aerstellt. Jetzt Prefix und Farben einstellen.");
                    new PrefixWizardMenu(plugin, viewer, r).open();
                }, this::open));
        back(45, () -> new MainMenu(plugin, viewer).open());
    }

    private void ItemStack_set(int slot, Rank r, List<String> lore) {
        set(slot, Items.makeRaw(RankEditMenu.icon(r), "&b&l" + r.getId(), lore),
                t -> new RankEditMenu(plugin, viewer, r).open());
    }
}
