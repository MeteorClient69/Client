package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Locale;

/**
 * Liest und bearbeitet Spieler-Inventare (und Enderchest) für das Admin-Panel.
 * Die Befehle kommen über die Admin-Bridge als interne "axinv"-Verben an; die
 * Antwort ist JSON, das das Panel als Inventar-GUI darstellt. Immer auf dem
 * Haupt-Thread aufrufen (Bukkit-Inventarzugriff ist nicht thread-sicher).
 *
 * Slot-Schema fürs Protokoll: 0–8 Hotbar, 9–35 Hauptinventar, 36 Helm, 37 Brust,
 * 38 Hose, 39 Schuhe, 40 Zweithand; Enderchest 0–26.
 */
final class InventoryBridge {

    private InventoryBridge() {}

    static String handle(String cmd) {
        String[] t = cmd.strip().split("\\s+");
        if (t.length < 3) return err("Zu wenige Argumente");
        String op = t[1].toLowerCase(Locale.ROOT);
        Player p = Bukkit.getPlayerExact(t[2]);
        if (p == null) return err("Spieler ist nicht online");
        try {
            switch (op) {
                case "get":
                    return snapshot(p);
                case "set": {
                    if (t.length < 6) return err("set <Spieler> <inv|ender> <Slot> <Material> [Anzahl]");
                    Material mat = Material.matchMaterial(t[5].toUpperCase(Locale.ROOT));
                    if (mat == null || mat.isAir() || !mat.isItem()) return err("Unbekanntes Item");
                    int max = mat.getMaxStackSize() > 0 ? mat.getMaxStackSize() : 64;
                    int amt = t.length > 6 ? Integer.parseInt(t[6]) : 1;
                    amt = Math.max(1, Math.min(max, amt));
                    setSlot(p, t[3], Integer.parseInt(t[4]), new ItemStack(mat, amt));
                    return snapshot(p);
                }
                case "clear": {
                    if (t.length < 5) return err("clear <Spieler> <inv|ender> <Slot>");
                    setSlot(p, t[3], Integer.parseInt(t[4]), null);
                    return snapshot(p);
                }
                case "amount": {
                    if (t.length < 6) return err("amount <Spieler> <inv|ender> <Slot> <Anzahl>");
                    ItemStack it = getSlot(p, t[3], Integer.parseInt(t[4]));
                    if (it == null || it.getType().isAir()) return err("Slot ist leer");
                    int n = Math.max(1, Math.min(it.getMaxStackSize() > 0 ? it.getMaxStackSize() : 64, Integer.parseInt(t[5])));
                    it.setAmount(n);
                    setSlot(p, t[3], Integer.parseInt(t[4]), it);
                    return snapshot(p);
                }
                case "move": {
                    if (t.length < 7) return err("move <Spieler> <vonWelt> <vonSlot> <nachWelt> <nachSlot>");
                    ItemStack a = getSlot(p, t[3], Integer.parseInt(t[4]));
                    ItemStack b = getSlot(p, t[5], Integer.parseInt(t[6]));
                    setSlot(p, t[5], Integer.parseInt(t[6]), a);
                    setSlot(p, t[3], Integer.parseInt(t[4]), b);
                    return snapshot(p);
                }
                default:
                    return err("Unbekannte Aktion");
            }
        } catch (NumberFormatException e) {
            return err("Ungültige Zahl");
        } catch (Throwable e) {
            return err(e.getClass().getSimpleName());
        }
    }

    private static ItemStack getSlot(Player p, String which, int slot) {
        if ("ender".equals(which)) {
            return (slot >= 0 && slot <= 26) ? p.getEnderChest().getItem(slot) : null;
        }
        PlayerInventory inv = p.getInventory();
        if (slot >= 0 && slot <= 35) return inv.getItem(slot);
        return switch (slot) {
            case 36 -> inv.getHelmet();
            case 37 -> inv.getChestplate();
            case 38 -> inv.getLeggings();
            case 39 -> inv.getBoots();
            case 40 -> inv.getItemInOffHand();
            default -> null;
        };
    }

    private static void setSlot(Player p, String which, int slot, ItemStack it) {
        if ("ender".equals(which)) {
            if (slot >= 0 && slot <= 26) p.getEnderChest().setItem(slot, it);
            return;
        }
        PlayerInventory inv = p.getInventory();
        if (slot >= 0 && slot <= 35) {
            inv.setItem(slot, it);
            p.updateInventory();
            return;
        }
        ItemStack v = it == null ? new ItemStack(Material.AIR) : it;
        switch (slot) {
            case 36 -> inv.setHelmet(it);
            case 37 -> inv.setChestplate(it);
            case 38 -> inv.setLeggings(it);
            case 39 -> inv.setBoots(it);
            case 40 -> inv.setItemInOffHand(v);
            default -> { return; }
        }
        p.updateInventory();
    }

    private static String snapshot(Player p) {
        StringBuilder b = new StringBuilder("{\"ok\":true,\"player\":").append(js(p.getName())).append(",\"inv\":[");
        boolean first = true;
        for (int s = 0; s <= 40; s++) {
            ItemStack it = getSlot(p, "inv", s);
            if (it == null || it.getType().isAir()) continue;
            if (!first) b.append(',');
            first = false;
            b.append(itemJson(s, it));
        }
        b.append("],\"ender\":[");
        first = true;
        for (int s = 0; s <= 26; s++) {
            ItemStack it = p.getEnderChest().getItem(s);
            if (it == null || it.getType().isAir()) continue;
            if (!first) b.append(',');
            first = false;
            b.append(itemJson(s, it));
        }
        return b.append("]}").toString();
    }

    private static String itemJson(int slot, ItemStack it) {
        String name = null;
        boolean ench = !it.getEnchantments().isEmpty();
        try {
            if (it.hasItemMeta()) {
                ItemMeta m = it.getItemMeta();
                if (m != null) {
                    if (m.hasDisplayName()) name = m.getDisplayName();
                    if (!ench && m.hasEnchants()) ench = true;
                }
            }
        } catch (Throwable ignored) {}
        StringBuilder b = new StringBuilder("{\"s\":").append(slot)
                .append(",\"t\":").append(js(it.getType().name()))
                .append(",\"a\":").append(it.getAmount())
                .append(",\"e\":").append(ench);
        if (name != null) b.append(",\"n\":").append(js(name.replaceAll("\u00a7[0-9A-Fa-fK-Ok-orR]", "")));
        return b.append('}').toString();
    }

    private static String err(String m) {
        return "{\"ok\":false,\"error\":" + js(m) + "}";
    }

    private static String js(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }
}
