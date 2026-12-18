package dev.antixray;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Logger;

/** Unveränderliche, geparste Konfiguration. */
public final class Settings {

    /** Eine vorgetäuschte Struktur (Höhle, Spawner, Ancient City, Schatz, Unsinn ...). */
    static final class Feature {
        final BlockData fill;
        final BlockData[] cores;
        final int coreChance;   // Prozent
        final int sizeMin, sizeMax;
        final int weight;
        final boolean deepOnly; // nur unter Y=0

        Feature(BlockData fill, BlockData[] cores, int coreChance, int sizeMin, int sizeMax, int weight, boolean deepOnly) {
            this.fill = fill;
            this.cores = cores;
            this.coreChance = coreChance;
            this.sizeMin = sizeMin;
            this.sizeMax = sizeMax;
            this.weight = weight;
            this.deepOnly = deepOnly;
        }

        int size(Random r) {
            return sizeMax <= sizeMin ? sizeMin : sizeMin + r.nextInt(sizeMax - sizeMin + 1);
        }

        /** Block für eine Position: meist Füllung, manchmal ein Kern-Block. */
        BlockData block(Random r) {
            if (cores.length > 0 && r.nextInt(100) < coreChance) return cores[r.nextInt(cores.length)];
            return fill;
        }
    }

    /** Sammlung der Fake-Strukturen samt gewichteter Auswahl. */
    static final class FakeStructures {
        final boolean enabled;
        final int perChunk;
        final Feature[] features;
        private final int[] cum;
        private final int total;

        FakeStructures(boolean enabled, int perChunk, List<Feature> list) {
            this.enabled = enabled;
            this.perChunk = perChunk;
            this.features = list.toArray(new Feature[0]);
            this.cum = new int[features.length];
            int acc = 0;
            for (int i = 0; i < features.length; i++) { acc += features[i].weight; cum[i] = acc; }
            this.total = acc;
        }

        boolean canUse() {
            return enabled && perChunk > 0 && features.length > 0 && total > 0;
        }

        Feature pick(Random r) {
            int v = r.nextInt(total);
            int idx = 0;
            while (idx < cum.length && v >= cum[idx]) idx++;
            if (idx >= features.length) idx = features.length - 1;
            return features[idx];
        }
    }

    /** Einstellungen für eine Dimension. */
    public static final class Env {
        final int maxY;
        final Set<Material> hidden;
        final BlockData replacement;
        final BlockData deepslateReplacement;

        // Fake-Erze
        final boolean fakeOres;
        final int fakePerChunk;
        final int fakeMaxVein;
        final Set<Material> stoneLike;
        private final BlockData[] fakeData;
        private final BlockData[] fakeDataDeep;
        private final int[] fakeCumWeights;
        private final int fakeTotalWeight;

        // Fake-Strukturen und Fake-Layers (dimensionsübergreifend gleich)
        final FakeStructures structures;
        final FakeStructures layers;

        Env(int maxY, Set<Material> hidden, BlockData replacement, BlockData deepslateReplacement,
            boolean fakeOres, int fakePerChunk, int fakeMaxVein, Set<Material> stoneLike,
            BlockData[] fakeData, BlockData[] fakeDataDeep, int[] fakeCumWeights, int fakeTotalWeight,
            FakeStructures structures, FakeStructures layers) {
            this.maxY = maxY;
            this.hidden = hidden;
            this.replacement = replacement;
            this.deepslateReplacement = deepslateReplacement;
            this.fakeOres = fakeOres;
            this.fakePerChunk = fakePerChunk;
            this.fakeMaxVein = fakeMaxVein;
            this.stoneLike = stoneLike;
            this.fakeData = fakeData;
            this.fakeDataDeep = fakeDataDeep;
            this.fakeCumWeights = fakeCumWeights;
            this.fakeTotalWeight = fakeTotalWeight;
            this.structures = structures;
            this.layers = layers;
        }

        boolean isHidden(Material m) {
            return hidden.contains(m);
        }

        BlockData fakeFor(Material original, int y) {
            if (deepslateReplacement != null && (y < 0 || original.name().startsWith("DEEPSLATE_"))) {
                return deepslateReplacement;
            }
            return replacement;
        }

