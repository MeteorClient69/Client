package de.winterferien.ranks.gui;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.util.Colors;
import de.winterferien.ranks.util.Items;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Basis für alle Menüs. Jeder Slot kann eine Klick-Aktion haben. */
public abstract class Menu implements InventoryHolder {

    @FunctionalInterface
    public interface Click {
        void run(ClickType type);
    }

    protected final WinterRanks plugin;
    protected final Player viewer;
    private final int size;
    private final String title;
    private Inventory inventory;
    private final Map<Integer, Click> clicks = new HashMap<>();

    protected Menu(WinterRanks plugin, Player viewer, int rows, String title) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.size = rows * 9;
        this.title = title;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    protected abstract void build();

    public void open() {
        inventory = Bukkit.createInventory(this, size, Colors.color(title));
        render();
        viewer.openInventory(inventory);
    }

    public void render() {
        inventory.clear();
        clicks.clear();
        build();
        ItemStack filler = Items.filler();
        for (int i = 0; i < size; i++) {
            if (inventory.getItem(i) == null) inventory.setItem(i, filler);
        }
    }

    protected void set(int slot, ItemStack item, Click click) {
        inventory.setItem(slot, item);
        if (click != null) clicks.put(slot, click);
    }

    protected void back(int slot, Runnable action) {
        set(slot, Items.make(Material.ARROW, "&7« Zurück"), t -> action.run());
    }

    void click(int slot, ClickType type) {
        Click c = clicks.get(slot);
        if (c == null) return;
        try {
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.2f);
        } catch (Throwable ignored) {
        }
        // einen Tick später, damit Menüwechsel während des Klicks sauber laufen
        Bukkit.getScheduler().runTask(plugin, () -> c.run(type));
    }

    /** Fragt einen Text im Chat ab und öffnet danach dieses Menü wieder. */
    protected void ask(String question, String current, Consumer<String> onValue) {
        plugin.input().ask(viewer, question, current, value -> {
            onValue.accept(value);
            open();
        }, this::open);
    }

    protected int size() {
        return size;
    }
}
