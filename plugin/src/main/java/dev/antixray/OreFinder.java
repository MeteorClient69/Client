package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Erz-Suche: Eine Kisten-GUI, in der freigeschaltete Spieler ein Erz anklicken.
 * Das Plugin scannt die Umgebung (asynchron über Chunk-Snapshots) und markiert
 * die Fundstellen mit leuchtenden Block-Umrissen, die DURCH WÄNDE sichtbar sind
 * und nur dieser eine Spieler sieht (Glow-Outline über BlockDisplay-Entities,
 * die vor allen anderen Spielern versteckt werden). Kein ProtocolLib nötig.
 *
 * Gedacht als Gegenstück zum AntiXray: Wer vom Panel aus (oder per Recht) von der
 * Maskierung ausgenommen ist, darf damit gezielt nach Erzen suchen.
 */
final class OreFinder implements CommandExecutor, Listener {

    /** Ein Eintrag in der GUI: Anzeigename, Symbol, Zielblöcke, Umriss-Farbe. */
    private static final class Ore {
        final String name;
        final Material icon;
        final Set<Material> targets;
        final Color color;

        Ore(String name, Material icon, Color color, Material... targets) {
            this.name = name;
            this.icon = icon;
            this.color = color;
            Set<Material> set = EnumSet.noneOf(Material.class);
            for (Material m : targets) if (m != null) set.add(m);
            this.targets = set;
        }
    }

    private final AntiXrayPlugin plugin;
    private final List<Ore> ores = new ArrayList<>();
    private final Map<UUID, List<Entity>> markers = new HashMap<>();
    private final Map<UUID, BukkitTask> removeTasks = new HashMap<>();

    OreFinder(AntiXrayPlugin plugin) {
        this.plugin = plugin;
        add("Kohle", Material.COAL_ORE, Color.fromRGB(70, 70, 70), "COAL_ORE", "DEEPSLATE_COAL_ORE");
        add("Kupfer", Material.COPPER_ORE, Color.fromRGB(220, 120, 60), "COPPER_ORE", "DEEPSLATE_COPPER_ORE");
        add("Eisen", Material.IRON_ORE, Color.fromRGB(216, 185, 160), "IRON_ORE", "DEEPSLATE_IRON_ORE");
        add("Gold", Material.GOLD_ORE, Color.fromRGB(252, 221, 80), "GOLD_ORE", "DEEPSLATE_GOLD_ORE", "NETHER_GOLD_ORE");
        add("Redstone", Material.REDSTONE_ORE, Color.fromRGB(240, 40, 40), "REDSTONE_ORE", "DEEPSLATE_REDSTONE_ORE");
        add("Lapis", Material.LAPIS_ORE, Color.fromRGB(40, 90, 230), "LAPIS_ORE", "DEEPSLATE_LAPIS_ORE");
        add("Diamant", Material.DIAMOND_ORE, Color.fromRGB(60, 230, 220), "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE");
        add("Smaragd", Material.EMERALD_ORE, Color.fromRGB(40, 220, 90), "EMERALD_ORE", "DEEPSLATE_EMERALD_ORE");
        add("Nether-Quarz", Material.NETHER_QUARTZ_ORE, Color.fromRGB(235, 225, 215), "NETHER_QUARTZ_ORE");
        add("Antiker Schutt", Material.ANCIENT_DEBRIS, Color.fromRGB(160, 95, 70), "ANCIENT_DEBRIS");
        add("Truhen", Material.CHEST, Color.fromRGB(200, 150, 60), "CHEST", "TRAPPED_CHEST", "BARREL");
        add("Spawner", Material.SPAWNER, Color.fromRGB(120, 180, 210), "SPAWNER");
    }

    private void add(String name, Material icon, Color color, String... targetNames) {
        Material[] mats = new Material[targetNames.length];
        for (int i = 0; i < targetNames.length; i++) mats[i] = Material.matchMaterial(targetNames[i]);
        ores.add(new Ore(name, icon, color, mats));
    }

    // ------------------------------------------------------------------ Einstellungen

    private boolean enabled() {
        return plugin.getConfig().getBoolean("ore-finder.enabled", true);
    }

    private int radius() {
        return Math.max(8, Math.min(96, plugin.getConfig().getInt("ore-finder.radius", 48)));
    }

    private int highlightSeconds() {
        return Math.max(3, Math.min(120, plugin.getConfig().getInt("ore-finder.highlight-seconds", 20)));
    }

    private int maxResults() {
        return Math.max(10, Math.min(2000, plugin.getConfig().getInt("ore-finder.max-results", 300)));
    }

    /** Wie viele Fundstellen gleichzeitig als leuchtender Umriss markiert werden. */
    private int markerLimit() {
        return Math.max(10, Math.min(400, plugin.getConfig().getInt("ore-finder.marker-limit", 140)));
    }