        boolean canFake() {
            return fakeOres && fakePerChunk > 0 && stoneLike != null && !stoneLike.isEmpty()
                    && fakeData != null && fakeData.length > 0 && fakeTotalWeight > 0;
        }

        boolean isStoneLike(Material m) {
            return stoneLike.contains(m);
        }

        BlockData pickFake(boolean deep, Random rng) {
            int r = rng.nextInt(fakeTotalWeight);
            int idx = 0;
            while (idx < fakeCumWeights.length && r >= fakeCumWeights[idx]) idx++;
            if (idx >= fakeData.length) idx = fakeData.length - 1;
            return (deep && fakeDataDeep[idx] != null) ? fakeDataDeep[idx] : fakeData[idx];
        }
    }

    final Set<String> worlds;
    final int revealRadius;
    final int revealIntervalTicks;
    final boolean useProtocolLib;
    final Map<World.Environment, Env> environments;

    private Settings(Set<String> worlds, int revealRadius, int revealIntervalTicks,
                     boolean useProtocolLib, Map<World.Environment, Env> environments) {
        this.worlds = worlds;
        this.revealRadius = revealRadius;
        this.revealIntervalTicks = revealIntervalTicks;
        this.useProtocolLib = useProtocolLib;
        this.environments = environments;
    }

    Env forWorld(World world) {
        if (!worlds.isEmpty() && !worlds.contains(world.getName().toLowerCase(Locale.ROOT))) {
            return null;
        }
        Env env = environments.get(world.getEnvironment());
        return (env == null || env.hidden.isEmpty()) ? null : env;
    }

