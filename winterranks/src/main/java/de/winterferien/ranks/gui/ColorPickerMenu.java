package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.function.Consumer;

/** Farbauswahl: 16 Farben, Verläufe oder ein eigener Code. */
public class ColorPickerMenu extends Menu {

    private final String what;
    private final String current;
    private final Consumer<String> onPick;
    private final Runnable onBack;

    public ColorPickerMenu(WinterRanks plugin, Player viewer, String what, String current,
                           Consumer<String> onPick, Runnable onBack) {
        super(plugin, viewer, 6, "&8Farbe wählen: &b" + what);
        this.what = what;
        this.current = current;
        this.onPick = onPick;
        this.onBack = onBack;
    }

    @Override
    protected void build() {
        set(4, Items.makeRaw(Material.PAINTING, "&b" + what,
                Items.rawLines("Aktuell:", current)), null);

        for (int i = 0; i < Palette.COLORS.size(); i++) {
            Palette.Choice c = Palette.COLORS.get(i);
            set(Palette.COLOR_SLOTS[i], Items.make(c.icon(), c.code() + c.name(),
                    "&7Code: &f" + c.code().replace("&", "&\u200b"), "", "&eKlick: &7auswählen"), t -> onPick.accept(c.code()));
        }
        for (int i = 0; i < Palette.GRADIENTS.size(); i++) {
            Palette.Choice c = Palette.GRADIENTS.get(i);
            set(Palette.GRADIENT_SLOTS[i], Items.make(c.icon(), Colors.applyTo(c.code(), "&l" + c.name()),
                    "&7Farbverlauf", "", "&eKlick: &7auswählen"), t -> onPick.accept(c.code()));
        }
        set(40, Items.make(Material.NAME_TAG, "&a&lEigener Code",
                "&7Hex-Farbe oder Verlauf selbst eintippen.",
                "",
                "&7Beispiele:",
                "&f  &\u200b#FF8800  &7= eine Hex-Farbe",
                "&f  <gradient:#F42020:#00D48A>  &7= Verlauf",
                "",
                "&eKlick: &7eintippen"),
                t -> plugin.input().ask(viewer, what + ": Farbcode eingeben", current,
                        v -> onPick.accept(v), this::open));
        back(45, onBack);
    }
}
