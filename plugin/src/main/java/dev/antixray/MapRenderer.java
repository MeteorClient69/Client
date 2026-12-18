package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.Base64;
import java.util.Locale;

/**
 * Rendert die ECHTE Welt des Servers als Draufsicht (wie Dynmap/BlueMap, vereinfacht):
 * Für jede Blocksäule im Bereich wird der oberste Block genommen, in eine Farbe
 * übersetzt und mit einer leichten Höhen-Schattierung versehen. Nur bereits geladene
 * Chunks werden gelesen (es werden keine Chunks nachgeladen). Ergebnis ist ein
 * RGBA-Bild (Base64) plus Ursprung/Größe, das das Panel als Kartenhintergrund zeichnet.
 *
 * Aufruf über die Admin-Bridge als internes Verb: axmap <welt> <cx> <cz> <r>
 */
final class MapRenderer {

    private MapRenderer() {}

    static String handle(String cmd) {
        String[] t = cmd.strip().split("\\s+");
        if (t.length < 5) return "{\"ok\":false,\"error\":\"args\"}";
        String wanted = t[1].toUpperCase(Locale.ROOT);
        int cx, cz, r;
        try {
            cx = Integer.parseInt(t[2]);
            cz = Integer.parseInt(t[3]);
            r = Math.max(16, Math.min(80, Integer.parseInt(t[4])));
        } catch (NumberFormatException e) {
            return "{\"ok\":false,\"error\":\"num\"}";
        }
        World w = worldOf(wanted);
        if (w == null) return "{\"ok\":false,\"error\":\"world\"}";

        int ox = cx - r, oz = cz - r, d = r * 2;
        byte[] px = new byte[d * d * 4];
        int minY = w.getMinHeight();
        for (int iz = 0; iz < d; iz++) {
            int bz = oz + iz;
            for (int ix = 0; ix < d; ix++) {
                int bx = ox + ix;
                int o = (iz * d + ix) * 4;
                if (!w.isChunkLoaded(bx >> 4, bz >> 4)) { px[o + 3] = 0; continue; }
                int hy = w.getHighestBlockYAt(bx, bz);
                Material m = w.getBlockAt(bx, Math.max(minY, hy), bz).getType();
                int rgb = color(m);
                int hn = w.isChunkLoaded(bx >> 4, (bz - 1) >> 4) ? w.getHighestBlockYAt(bx, bz - 1) : hy;
                double relief = 1.0 + Math.max(-1, Math.min(1, hy - hn)) * 0.14;
                double tint = 0.74 + Math.max(0.0, Math.min(1.0, (hy + 64) / 384.0)) * 0.34;
                double sh = relief * tint;
                px[o] = clamp(((rgb >> 16) & 0xff) * sh);
                px[o + 1] = clamp(((rgb >> 8) & 0xff) * sh);
                px[o + 2] = clamp((rgb & 0xff) * sh);
                px[o + 3] = (byte) 255;
            }
        }
        String b64 = Base64.getEncoder().encodeToString(px);
        return "{\"ok\":true,\"world\":\"" + wanted + "\",\"ox\":" + ox + ",\"oz\":" + oz
                + ",\"w\":" + d + ",\"h\":" + d + ",\"px\":\"" + b64 + "\"}";
    }

    private static byte clamp(double v) {
        int i = (int) Math.round(v);
        return (byte) (i < 0 ? 0 : i > 255 ? 255 : i);
    }

    private static World worldOf(String env) {
        World.Environment e = switch (env) {
            case "NETHER" -> World.Environment.NETHER;
            case "THE_END" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == e) return w;
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    /** Grobe, aber ordentliche Farbzuordnung oberster Blöcke. */
    private static int color(Material m) {
        String n = m.name();
        if (m.isAir()) return 0x0a0d12;
        if (n.contains("WATER") || n.contains("KELP") || n.contains("SEAGRASS")) return 0x3a5fab;
        if (n.contains("LAVA") || n.contains("MAGMA") || n.contains("FIRE")) return 0xd1570f;
        if (n.equals("GRASS_BLOCK") || n.contains("LEAVES") || n.contains("MOSS")
                || n.contains("GRASS") || n.contains("FERN") || n.contains("VINE")
                || n.contains("BAMBOO") || n.contains("CACTUS") || n.contains("LILY")
                || n.contains("AZALEA") || n.contains("SUGAR_CANE")) return 0x5a8f3a;
        if (n.contains("PODZOL") || n.contains("ROOTED_DIRT") || n.contains("DIRT_PATH")) return 0x6a4f33;
        if (n.contains("SNOW") || n.equals("POWDER_SNOW")) return 0xeef4f8;
        if (n.contains("ICE")) return 0x9cc4e4;
        if (n.contains("SAND") && !n.contains("SANDSTONE")) return n.contains("RED") ? 0xa8552b : 0xdbcf98;
        if (n.contains("SANDSTONE")) return 0xd8ca8f;
        if (n.contains("GRAVEL")) return 0x8a8683;
        if (n.contains("CLAY")) return 0x9aa2ad;
        if (n.contains("DIRT") || n.contains("MUD") || n.contains("FARMLAND") || n.contains("COARSE")) return 0x79553a;
        if (n.contains("NETHERRACK") || n.contains("NETHER_WART") || n.contains("CRIMSON")) return 0x6a2b2b;
        if (n.contains("WARPED")) return 0x2b6a63;
        if (n.contains("SOUL")) return 0x4a3a2c;
        if (n.contains("BLACKSTONE") || n.contains("BASALT") || n.contains("OBSIDIAN")) return 0x2b2b35;
        if (n.contains("END_STONE") || n.contains("PURPUR")) return 0xd9d7a3;
        if (n.contains("SCULK")) return 0x1d343a;
        if (n.contains("PRISMARINE")) return 0x2f8a7e;
        if (n.contains("LOG") || n.contains("WOOD") || n.contains("PLANK") || n.contains("STEM")
                || n.contains("HYPHAE") || n.contains("STRIPPED")) return 0x8a6a3f;
        if (n.contains("DEEPSLATE")) return 0x3a3a41;
        if (n.contains("TUFF") || n.contains("ANDESITE") || n.contains("COBBLE")
                || n.contains("STONE") || n.contains("GRANITE") || n.contains("DIORITE")
                || n.contains("BEDROCK") || n.contains("ORE")) return 0x7c7f86;
        if (n.contains("WOOL") || n.contains("CONCRETE") || n.contains("TERRACOTTA")
                || n.contains("GLASS") || n.contains("WHITE")) return 0xb0b4bb;
        if (n.contains("GOLD")) return 0xe4c24a;
        if (n.contains("DIAMOND") || n.contains("EMERALD")) return 0x4fd1c0;
        if (n.contains("IRON") || n.contains("NETHERITE") || n.contains("ANVIL")) return 0x9a9aa2;
        // Fallback: aus dem Namen eine stabile Farbe ableiten.
        int h = 0;
        for (int i = 0; i < n.length(); i++) h = h * 31 + n.charAt(i);
        return 0x606060 | ((h & 0x3f3f3f));
    }
}
