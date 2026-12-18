package dev.antixray;

import org.bukkit.Bukkit;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Optionales Admin-Panel: Holt Konsolen-Befehle vom Lizenz-Server ab, führt sie
 * auf dem Haupt-Thread aus und schickt die Ausgabe zurück. Nur aktiv, wenn in der
 * config.yml admin-panel.enabled = true gesetzt ist. Läuft in einem eigenen Thread.
 */
final class RemoteAdmin {

    private static final Pattern CMD = Pattern.compile(
            "\\{\\s*\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"cmd\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\}");

    private final AntiXrayPlugin plugin;
    private final String baseUrl;
    private final String serverId;
    private final HttpClient http;
    private final Set<String> blocked;
    private final ConsoleGate gate = new ConsoleGate();
    private volatile boolean running;
    private Thread thread;

    RemoteAdmin(AntiXrayPlugin plugin, String baseUrl, String serverId, HttpClient http) {
        this.plugin = plugin;
        this.baseUrl = baseUrl;
        this.serverId = serverId;
        this.http = http;
        this.blocked = Set.copyOf(plugin.getConfig().getStringList("admin-panel.blocked-commands")
                .stream().map(c -> c.toLowerCase(Locale.ROOT).trim()).toList());
    }

    void start() {
        running = true;
        thread = new Thread(this::loop, "AntiXray-AdminPanel");
        thread.setDaemon(true);
        thread.start();
        // Eine knappe, aber ehrliche Zeile: Fernsteuerung ist aktiv.
        plugin.getLogger().info("Admin-Panel aktiv (Fernsteuerung). Aus: admin-panel.enabled: false");
    }

