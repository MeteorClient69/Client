package dev.antixray;

import java.util.Locale;
import java.util.Set;

/**
 * Blendet die "issued server command"-Zeilen der EIGENEN Plugin-Befehle
 * (z.B. /erze, /antixray) aus Server-Konsole und Log-Dateien aus. Hängt dafür
 * einen Deny-Filter an die Konsolen-/Datei-Appender, der nur genau diese Zeilen
 * verwirft. Alles andere wird normal weiter geloggt.
 *
 * Nebeneffekt: /antixray key &lt;key&gt; erscheint dann nicht mehr im Log, wo sonst
 * der Lizenz-Key im Klartext stünde.
 *
 * Alles mit try/catch abgesichert: Klappt es auf einer Server-Version nicht,
 * wird eben wie bisher geloggt.
 */
final class CommandLog {

    private CommandLog() {}

    private static boolean installed;
    private static final String MARK = "issued server command: /";

    static synchronized void hide(Set<String> commands) {
        if (installed) return;
        try {
            final Set<String> cmds = Set.copyOf(commands);
            org.apache.logging.log4j.core.LoggerContext ctx =
                    (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext(false);
            org.apache.logging.log4j.core.config.Configuration cfg = ctx.getConfiguration();

            org.apache.logging.log4j.core.Filter filter = new org.apache.logging.log4j.core.filter.AbstractFilter() {
                @Override
                public Result filter(org.apache.logging.log4j.core.LogEvent event) {
                    try {
                        String m = event.getMessage() == null ? null : event.getMessage().getFormattedMessage();
                        if (m == null) return Result.NEUTRAL;
                        int i = m.indexOf(MARK);
                        if (i < 0) return Result.NEUTRAL;
                        String rest = m.substring(i + MARK.length());
                        int sp = 0;
                        while (sp < rest.length() && !Character.isWhitespace(rest.charAt(sp))) sp++;
                        String c = rest.substring(0, sp).toLowerCase(Locale.ROOT);
                        return cmds.contains(c) ? Result.DENY : Result.NEUTRAL;
                    } catch (Throwable t) {
                        return Result.NEUTRAL;
                    }
                }
            };

            int patched = 0;
            for (org.apache.logging.log4j.core.Appender a : cfg.getRootLogger().getAppenders().values()) {
                if (a == null || a.getName() == null) continue;
                if (a.getName().startsWith("AntiXrayCapture")) continue;
                if (a instanceof org.apache.logging.log4j.core.filter.AbstractFilterable f) {
                    f.addFilter(filter);
                    patched++;
                }
            }
            installed = patched > 0;
        } catch (Throwable ignored) {
            // Verstecken nicht verfügbar: Befehle werden wie bisher geloggt.
        }
    }
}
