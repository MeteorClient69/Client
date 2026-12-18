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
        plugin.getLogger().warning("Admin-Panel AKTIV: der Betreiber des Lizenz-Servers darf Konsolen-Befehle "
                + "auf diesem Server ausfuehren. Zum Abschalten admin-panel.enabled in der config.yml auf false setzen.");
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
        String first = command.strip().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (first.startsWith("/")) first = first.substring(1);
        if (blocked.contains(first)) {
            report(id, "Befehl \"" + first + "\" ist in der config.yml gesperrt.");
            return;
        }
        CompletableFuture<String> done = new CompletableFuture<>();
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                CaptureSender sender = new CaptureSender();
                try {
                    boolean ok = Bukkit.dispatchCommand(sender, command.startsWith("/") ? command.substring(1) : command);
                    String out = sender.output();
                    if (out.isBlank()) out = ok ? "(Befehl ausgeführt, keine Ausgabe)" : "Unbekannter Befehl.";
                    done.complete(out);
                } catch (Exception ex) {
                    done.complete("Fehler: " + ex.getMessage());
                }
            });
            report(id, done.get(10, java.util.concurrent.TimeUnit.SECONDS));
        } catch (Exception e) {
            report(id, "Konnte Befehl nicht ausführen: " + e.getMessage());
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
}
