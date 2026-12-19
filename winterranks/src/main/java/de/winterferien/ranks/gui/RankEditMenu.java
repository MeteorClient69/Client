package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.rank.Rank;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

public class RankEditMenu extends Menu {

    private final Rank rank;

    public RankEditMenu(WinterRanks plugin, Player viewer, Rank rank) {
        super(plugin, viewer, 6, "&8Rang bearbeiten: &b" + rank.getId());
        this.rank = rank;
    }

    public static Material icon(Rank r) {
        Material m = Material.matchMaterial(r.getIcon());
        return m == null || !m.isItem() || m.isAir() ? Material.PAPER : m;
    }

    @Override
    protected void build() {
        String sample = viewer.getName();
        String tabLine = plugin.display().placeholders(viewer, rank,
                plugin.getConfig().getString("tab.name-format", "{prefix}{name}{suffix}"));
        String chatLine = plugin.display().placeholders(viewer, rank,
                plugin.getConfig().getString("chat.format", "{prefix}{name}{suffix} &8» {chatcolor}{message}")
                        .replace("{chatcolor}", "").replace("{message}", "\u0001"));
        String[] chatParts = Colors.color(chatLine).split("\u0001", -1);
        String chatPreview = chatParts[0] + Colors.message(rank.getChatColor(), "Hallo zusammen!", false)
                + (chatParts.length > 1 ? chatParts[1] : "");
        String tagPreview = Colors.color(rank.getPrefix()) + Colors.nearestLegacy(rank.getNameColor()) + sample
                + Colors.color(rank.getSuffix());

        List<String> prev = Items.lines("", "&7So sieht es aus:", "");
        prev.add(Colors.color("&8Chat: &r") + chatPreview);
        prev.add(Colors.color("&8Tab: &r") + Colors.color(tabLine));
        prev.add(Colors.color("&8Kopf: &r") + tagPreview);
        prev.addAll(Items.lines("", "&7Gewicht: &f" + rank.getWeight()
                + (rank.isDefault() ? "  &a(Standard-Rang)" : "")));
        set(4, Items.makeRaw(icon(rank), "&b&l" + rank.getId(), prev), null);

        // Prefix
        List<String> pl = new ArrayList<>(Items.lines("&7Was vor dem Namen steht.", ""));
        pl.add(Colors.color("&7Vorschau: &r") + Colors.color(rank.getPrefix()) + sample);
        pl.addAll(Items.rawLines("Code:", rank.getPrefix()));
        pl.addAll(Items.lines("", "&eLinksklick: &7Prefix-Assistent (einfach)", "&eRechtsklick: &7Code selbst eintippen"));
        set(19, Items.makeRaw(Material.NAME_TAG, "&b&lPrefix", pl), t -> {
            if (t.isRightClick()) {
                ask("Neuen Prefix eingeben (z. B. &b&lVIP &8┃ )", rank.getPrefix(), v -> {
                    rank.setPrefix(v);
                    plugin.saveAndRefresh();
                });
            } else {
                new PrefixWizardMenu(plugin, viewer, rank).open();
            }
        });

        // Suffix
        List<String> sl = new ArrayList<>(Items.lines("&7Was nach dem Namen steht.", ""));
        sl.add(Colors.color("&7Vorschau: &r") + sample + Colors.color(rank.getSuffix()));
        sl.addAll(Items.rawLines("Code:", rank.getSuffix()));
        sl.addAll(Items.lines("", "&eKlick: &7eintippen (&f- &7= leer)"));
        set(20, Items.makeRaw(Material.OAK_SIGN, "&e&lSuffix", sl), t ->
                ask("Neuen Suffix eingeben (z. B.  &6✦)", rank.getSuffix(), v -> {
                    rank.setSuffix(v);
                    plugin.saveAndRefresh();
                }));

        // Namensfarbe
        List<String> nl = new ArrayList<>();
        nl.add(Colors.color("&7Vorschau: &r") + Colors.color(Colors.applyTo(rank.getNameColor(), sample)));
        nl.addAll(Items.rawLines("Code:", rank.getNameColor()));
        nl.addAll(Items.lines("", "&8Über dem Kopf gehen nur die 16", "&8Standardfarben, dort wird die", "&8ähnlichste genommen.", "", "&eKlick: &7Farbe wählen"));
        set(21, Items.makeRaw(Material.LIGHT_BLUE_DYE, "&f&lNamensfarbe", nl), t ->
                new ColorPickerMenu(plugin, viewer, "Namensfarbe", rank.getNameColor(), v -> {
                    rank.setNameColor(v);
                    plugin.saveAndRefresh();
                    open();
                }, this::open).open());

        // Chatfarbe
        List<String> cl = new ArrayList<>();
        cl.add(Colors.color("&7Vorschau: &r") + Colors.message(rank.getChatColor(), "Hallo zusammen!", false));
        cl.addAll(Items.rawLines("Code:", rank.getChatColor()));
        cl.addAll(Items.lines("", "&eKlick: &7Farbe wählen"));
        set(22, Items.makeRaw(Material.WRITABLE_BOOK, "&f&lChatfarbe", cl), t ->
                new ColorPickerMenu(plugin, viewer, "Chatfarbe", rank.getChatColor(), v -> {
                    rank.setChatColor(v);
                    plugin.saveAndRefresh();
                    open();
                }, this::open).open());

        // Gewicht
        set(23, Items.make(Material.ANVIL, "&6&lGewicht: &f" + rank.getWeight(),
                "&7Höher = wichtiger und weiter oben", "&7in der Tabliste.", "",
                "&eLinksklick: &7+1   &eRechtsklick: &7-1",
                "&eShift+Links: &7+10  &eShift+Rechts: &7-10",
                "&eMittelklick / Q: &7Zahl eintippen"), t -> {
            if (t == ClickType.MIDDLE || t == ClickType.DROP || t == ClickType.CONTROL_DROP) {
                ask("Gewicht eingeben (0 bis 999)", String.valueOf(rank.getWeight()), v -> {
                    try {
                        rank.setWeight(Integer.parseInt(v.trim()));
                        plugin.saveAndRefresh();
                    } catch (NumberFormatException ex) {
                        plugin.msg(viewer, "&cDas ist keine Zahl.");
                    }
                });
                return;
            }
            int d = switch (t) {
                case LEFT -> 1;
                case RIGHT -> -1;
                case SHIFT_LEFT -> 10;
                case SHIFT_RIGHT -> -10;
                default -> 0;
            };
            if (d != 0) {
                rank.setWeight(rank.getWeight() + d);
                plugin.saveAndRefresh();
                render();
            }
        });

        // Icon
        set(24, Items.make(icon(rank), "&d&lSymbol im Menü",
                "&7Halte ein Item in der Hand", "&7und klicke hier."), t -> {
            ItemStack hand = viewer.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(viewer, "&cNimm zuerst ein Item in die Hand.");
                return;
            }
            rank.setIcon(hand.getType().name());
            plugin.ranks().saveRanks();
            render();
        });

