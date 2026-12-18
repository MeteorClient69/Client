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

        Env(int maxY, Set<Material> hidden, BlockData replacement, BlockData deepslateReplacement,
            boolean fakeOres, int fakePerChunk, int fakeMaxVein, Set<Material> stoneLike,
            BlockData[] fakeData, BlockData[] fakeDataDeep, int[] fakeCumWeights, int fakeTotalWeight) {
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

        /** Dürfen in dieser Dimension Fake-Erze gesetzt werden? */
        boolean canFake() {
            return fakeOres && fakePerChunk > 0 && stoneLike != null && !stoneLike.isEmpty()
                    && fakeData != null && fakeData.length > 0 && fakeTotalWeight > 0;
        }

        /** Ist dieser Block ein "Füll"-Stein, auf dem ein Fake-Erz sitzen darf? */
        boolean isStoneLike(Material m) {
            return stoneLike.contains(m);
        }

        /** Wählt gewichtet eine Fake-Erz-Variante (deepslate, wenn passend). */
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

    /** Liefert die Dimensions-Einstellungen, oder null wenn AntiXray in dieser Welt aus ist. */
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
                        fakeOn, fakePerChunk, fakeMaxVein));
            }
        }
        return new Settings(worlds, radius, interval, useProtocolLib, envs);
    }

    private static Env buildEnv(World.Environment environment, int maxY, Set<Material> hidden,
                                BlockData repl, BlockData deepRepl,
                                boolean fakeOn, int fakePerChunk, int fakeMaxVein) {
        // Fake-Erz-Pool automatisch aus den versteckten Erzen ableiten (nur Basis-Varianten).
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
                stoneLike, fakeData, fakeDataDeep, cum, total);
    }

    /** Welche Füllblöcke dürfen heimlich zu Fake-Erz werden (undurchsichtiger Naturstein). */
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

    /** Gewicht für die Fake-Verteilung: Häufiges öfter, Wertvolles selten (glaubwürdig). */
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
