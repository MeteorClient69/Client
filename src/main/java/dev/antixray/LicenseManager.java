package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Properties;

/**
 * Prüft den Lizenz-Key gegen eine online abgelegte Key-Liste.
 *
 * <p>Format der Liste (Textdatei):
 * <pre>
 * enabled=true                  # Hauptschalter für alle Server
 * &lt;sha256-hash&gt; [name]          # ein gültiger Key pro Zeile
 * </pre>
 *
 * Ist beim Bauen keine URL hinterlegt, ist das Key-System aus und das Plugin läuft immer.
 */
final class LicenseManager {

    /** Zustand der Lizenz. */
    enum State {
        /** Key-System aus (keine URL eingebaut). */
        DISABLED_SYSTEM("Key-System aus"),
        /** Noch nicht geprüft. */
        PENDING("wird geprüft ..."),
        VALID("gültig"),
        NO_KEY("kein Key gesetzt"),
        INVALID_KEY("Key ungültig oder gesperrt"),
        GLOBALLY_DISABLED("vom Entwickler deaktiviert"),
        UNREACHABLE("Key-Server nicht erreichbar");

        final String text;

        State(String text) {
            this.text = text;
        }
    }

    /** Wie oft im Normalbetrieb geprüft wird. */
    private static final long CHECK_INTERVAL_TICKS = 20L * 60 * 10; // 10 Minuten
    /** Wie oft erneut versucht wird, solange nicht gültig. */
    private static final long RETRY_INTERVAL_TICKS = 20L * 60;     // 1 Minute

    private final AntiXrayPlugin plugin;
    private final String url;
    private final HttpClient http;
    private volatile State state;
    private BukkitTask task;
    private boolean checking;
    private long minutes;

    LicenseManager(AntiXrayPlugin plugin) {
        this.plugin = plugin;
        this.url = readBuiltInUrl();
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.state = url.isEmpty() ? State.DISABLED_SYSTEM : State.PENDING;
    }

    private String readBuiltInUrl() {
        try (InputStream in = plugin.getResource("license.properties")) {
            if (in == null) return "";
            Properties p = new Properties();
            p.load(in);
            String u = p.getProperty("url", "").trim();
            return u.startsWith("${") ? "" : u;
        } catch (IOException e) {
            return "";
        }
    }

    State state() {
        return state;
    }

    boolean allowsRunning() {
        return state == State.DISABLED_SYSTEM || state == State.VALID;
    }

    /** Startet die regelmäßige Prüfung (sofort eine erste). */
    void start() {
        if (url.isEmpty()) return;
        checkNow();
        long every = CHECK_INTERVAL_TICKS / RETRY_INTERVAL_TICKS;
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            // Im Fehlerfall jede Minute, sonst alle 10 Minuten prüfen.
            minutes++;
            if (state != State.VALID || minutes % every == 0) checkNow();
        }, RETRY_INTERVAL_TICKS, RETRY_INTERVAL_TICKS);
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    /** Prüft asynchron und meldet das Ergebnis auf dem Haupt-Thread an das Plugin. */
    void checkNow() {
        if (url.isEmpty() || checking) return;
        checking = true;
        String key = plugin.getConfig().getString("license-key", "").trim();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            State result = check(key);
            Bukkit.getScheduler().runTask(plugin, () -> {
                checking = false;
                if (result == State.UNREACHABLE && state == State.VALID) {
                    // Kurzer Ausfall des Key-Servers: gültige Lizenz behalten.
                    plugin.getLogger().warning("Key-Server nicht erreichbar, Lizenz bleibt vorerst gültig.");
                    return;
                }
                State old = state;
                state = result;
                if (old != result) {
                    plugin.getLogger().info("Lizenz: " + result.text);
                    plugin.updateActive();
                }
            });
        });
    }

    private State check(String key) {
        if (key.isEmpty()) return State.NO_KEY;
        String list;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", "AntiXray")
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) return State.UNREACHABLE;
            list = res.body();
        } catch (IOException | IllegalArgumentException e) {
            return State.UNREACHABLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return State.UNREACHABLE;
        }
        return evaluate(list, key);
    }

    /** Wertet den Inhalt der Key-Liste aus. Paket-sichtbar für Tests. */
    static State evaluate(String list, String key) {
        if (key == null || key.isBlank()) return State.NO_KEY;
        String hash = sha256(key.trim());
        boolean found = false;
        for (String raw : list.split("\\R")) {
            String line = raw.strip();
            int comment = line.indexOf('#');
            if (comment >= 0) line = line.substring(0, comment).strip();
            if (line.isEmpty()) continue;

            String lower = line.toLowerCase(Locale.ROOT).replace(" ", "");
            if (lower.startsWith("enabled=") || lower.startsWith("enabled:")) {
                if (lower.substring(8).equals("false")) return State.GLOBALLY_DISABLED;
                continue;
            }
            String first = line.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
            if (first.equals(hash)) found = true;
        }
        return found ? State.VALID : State.INVALID_KEY;
    }

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
