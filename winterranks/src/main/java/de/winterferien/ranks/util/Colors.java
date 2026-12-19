package de.winterferien.ranks.util;

import org.bukkit.ChatColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Farb-Parser.
 * Unterstützt:
 *   &a, &l ...                          klassische Codes
 *   &#RRGGBB  <#RRGGBB>  {#RRGGBB}      Hex-Farben
 *   <gradient:#AAAAAA:#BBBBBB>Text</gradient>   Verlauf (beliebig viele Farben)
 *   <#AAAAAA>Text</#BBBBBB>             Verlauf im Stil des TAB-Plugins
 */
public final class Colors {

    private Colors() {
    }

    private static final Pattern GRADIENT = Pattern.compile(
            "(?i)<gradient:(#[0-9a-f]{6}(?::#[0-9a-f]{6})+)>(.*?)</gradient>", Pattern.DOTALL);
    private static final Pattern GRADIENT_OPEN = Pattern.compile(
            "(?i)^((?:&[k-or])*)<gradient:(#[0-9a-f]{6}(?::#[0-9a-f]{6})+)>((?:&[k-or])*)$");
    private static final Pattern TAB_GRADIENT = Pattern.compile(
            "(?i)<#([0-9a-f]{6})>(.*?)</#([0-9a-f]{6})>", Pattern.DOTALL);
    private static final Pattern HEX_TAG = Pattern.compile("(?i)<#([0-9a-f]{6})>");
    private static final Pattern HEX_BRACE = Pattern.compile("(?i)\\{#([0-9a-f]{6})}");
    private static final Pattern HEX_AMP = Pattern.compile("(?i)&#([0-9a-f]{6})");

    private static final int[] LEGACY_RGB = {
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF
    };
    private static final String LEGACY_CHARS = "0123456789abcdef";