    static Settings load(FileConfiguration cfg, Logger log) {
        Set<String> worlds = new HashSet<>();
        for (String w : cfg.getStringList("worlds")) {
            worlds.add(w.toLowerCase(Locale.ROOT));
        }
        int radius = Math.max(1, Math.min(16, cfg.getInt("reveal-radius", 3)));
        int interval = Math.max(1, cfg.getInt("reveal-interval-ticks", 4));
        boolean useProtocolLib = cfg.getBoolean("use-protocollib", true);

        boolean fakeOn = cfg.getBoolean("fake-ores.enabled", true);
        int fakePerChunk = Math.max(0, Math.min(400, cfg.getInt("fake-ores.per-chunk", 45)));
        int fakeMaxVein = Math.max(1, Math.min(16, cfg.getInt("fake-ores.max-vein", 4)));

        boolean structOn = cfg.getBoolean("fake-structures.enabled", true);
        int structPerChunk = Math.max(0, Math.min(16, cfg.getInt("fake-structures.per-chunk", 2)));
        FakeStructures structures = buildStructures(structOn, structPerChunk, log);

        boolean layerOn = cfg.getBoolean("fake-layers.enabled", true);
        int layerCount = Math.max(0, Math.min(32, cfg.getInt("fake-layers.count", 4)));
        FakeStructures layers = buildLayers(layerOn, layerCount);

        Map<World.Environment, Env> envs = new EnumMap<>(World.Environment.class);
        ConfigurationSection sec = cfg.getConfigurationSection("environments");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                World.Environment environment;
                try {
                    environment = World.Environment.valueOf(key.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning("Unbekannte Dimension in config.yml: " + key);
                    continue;
                }
                ConfigurationSection e = sec.getConfigurationSection(key);
                if (e == null) continue;

                Set<Material> hidden = EnumSet.noneOf(Material.class);
                for (String name : e.getStringList("hidden-blocks")) {
                    Material m = Material.matchMaterial(name);
                    if (m == null || !m.isBlock()) {
                        log.warning("Unbekannter Block in config.yml: " + name);
                    } else {
                        hidden.add(m);
                    }
                }
                BlockData repl = parseBlock(e.getString("replacement", "STONE"), Material.STONE, log);
                String deep = e.getString("deepslate-replacement");
                BlockData deepRepl = deep == null ? null : parseBlock(deep, Material.DEEPSLATE, log);

                envs.put(environment, buildEnv(environment, e.getInt("max-y", 64), hidden, repl, deepRepl,
                        fakeOn, fakePerChunk, fakeMaxVein, structures, layers));
            }
        }
        return new Settings(worlds, radius, interval, useProtocolLib, envs);
    }

    private static Env buildEnv(World.Environment environment, int maxY, Set<Material> hidden,
                                BlockData repl, BlockData deepRepl,
                                boolean fakeOn, int fakePerChunk, int fakeMaxVein,
                                FakeStructures structures, FakeStructures layers) {
        List<Material> pool = new ArrayList<>();
        for (Material m : hidden) {
            String n = m.name();
            if (n.startsWith("DEEPSLATE_")) continue;
            if (n.endsWith("_ORE") || n.equals("ANCIENT_DEBRIS")) pool.add(m);
        }
        BlockData[] fakeData;
        BlockData[] fakeDataDeep;
        int[] cum;
        int total;
        if (pool.isEmpty()) {
            fakeData = new BlockData[0];
            fakeDataDeep = new BlockData[0];
            cum = new int[0];
            total = 0;
        } else {
            fakeData = new BlockData[pool.size()];
            fakeDataDeep = new BlockData[pool.size()];
            cum = new int[pool.size()];
            int acc = 0;
            for (int i = 0; i < pool.size(); i++) {
                Material m = pool.get(i);
                fakeData[i] = m.createBlockData();
                Material deepVar = Material.matchMaterial("DEEPSLATE_" + m.name());
                fakeDataDeep[i] = (deepVar != null && deepVar.isBlock()) ? deepVar.createBlockData() : null;
                acc += weightFor(m);
                cum[i] = acc;
            }
            total = acc;
        }

        Set<Material> stoneLike = stoneLikeFor(environment, repl, deepRepl);

        return new Env(maxY, hidden, repl, deepRepl, fakeOn, fakePerChunk, fakeMaxVein,
                stoneLike, fakeData, fakeDataDeep, cum, total, structures, layers);
    }

    /** Themen für komplett gefüllte 1-Block-Scheiben (Layers). */
    private static FakeStructures buildLayers(boolean enabled, int count) {
        List<Feature> list = new ArrayList<>();
        if (enabled && count > 0) {
            // Volle Erz-Scheiben
            layerFill(list, "DIAMOND_ORE", 10);
            layerFill(list, "EMERALD_ORE", 8);
            layerFill(list, "GOLD_ORE", 10);
            layerFill(list, "REDSTONE_ORE", 10);
            layerFill(list, "LAPIS_ORE", 8);
            layerFill(list, "IRON_ORE", 10);
            layerFill(list, "COAL_ORE", 10);
            layerFill(list, "ANCIENT_DEBRIS", 6);
            // Luft-Schnitte (wie durchgeschnitten)
            layerFill(list, "AIR", 18);
            // Ancient-City-Scheibe (mit Streuung)
            addFeature(list, "SCULK", new String[]{"SCULK_CATALYST", "SCULK_SHRIEKER", "SCULK_SENSOR", "REINFORCED_DEEPSLATE"}, 10, 1, 1, 12, false);
            // Schatz- und Unsinns-Scheiben
            layerFill(list, "GOLD_BLOCK", 6);
            layerFill(list, "DIAMOND_BLOCK", 5);
            layerFill(list, "EMERALD_BLOCK", 5);
            layerFill(list, "NETHERITE_BLOCK", 4);
            layerFill(list, "SPAWNER", 3);
        }
        return new FakeStructures(enabled, count, list);
    }

    private static void layerFill(List<Feature> list, String fillName, int weight) {
        BlockData f = bd(fillName);
        if (f != null) list.add(new Feature(f, new BlockData[0], 0, 1, 1, weight, false));
    }

    // ------------------------------------------------------------------ Fake-Strukturen

    private static FakeStructures buildStructures(boolean enabled, int perChunk, Logger log) {
        List<Feature> list = new ArrayList<>();
        if (enabled && perChunk > 0) {
            BlockData air = bd("AIR");
            if (air != null) {
                // Leere Höhle
                list.add(new Feature(air, new BlockData[0], 0, 14, 40, 30, false));
                // Spawner-Nest
                addFeature(list, air, new String[]{"SPAWNER"}, 45, 5, 9, 12, false);
                // Verlies (Spawner + Truhen + Spinnweben)
                addFeature(list, air, new String[]{"SPAWNER", "CHEST", "COBWEB", "MOSSY_COBBLESTONE"}, 22, 10, 18, 14, false);
                // Mineshaft
                addFeature(list, air, new String[]{"OAK_PLANKS", "OAK_FENCE", "RAIL", "COBWEB", "CHEST", "TORCH"}, 25, 16, 30, 12, false);
                // Schatzkammer (offensichtlich zu gut)
                addFeature(list, air, new String[]{"CHEST", "GOLD_BLOCK", "DIAMOND_BLOCK", "EMERALD_BLOCK"}, 55, 6, 12, 8, false);
            }
            // Ancient City (nur tief), Füllung = Sculk
            addFeature(list, "SCULK", new String[]{"SCULK_CATALYST", "SCULK_SHRIEKER", "SCULK_SENSOR",
                    "REINFORCED_DEEPSLATE", "SOUL_LANTERN", "CHEST"}, 18, 25, 55, 10, true);
            // Völliger Unsinn: massive Blöcke, die klar nicht stimmen können
            for (String n : new String[]{"DIAMOND_BLOCK", "EMERALD_BLOCK", "NETHERITE_BLOCK", "BEACON", "GOLD_BLOCK", "ANCIENT_DEBRIS"}) {
                BlockData f = bd(n);
                if (f != null) list.add(new Feature(f, new BlockData[0], 0, 8, 16, 4, false));
            }
        }
        if (list.isEmpty() && enabled && perChunk > 0) {
            log.warning("Fake-Strukturen aktiviert, aber keine passenden Blöcke gefunden.");
        }
        return new FakeStructures(enabled, perChunk, list);
    }

    private static void addFeature(List<Feature> list, String fillName, String[] coreNames,
                                   int coreChance, int sizeMin, int sizeMax, int weight, boolean deepOnly) {
        addFeature(list, bd(fillName), coreNames, coreChance, sizeMin, sizeMax, weight, deepOnly);
    }

    private static void addFeature(List<Feature> list, BlockData fill, String[] coreNames,
                                   int coreChance, int sizeMin, int sizeMax, int weight, boolean deepOnly) {
        if (fill == null) return;
        List<BlockData> cores = new ArrayList<>();
        for (String n : coreNames) {
            BlockData b = bd(n);
            if (b != null) cores.add(b);
        }
        list.add(new Feature(fill, cores.toArray(new BlockData[0]), coreChance, sizeMin, sizeMax, weight, deepOnly));
    }

    private static BlockData bd(String name) {
        Material m = Material.matchMaterial(name);
        return (m != null && m.isBlock()) ? m.createBlockData() : null;
    }

    private static Set<Material> stoneLikeFor(World.Environment environment, BlockData repl, BlockData deepRepl) {
        Set<Material> set = EnumSet.noneOf(Material.class);
        String[] names;
        switch (environment) {
            case NETHER -> names = new String[]{"NETHERRACK", "BLACKSTONE", "BASALT"};
            case THE_END -> names = new String[]{"END_STONE"};
            default -> names = new String[]{"STONE", "DEEPSLATE", "TUFF", "GRANITE", "DIORITE", "ANDESITE"};
        }
        for (String n : names) {
            Material m = Material.matchMaterial(n);
            if (m != null && m.isBlock() && m.isOccluding()) set.add(m);
        }
        if (repl != null && repl.getMaterial().isOccluding()) set.add(repl.getMaterial());
        if (deepRepl != null && deepRepl.getMaterial().isOccluding()) set.add(deepRepl.getMaterial());
        return set;
    }

    private static int weightFor(Material m) {
        String n = m.name();
        if (n.contains("COAL")) return 30;
        if (n.contains("COPPER")) return 24;
        if (n.contains("IRON")) return 24;
        if (n.contains("NETHER_QUARTZ") || n.equals("NETHER_QUARTZ_ORE")) return 22;
        if (n.contains("REDSTONE")) return 14;
        if (n.contains("LAPIS")) return 10;
        if (n.contains("GOLD")) return 8;
        if (n.contains("DIAMOND")) return 5;
        if (n.contains("EMERALD")) return 3;
        if (n.contains("ANCIENT_DEBRIS")) return 3;
        return 6;
    }

    private static BlockData parseBlock(String name, Material fallback, Logger log) {
        Material m = Material.matchMaterial(name);
        if (m == null || !m.isBlock()) {
            log.warning("Unbekannter Ersatzblock '" + name + "', nutze " + fallback);
            m = fallback;
        }
        return m.createBlockData();
    }
}