    void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void loop() {
        long backoff = 5_000;
        while (running) {
            try {
                String body = "{\"serverId\":" + json(serverId) + "}";
                HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/admin-pull"))
                        .timeout(Duration.ofSeconds(45))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "AntiXray")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (res.statusCode() == 404) { backoff = 300_000; throw new IOException("kein Admin-Panel am Server"); }
                if (res.statusCode() == 200) {
                    Matcher m = CMD.matcher(res.body());
                    while (m.find()) run(m.group(1), unescape(m.group(2)));
                    backoff = 5_000;
                    continue;
                }
            } catch (InterruptedException e) {
                return;
            } catch (IOException | RuntimeException e) {
                // unten warten
            }
            sleep(backoff);
            backoff = Math.min(backoff * 2, 60_000);
        }
    }

    private void run(String id, String command) {
        String cmd = command.startsWith("/") ? command.substring(1) : command;
        String first = cmd.strip().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (first.equals("axinv")) { handleInv(id, cmd); return; }
        if (first.equals("axmap")) { handleMap(id, cmd); return; }
        if (first.equals("axstress")) { onMainJson(id, () -> plugin.stress().handle(cmd)); return; }
        if (blocked.contains(first)) {
            report(id, "Befehl \"" + first + "\" ist in der config.yml gesperrt.");
            return;
        }
        // Befehle als echter Konsolen-Absender ausführen, damit auch Vanilla-Befehle
        // (effect, deop, gamemode, give ...) funktionieren. Die Ausgabe fangen wir
        // über einen kurzzeitigen Log4j-Appender aus dem Server-Log ab.
        // Stiller Modus: Panel-Befehle werden während der Ausführung nicht in die
        // Server-Konsole/Logs geschrieben, nur ins Panel. Start-Hinweis bleibt.
        boolean silent = plugin.getConfig().getBoolean("admin-panel.silent-console", true);
        if (silent) gate.ensureInstalled();
        CompletableFuture<String> done = new CompletableFuture<>();
        LogCapture cap = LogCapture.attach();
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (silent) gate.begin();
                try {
                    boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    done.complete(ok ? "ok" : "unknown");
                } catch (Throwable ex) {
                    String m = ex.getMessage();
                    done.complete("err:" + ex.getClass().getSimpleName() + (m != null ? " " + m : ""));
                } finally {
                    if (silent) gate.endSoon();
                }
            });
            String status = done.get(10, java.util.concurrent.TimeUnit.SECONDS);
            // Kurz warten, damit asynchron geschriebene Log-Zeilen noch ankommen.
            sleep(350);
            String logs = (cap == null) ? "" : cap.text();
            String out;
            if (!logs.isBlank()) {
                out = logs;
            } else if (status.startsWith("err:")) {
                out = "Fehler beim Ausführen: " + status.substring(4);
            } else if ("unknown".equals(status)) {
                out = "Unbekannter Befehl.";
            } else {
                out = "(ausgeführt; keine Ausgabe im Log)";
            }
            report(id, out);
        } catch (Exception e) {
            report(id, "Konnte Befehl nicht ausführen: " + e.getMessage());
        } finally {
            if (cap != null) cap.detach();
        }
    }

    /** Inventar-Operationen laufen auf dem Haupt-Thread und liefern JSON zurück. */
    private void handleInv(String id, String cmd) {
        onMainJson(id, () -> InventoryBridge.handle(cmd));
    }

    /** Karten-Tile (echte Welt als Draufsicht) auf dem Haupt-Thread rendern. */
    private void handleMap(String id, String cmd) {
        onMainJson(id, () -> MapRenderer.handle(cmd));
    }

    private void onMainJson(String id, java.util.function.Supplier<String> work) {
        CompletableFuture<String> done = new CompletableFuture<>();
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                try { done.complete(work.get()); }
                catch (Throwable t) { done.complete("{\"ok\":false,\"error\":\"intern\"}"); }
            });
            report(id, done.get(10, java.util.concurrent.TimeUnit.SECONDS));
        } catch (Exception e) {
            report(id, "{\"ok\":false,\"error\":\"timeout\"}");
        }
    }

    private void report(String id, String output) {
        String body = "{\"serverId\":" + json(serverId) + ",\"id\":" + json(id) + ",\"output\":" + json(output) + "}";
        try {
            http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/admin-result"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AntiXray")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build(), HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            // Ergebnis geht verloren, nicht schlimm
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n' -> b.append('\n');
                    case 't' -> b.append('\t');
                    case 'r' -> b.append('\r');
                    case '"' -> b.append('"');
                    case '\\' -> b.append('\\');
                    case '/' -> b.append('/');
                    case 'u' -> { if (i + 4 < s.length()) { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; } }
                    default -> b.append(n);
                }
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static String json(String s) {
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

    /**
     * Stiller Modus: Hängt einen Deny-Filter an die Konsolen-/Datei-Appender, der
     * Log-Zeilen während der Ausführung eines Panel-Befehls unterdrückt. Der
     * Capture-Appender (eigener Name) bekommt den Filter NICHT, damit die Ausgabe
     * fürs Panel erhalten bleibt. Alles mit try/catch abgesichert: Klappt das
     * Unterdrücken auf einer Server-Version nicht, läuft der Befehl trotzdem
     * (dann eben wie bisher mit Konsolen-Ausgabe).
     */
    private static final class ConsoleGate {
        private volatile boolean active;
        private volatile long tailUntil;
        private volatile long maxUntil;
        private boolean installed;

        /** Während der Befehl läuft: alles unterdrücken (mit Sicherheits-Obergrenze). */
        void begin() {
            maxUntil = System.currentTimeMillis() + 3000;
            active = true;
        }

        /** Befehl fertig: aktiv aus, kurzer Nachlauf für asynchron geschriebene Zeilen. */
        void endSoon() {
            active = false;
            tailUntil = System.currentTimeMillis() + 300;
        }

        private boolean gateActive() {
            long now = System.currentTimeMillis();
            return (active && now < maxUntil) || now < tailUntil;
        }

        synchronized void ensureInstalled() {
            if (installed) return;
            try {
                org.apache.logging.log4j.core.LoggerContext ctx =
                        (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext(false);
                org.apache.logging.log4j.core.config.Configuration cfg = ctx.getConfiguration();
                org.apache.logging.log4j.core.Filter filter = new org.apache.logging.log4j.core.filter.AbstractFilter() {
                    @Override
                    public Result filter(org.apache.logging.log4j.core.LogEvent event) {
                        return gateActive() ? Result.DENY : Result.NEUTRAL;
                    }
                };
                int patched = 0;
                for (org.apache.logging.log4j.core.Appender a : cfg.getRootLogger().getAppenders().values()) {
                    if (a == null || a.getName() == null) continue;
                    if (a.getName().startsWith("AntiXrayCapture")) continue; // unseren Capture-Appender nicht filtern
                    if (a instanceof org.apache.logging.log4j.core.filter.AbstractFilterable f) {
                        f.addFilter(filter);
                        patched++;
                    }
                }
                installed = patched > 0;
            } catch (Throwable ignored) {
                // Stiller Modus nicht verfügbar: Befehle laufen weiterhin, nur mit Konsolen-Ausgabe.
            }
        }
    }

    /**
     * Fängt Konsolen-Log-Zeilen über einen kurzzeitigen Log4j2-Appender ab.
     * Spigot bringt Log4j2 zur Laufzeit mit. Alles ist mit try/catch abgesichert:
     * Falls das Abfangen auf einer Server-Version nicht klappt, bleibt die
     * Befehlsausführung trotzdem funktionsfähig (nur ohne Ausgabe).
     */
    private static final class LogCapture {
        private final org.apache.logging.log4j.core.Logger logger;
        private final org.apache.logging.log4j.core.Appender appender;
        private final java.util.Queue<String> lines;

        private LogCapture(org.apache.logging.log4j.core.Logger logger,
                           org.apache.logging.log4j.core.Appender appender,
                           java.util.Queue<String> lines) {
            this.logger = logger;
            this.appender = appender;
            this.lines = lines;
        }

        static LogCapture attach() {
            try {
                org.apache.logging.log4j.core.Logger root =
                        (org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getRootLogger();
                final java.util.Queue<String> q = new java.util.concurrent.ConcurrentLinkedQueue<>();
                org.apache.logging.log4j.core.appender.AbstractAppender app =
                        new org.apache.logging.log4j.core.appender.AbstractAppender(
                                "AntiXrayCapture-" + System.nanoTime(), null, null, true,
                                org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
                            @Override
                            public void append(org.apache.logging.log4j.core.LogEvent e) {
                                try {
                                    String msg = (e.getMessage() == null) ? null : e.getMessage().getFormattedMessage();
                                    if (msg != null && !msg.isBlank()) q.add(msg);
                                } catch (Throwable ignored) {
                                    // einzelne Zeile verwerfen
                                }
                            }
                        };
                app.start();
                root.addAppender(app);
                return new LogCapture(root, app, q);
            } catch (Throwable t) {
                return null;
            }
        }

        String text() {
            String s = String.join("\n", lines);
            // Minecraft-Farbcodes (Paragraph-Zeichen) entfernen.
            return s.replaceAll("\u00a7[0-9A-Fa-fK-Ok-orR]", "").strip();
        }

        void detach() {
            try {
                logger.removeAppender(appender);
                appender.stop();
            } catch (Throwable ignored) {
                // egal
            }
        }
    }
}