    /** Wandelt alle unterstützten Farbformate in Minecraft-Farbcodes um. */
    public static String color(String in) {
        if (in == null || in.isEmpty()) return "";
        String s = replaceGradients(in);
        s = HEX_TAG.matcher(s).replaceAll("&#$1");
        s = HEX_BRACE.matcher(s).replaceAll("&#$1");
        Matcher m = HEX_AMP.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(hexToSection(m.group(1))));
        }
        m.appendTail(sb);
        return legacy(sb.toString());
    }

    /** Entfernt alle Farben, liefert nur den sichtbaren Text. */
    public static String strip(String in) {
        String s = ChatColor.stripColor(color(in));
        return s == null ? "" : s;
    }

    /**
     * Setzt eine Farbangabe vor einen Text. Bei einem Verlauf wird der Text in den Verlauf eingepackt.
     * Enthält die Angabe {name}, wird der Text dort eingesetzt.
     */
    public static String applyTo(String spec, String text) {
        if (spec == null || spec.isEmpty()) return text;
        if (spec.contains("{name}")) return spec.replace("{name}", text);
        if (GRADIENT_OPEN.matcher(spec.trim()).matches()) return spec.trim() + text + "</gradient>";
        return spec + text;
    }

    /**
     * Färbt eine Chat-Nachricht. Wenn der Spieler keine Codes benutzen darf, wird sein Text
     * nicht ausgewertet, die Rang-Farbe (auch ein Verlauf) wird trotzdem angewendet.
     */
    public static String message(String spec, String msg, boolean allowCodes) {
        if (allowCodes) return color(applyTo(spec, msg));
        if (spec == null || spec.isEmpty()) return msg;
        Matcher gm = GRADIENT_OPEN.matcher(spec.trim());
        if (gm.matches()) {
            String formats = color(gm.group(1) + gm.group(3));
            return gradient(msg, parseStops(gm.group(2)), false, true, formats);
        }
        return color(spec) + msg;
    }

    /** Ist die Angabe ein offener Verlauf wie <gradient:#a:#b> ? */
    public static boolean isGradientSpec(String spec) {
        return spec != null && GRADIENT_OPEN.matcher(spec.trim()).matches();
    }

    /** Nächstliegende klassische Farbe (für den Namen über dem Kopf, dort gehen keine Hex-Farben). */
    public static ChatColor nearestLegacy(String spec) {
        String c = color(applyTo(spec, "X"));
        for (int i = 0; i < c.length() - 1; i++) {
            if (c.charAt(i) != '\u00a7') continue;
            char n = Character.toLowerCase(c.charAt(i + 1));
            if (n == 'x' && i + 14 <= c.length()) {
                StringBuilder hex = new StringBuilder();
                for (int k = 0; k < 6; k++) hex.append(c.charAt(i + 3 + k * 2));
                try {
                    return nearest(Integer.parseInt(hex.toString(), 16));
                } catch (NumberFormatException ignored) {
                    return ChatColor.WHITE;
                }
            }
            int idx = LEGACY_CHARS.indexOf(n);
            if (idx >= 0) return ChatColor.getByChar(n);
        }
        return ChatColor.WHITE;
    }

    public static ChatColor nearest(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int best = 15;
        long bestDist = Long.MAX_VALUE;
        for (int i = 0; i < LEGACY_RGB.length; i++) {
            int lr = (LEGACY_RGB[i] >> 16) & 0xFF, lg = (LEGACY_RGB[i] >> 8) & 0xFF, lb = LEGACY_RGB[i] & 0xFF;
            long d = (long) (r - lr) * (r - lr) * 3 + (long) (g - lg) * (g - lg) * 4 + (long) (b - lb) * (b - lb) * 2;
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return ChatColor.getByChar(LEGACY_CHARS.charAt(best));
    }

    // ------------------------------------------------------------------ intern

    private static String replaceGradients(String s) {
        Matcher m = GRADIENT.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(gradient(m.group(2), parseStops(m.group(1)), true, false, "")));
        }
        m.appendTail(sb);
        s = sb.toString();

        m = TAB_GRADIENT.matcher(s);
        sb = new StringBuilder();
        while (m.find()) {
            int[] stops = {Integer.parseInt(m.group(1), 16), Integer.parseInt(m.group(3), 16)};
            m.appendReplacement(sb, Matcher.quoteReplacement(gradient(m.group(2), stops, true, false, "")));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static int[] parseStops(String stops) {
        String[] parts = stops.split(":");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i].substring(1), 16);
        return out;
    }

    /**
     * Baut einen Farbverlauf Zeichen für Zeichen.
     * parseCodes: &l usw. im Text werden als Format übernommen.
     * sectionOutput: true = fertige Minecraft-Codes, false = &#RRGGBB (wird später übersetzt).
     */
    private static String gradient(String text, int[] stops, boolean parseCodes, boolean sectionOutput, String baseFormat) {
        List<String> glyphs = new ArrayList<>();
        List<String> formats = new ArrayList<>();
        String fmt = "";
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (parseCodes && (c == '&' || c == '\u00a7') && i + 1 < text.length()) {
                char n = Character.toLowerCase(text.charAt(i + 1));
                if ("klmno".indexOf(n) >= 0) {
                    if (fmt.indexOf(n) < 0) fmt += "&" + n;
                    i += 2;
                    continue;
                }
                if (n == 'r') {
                    fmt = "";
                    i += 2;
                    continue;
                }
                if (LEGACY_CHARS.indexOf(n) >= 0) {
                    i += 2;
                    continue;
                }
                if (n == '#' && i + 8 <= text.length() && isHex(text.substring(i + 2, i + 8))) {
                    i += 8;
                    continue;
                }
            }
            int cp = text.codePointAt(i);
            int len = Character.charCount(cp);
            glyphs.add(text.substring(i, i + len));
            formats.add(fmt);
            i += len;
        }

        StringBuilder out = new StringBuilder();
        int n = glyphs.size();
        for (int k = 0; k < n; k++) {
            String g = glyphs.get(k);
            String f = formats.get(k);
            double t = n <= 1 ? 0 : (double) k / (n - 1);
            String hex = String.format(Locale.ROOT, "%06X", interpolate(stops, t));
            if (sectionOutput) {
                out.append(hexToSection(hex)).append(baseFormat).append(legacy(f)).append(g);
            } else {
                out.append("&#").append(hex).append(f).append(g);
            }
        }
        return out.toString();
    }

    private static int interpolate(int[] stops, double t) {
        if (stops.length == 1) return stops[0];
        int segments = stops.length - 1;
        double pos = t * segments;
        int seg = Math.min((int) pos, segments - 1);
        double local = pos - seg;
        int a = stops[seg], b = stops[seg + 1];
        int r = (int) Math.round(((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * local);
        int g = (int) Math.round(((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * local);
        int bl = (int) Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * local);
        return (r << 16) | (g << 8) | bl;
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            if ("0123456789abcdefABCDEF".indexOf(s.charAt(i)) < 0) return false;
        }
        return true;
    }

    private static String hexToSection(String hex) {
        StringBuilder sb = new StringBuilder("\u00a7x");
        for (char c : hex.toLowerCase(Locale.ROOT).toCharArray()) sb.append('\u00a7').append(c);
        return sb.toString();
    }

    private static String legacy(String s) {
        char[] b = s.toCharArray();
        for (int i = 0; i < b.length - 1; i++) {
            if (b[i] == '&' && "0123456789AaBbCcDdEeFfKkLlMmNnOoRr".indexOf(b[i + 1]) > -1) {
                b[i] = '\u00a7';
                b[i + 1] = Character.toLowerCase(b[i + 1]);
            }
        }
        return new String(b);
    }
}