    /** Darf dieser Spieler die Erz-Suche benutzen? */
    boolean mayUse(Player p) {
        return enabled() && (plugin.isBypassed(p.getName())
                || p.hasPermission("antixray.bypass")
                || p.hasPermission("antixray.finder"));
    }

    /** Hinweis an einen Spieler, der gerade freigeschaltet wurde. */
    void notifyGranted(Player p) {
        if (!enabled() || !plugin.getConfig().getBoolean("ore-finder.notify-on-bypass", true)) return;
        p.sendMessage(ChatColor.AQUA + "Erz-Suche freigeschaltet. " + ChatColor.GRAY
                + "Öffne sie mit " + ChatColor.WHITE + "/erze" + ChatColor.GRAY + ".");
    }

    // ------------------------------------------------------------------ GUI

    private static final class FinderHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Nur für Spieler.");
            return true;
        }
        if (!enabled()) {
            p.sendMessage(ChatColor.RED + "Die Erz-Suche ist auf diesem Server deaktiviert.");
            return true;
        }
        if (!mayUse(p)) {
            p.sendMessage(ChatColor.RED + "Dafür bist du nicht freigeschaltet.");
            return true;
        }
        open(p);
        return true;
    }

    private void open(Player p) {
        int size = 27;
        Inventory inv = Bukkit.createInventory(new FinderHolder(), size,
                ChatColor.DARK_AQUA + "Erz-Suche " + ChatColor.GRAY + "(Radius " + radius() + ")");
        for (int i = 0; i < ores.size() && i < size; i++) {
            Ore o = ores.get(i);
            ItemStack it = new ItemStack(o.icon);
            ItemMeta meta = it.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.AQUA + o.name);
                meta.setLore(List.of(
                        ChatColor.GRAY + "Klick: in der Nähe suchen",
                        ChatColor.DARK_GRAY + "Umkreis " + radius() + " Blöcke"));
                it.setItemMeta(meta);
            }
            inv.setItem(i, it);
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof FinderHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= ores.size()) return;
        if (!mayUse(p)) { p.closeInventory(); return; }
        Ore o = ores.get(slot);
        p.closeInventory();
        search(p, o);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clearMarkers(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ Suche

    private void search(Player player, Ore ore) {
        World world = player.getWorld();
        int r = radius();
        int px = player.getLocation().getBlockX();
        int py = player.getLocation().getBlockY();
        int pz = player.getLocation().getBlockZ();
        int yMin = Math.max(world.getMinHeight(), py - r);
        int yMax = Math.min(world.getMaxHeight() - 1, py + r);
        int cxMin = (px - r) >> 4, cxMax = (px + r) >> 4;
        int czMin = (pz - r) >> 4, czMax = (pz + r) >> 4;

        // Snapshots auf dem Haupt-Thread einsammeln (nur geladene Chunks).
        Map<Long, ChunkSnapshot> snaps = new HashMap<>();
        for (int cx = cxMin; cx <= cxMax; cx++) {
            for (int cz = czMin; cz <= czMax; cz++) {
                if (!world.isChunkLoaded(cx, cz)) continue;
                snaps.put(BlockKey.chunk(cx, cz), world.getChunkAt(cx, cz).getChunkSnapshot(false, false, false));
            }
        }

        player.sendMessage(ChatColor.GRAY + "Suche " + ChatColor.AQUA + ore.name + ChatColor.GRAY + " …");
        final int fYMin = yMin, fYMax = yMax, fR = r;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long r2 = (long) fR * fR;
            int max = maxResults();
            ChunkScanner.LongList found = new ChunkScanner.LongList();
            int count = 0;
            outer:
            for (Map.Entry<Long, ChunkSnapshot> en : snaps.entrySet()) {
                long ck = en.getKey();
                ChunkSnapshot s = en.getValue();
                int baseX = BlockKey.chunkX(ck) << 4;
                int baseZ = BlockKey.chunkZ(ck) << 4;
                for (int x = 0; x < 16; x++) {
                    int wx = baseX + x;
                    long dx = wx - px;
                    if (dx * dx > r2) continue;
                    for (int z = 0; z < 16; z++) {
                        int wz = baseZ + z;
                        long dz = wz - pz;
                        if (dx * dx + dz * dz > r2) continue;
                        for (int y = fYMin; y <= fYMax; y++) {
                            long dy = y - py;
                            if (dx * dx + dy * dy + dz * dz > r2) continue;
                            Material m;
                            try {
                                m = s.getBlockType(x, y, z);
                            } catch (Exception ex) {
                                continue;
                            }
                            if (ore.targets.contains(m)) {
                                found.add(BlockKey.pack(wx, y, wz));
                                if (++count >= max) break outer;
                            }
                        }
                    }
                }
            }
            long[] hits = found.toArray();
            Bukkit.getScheduler().runTask(plugin, () -> present(player, ore, hits, px, py, pz, fR));
        });
    }

    private void present(Player player, Ore ore, long[] hits, int px, int py, int pz, int r) {
        if (!player.isOnline()) return;
        if (hits.length == 0) {
            player.sendMessage(ChatColor.YELLOW + "Kein " + ore.name + " im Umkreis von " + r + " Blöcken gefunden.");
            clearMarkers(player.getUniqueId());
            return;
        }
        // Nach Entfernung sortieren (nächste zuerst).
        Long[] sorted = new Long[hits.length];
        for (int i = 0; i < hits.length; i++) sorted[i] = hits[i];
        java.util.Arrays.sort(sorted, Comparator.comparingLong(h -> {
            long dx = BlockKey.x(h) - px, dy = BlockKey.y(h) - py, dz = BlockKey.z(h) - pz;
            return dx * dx + dy * dy + dz * dz;
        }));

        long best = sorted[0];
        int bx = BlockKey.x(best), by = BlockKey.y(best), bz = BlockKey.z(best);
        double dist = Math.sqrt((double) (bx - px) * (bx - px) + (double) (by - py) * (by - py) + (double) (bz - pz) * (bz - pz));
        String vert = by > py ? (by - py) + " höher" : by < py ? (py - by) + " tiefer" : "gleiche Höhe";
        player.sendMessage(ChatColor.AQUA + "" + hits.length + " " + ore.name + ChatColor.GRAY
                + (hits.length == maxResults() ? "+" : "") + " gefunden. Nächstes: "
                + ChatColor.WHITE + bx + " " + by + " " + bz
                + ChatColor.GRAY + " (" + Math.round(dist) + " Blöcke " + direction(bx - px, bz - pz) + ", " + vert + ")");

        highlight(player, ore, sorted);
    }

    /** Markiert die nächsten Fundstellen mit durch-Wände-sichtbaren Umrissen. */
    private void highlight(Player player, Ore ore, Long[] sorted) {
        UUID id = player.getUniqueId();
        clearMarkers(id);

        World w = player.getWorld();
        int limit = Math.min(sorted.length, markerLimit());
        List<Entity> list = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            long h = sorted[i];
            int x = BlockKey.x(h), y = BlockKey.y(h), z = BlockKey.z(h);
            BlockData bd;
            try {
                bd = w.getBlockAt(x, y, z).getBlockData();
            } catch (Throwable ex) {
                continue;
            }
            // Block könnte inzwischen abgebaut sein.
            if (!ore.targets.contains(bd.getMaterial())) continue;
            try {
                BlockDisplay d = w.spawn(new Location(w, x, y, z), BlockDisplay.class, e -> {
                    e.setBlock(bd);
                    e.setGlowing(true);
                    e.setGlowColorOverride(ore.color);
                    e.setBrightness(new Display.Brightness(15, 15));
                    e.setViewRange(2.0f);
                    e.setGravity(false);
                    e.setPersistent(false);
                });
                list.add(d);
            } catch (Throwable ex) {
                // Spawn fehlgeschlagen: diese Markierung überspringen
            }
        }

        // Nur der Zielspieler soll die Umrisse sehen.
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.getUniqueId().equals(id)) continue;
            for (Entity e : list) {
                try { other.hideEntity(plugin, e); } catch (Throwable ignored) { }
            }
        }

        if (list.isEmpty()) return;
        markers.put(id, list);
        BukkitTask rm = Bukkit.getScheduler().runTaskLater(plugin, () -> clearMarkers(id), highlightSeconds() * 20L);
        removeTasks.put(id, rm);
    }

    private void clearMarkers(UUID id) {
        BukkitTask t = removeTasks.remove(id);
        if (t != null) t.cancel();
        List<Entity> l = markers.remove(id);
        if (l != null) {
            for (Entity e : l) {
                try { if (e != null && !e.isDead()) e.remove(); } catch (Throwable ignored) { }
            }
        }
    }

    void stopAll() {
        for (UUID id : new ArrayList<>(markers.keySet())) clearMarkers(id);
        for (BukkitTask t : removeTasks.values()) if (t != null) t.cancel();
        removeTasks.clear();
    }

    private static String direction(int dx, int dz) {
        if (dx == 0 && dz == 0) return "hier";
        double ang = Math.toDegrees(Math.atan2(-dx, dz)); // 0 = Süden
        if (ang < 0) ang += 360;
        String[] names = {"Süden", "Südwesten", "Westen", "Nordwesten", "Norden", "Nordosten", "Osten", "Südosten"};
        return names[(int) Math.round(ang / 45.0) % 8];
    }
}
