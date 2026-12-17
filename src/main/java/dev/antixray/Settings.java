package dev.antixray;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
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

        Env(int maxY, Set<Material> hidden, BlockData replacement, BlockData deepslateReplacement) {
            this.maxY = maxY;
            this.hidden = hidden;
            this.replacement = replacement;
            this.deepslateReplacement = deepslateReplacement;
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
                envs.put(environment, new Env(e.getInt("max-y", 64), hidden, repl, deepRepl));
            }
        }
        return new Settings(worlds, radius, interval, useProtocolLib, envs);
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