        // Standard-Rang
        set(25, Items.make(rank.isDefault() ? Material.LIME_DYE : Material.GRAY_DYE,
                (rank.isDefault() ? "&a&l" : "&7&l") + "Standard-Rang",
                "&7Bekommt jeder Spieler ohne Rang.", "", rank.isDefault() ? "&aJa, das ist der Standard." : "&eKlick: &7zum Standard machen"),
                t -> {
                    if (!rank.isDefault()) {
                        plugin.ranks().setDefault(rank);
                        plugin.display().refreshAll();
                        render();
                    }
                });

        // Farben im Chat erlauben
        set(29, Items.make(rank.isChatColors() ? Material.LIME_DYE : Material.GRAY_DYE,
                (rank.isChatColors() ? "&a&l" : "&7&l") + "Farbcodes im Chat",
                "&7Dürfen Spieler mit diesem Rang", "&7&\u200ba, &\u200b#FF0000 usw. im Chat benutzen?", "",
                rank.isChatColors() ? "&aErlaubt" : "&cNicht erlaubt", "&eKlick: &7umschalten"),
                t -> {
                    rank.setChatColors(!rank.isChatColors());
                    plugin.ranks().saveRanks();
                    render();
                });

        // Rechte
        set(30, Items.make(Material.COMMAND_BLOCK, "&c&lRechte (" + rank.getPermissions().size() + ")",
                "&7Permissions, die dieser Rang bekommt.", "", "&eKlick: &7verwalten"),
                t -> new PermissionMenu(plugin, viewer, rank).open());

        // Mitglieder
        List<String> members = plugin.ranks().members(rank);
        List<String> ml = new ArrayList<>(Items.lines(rank.isDefault() ? "&7Alle ohne anderen Rang." : "&7" + members.size() + " Spieler", ""));
        for (int i = 0; i < Math.min(12, members.size()); i++) ml.add(Colors.color("&f• " + members.get(i)));
        if (members.size() > 12) ml.add(Colors.color("&7... und " + (members.size() - 12) + " weitere"));
        ml.addAll(Items.lines("", "&eKlick: &7Spieler einen Rang geben"));
        set(31, Items.makeRaw(Material.PLAYER_HEAD, "&a&lMitglieder", ml),
                t -> new PlayerListMenu(plugin, viewer).open());

        // Löschen
        set(33, Items.make(Material.LAVA_BUCKET, "&c&lRang löschen",
                "&7Spieler mit diesem Rang bekommen", "&7danach den Standard-Rang.", "",
                "&cShift+Rechtsklick: &7wirklich löschen"), t -> {
            if (t != ClickType.SHIFT_RIGHT) {
                plugin.msg(viewer, "&7Zum Löschen &cShift+Rechtsklick &7benutzen.");
                return;
            }
            if (plugin.ranks().all().size() <= 1) {
                plugin.msg(viewer, "&cDer letzte Rang kann nicht gelöscht werden.");
                return;
            }
            plugin.ranks().delete(rank);
            plugin.display().refreshAll();
            plugin.msg(viewer, "&aRang &f" + rank.getId() + " &agelöscht.");
            new RankListMenu(plugin, viewer).open();
        });

        back(45, () -> new RankListMenu(plugin, viewer).open());
    }
}
