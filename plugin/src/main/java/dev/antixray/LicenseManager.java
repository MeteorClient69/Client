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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Meldet sich regelmäßig beim Lizenz-Server (Heartbeat) und erfährt dabei,
 * ob das Plugin laufen darf. Ist keine Server-Adresse eingebaut, ist das
 * Key-System aus und das Plugin läuft immer.
 */
final class LicenseManager {

    enum State {
        DISABLED_SYSTEM("Key-System aus"),
        PENDING("wird geprüft ..."),
        VALID("gültig"),
        NO_KEY("kein Key gesetzt"),
        INVALID_KEY("Key unbekannt"),
        REVOKED("Key deaktiviert"),
        EXPIRED("Key abgelaufen"),
        BLOCKED("dieser Server ist gesperrt"),
        LIMIT("zu viele Server mit diesem Key"),
        GLOBALLY_DISABLED("vom Entwickler deaktiviert"),
        UNREACHABLE("Lizenz-Server nicht erreichbar");

        final String text;

        State(String text) {
            this.text = text;
        }

        static State fromServer(String s) {
            return switch (s) {
                case "valid" -> VALID;
                case "invalid" -> INVALID_KEY;
                case "revoked" -> REVOKED;
                case "expired" -> EXPIRED;
                case "blocked" -> BLOCKED;
                case "limit" -> LIMIT;
                case "disabled" -> GLOBALLY_DISABLED;
                default -> UNREACHABLE;
            };
        }
    }

    /** Wie lange eine gültige Lizenz bei Ausfall des Lizenz-Servers weiterläuft. */
    private static final long GRACE_MILLIS = Duration.ofHours(6).toMillis();
    private static final int DEFAULT_INTERVAL_SECONDS = 30;
    private static final Pattern STATUS = Pattern.compile("\"status\"\\s*:\\s*\"([a-z]+)\"");
    private static final Pattern INTERVAL = Pattern.compile("\"interval\"\\s*:\\s*(\\d+)");
    private static final Pattern REV = Pattern.compile("\"rev\"\\s*:\\s*(-?\\d+)");
    private static final Pattern BYPASS = Pattern.compile("\"bypass\"\\s*:\\s*\\[([^\\]]*)\\]");
    private static final Pattern NAME = Pattern.compile("\"([^\"]*)\"");

    private final AntiXrayPlugin plugin;
    private final String baseUrl;
    private final HttpClient http;
    private final String serverId;
    private volatile State state;
    private BukkitTask task;
    private boolean checking;
    private long lastValidAt;
    private int intervalSeconds = DEFAULT_INTERVAL_SECONDS;
    private int secondsSinceCheck;
    /** Während einer laufenden Prüfung kam eine Änderung: danach erneut prüfen. */
    private boolean recheck;

    // Live-Verbindung (Long-Polling)
    private volatile boolean running;
    private volatile long knownRevision = -1;
    private Thread liveThread;

    LicenseManager(AntiXrayPlugin plugin) {
        this.plugin = plugin;
        String url = readBuiltInUrl();
        this.baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.serverId = loadServerId();
        this.state = baseUrl.isEmpty() ? State.DISABLED_SYSTEM : State.PENDING;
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

    /** Feste, zufällige ID dieses Minecraft-Servers, damit das Panel ihn wiedererkennt. */
    private String loadServerId() {
        Path file = plugin.getDataFolder().toPath().resolve("server-id");
        try {
            if (Files.exists(file)) {
                String id = Files.readString(file).trim();
                if (!id.isEmpty()) return id;
            }
            Files.createDirectories(file.getParent());
            String id = UUID.randomUUID().toString();
            Files.writeString(file, id);
            return id;
        } catch (IOException e) {
            return UUID.randomUUID().toString();
        }
    }

    String baseUrl() {
        return baseUrl;
    }

    String serverId() {
        return serverId;
    }

    HttpClient http() {
        return http;
    }

    State state() {
        return state;
    }

    boolean allowsRunning() {
        return state == State.DISABLED_SYSTEM || state == State.VALID;
    }

    void start() {
        if (baseUrl.isEmpty()) return;
        checkNow();
        // Jede Sekunde zählen, prüfen sobald das vom Server vorgegebene Intervall erreicht ist.
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (++secondsSinceCheck >= intervalSeconds) checkNow();
        }, 20L, 20L);

        running = true;
        liveThread = new Thread(this::liveLoop, "AntiXray-Live");
        liveThread.setDaemon(true);
        liveThread.start();

        startTelemetry();
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        if (telemetryTask != null) telemetryTask.cancel();
        telemetryTask = null;
        running = false;
        if (liveThread != null) liveThread.interrupt();
        liveThread = null;
    }

    // ================================================================== Live-Karte
    private BukkitTask telemetryTask;

    /** Schickt regelmäßig die Spielerpositionen ans Panel (nur wenn Admin-Panel + Live-Karte an). */
    private void startTelemetry() {
        if (telemetryTask != null) telemetryTask.cancel();
        telemetryTask = null;
        if (baseUrl.isEmpty()) return;
        if (!plugin.getConfig().getBoolean("admin-panel.enabled", true)) return;
        boolean map = plugin.getConfig().getBoolean("live-map.enabled", true);
        boolean monitor = plugin.getConfig().getBoolean("live-monitor.enabled", true);
        if (!map && !monitor) return;
        int sec = (int) Math.max(1, Math.min(30, plugin.getConfig().getInt("live-map.interval-seconds", 3)));
        long ticks = sec * 20L;
        telemetryTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            String key = plugin.getConfig().getString("license-key", "").trim();
            if (key.isEmpty()) return;
            String body = telemetryJson(key); // auf dem Haupt-Thread (liest Bukkit-Daten)
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> sendTelemetry(body));
        }, ticks, ticks);
    }

    /** Erneut nach Config-Änderung (reload). */
    void refreshTelemetry() {
        if (running) startTelemetry();
    }

    private String telemetryJson(String key) {
        StringBuilder b = new StringBuilder("{\"key\":").append(q(key))
                .append(",\"serverId\":").append(q(serverId))
                .append(",\"players\":[");
        boolean first = true;
        int n = 0;
        for (var p : Bukkit.getOnlinePlayers()) {
            if (n++ >= 200) break;
            var loc = p.getLocation();
            String world = switch (p.getWorld().getEnvironment()) {
                case NETHER -> "NETHER";
                case THE_END -> "THE_END";
                default -> "NORMAL";
            };
            double max = 20;
            try {
                var a = p.getAttribute(org.bukkit.attribute.Attribute.valueOf("GENERIC_MAX_HEALTH"));
                if (a != null) max = a.getValue();
            } catch (Throwable t1) {
                try {
                    var a = p.getAttribute(org.bukkit.attribute.Attribute.valueOf("MAX_HEALTH"));
                    if (a != null) max = a.getValue();
                } catch (Throwable ignored) {}
            }
            int ping = 0;
            try { ping = p.getPing(); } catch (Throwable ignored) {}
            if (!first) b.append(',');
            first = false;
            b.append("{\"name\":").append(q(p.getName()))
                    .append(",\"world\":").append(q(world))
                    .append(",\"x\":").append(loc.getBlockX())
                    .append(",\"y\":").append(loc.getBlockY())
                    .append(",\"z\":").append(loc.getBlockZ())
                    .append(",\"health\":").append((int) Math.round(p.getHealth()))
                    .append(",\"maxHealth\":").append((int) Math.round(max))
                    .append(",\"ping\":").append(ping)
                    .append(",\"gm\":").append(q(p.getGameMode().name()))
                    .append(",\"op\":").append(p.isOp())
                    .append('}');
        }
        b.append("],\"events\":").append(plugin.drainMonitorEvents(80));
        return b.append("}").toString();
    }

    private void sendTelemetry(String body) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/telemetry"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AntiXray")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());
        } catch (IOException | RuntimeException e) {
            // Live-Karte ist unkritisch: Fehler still ignorieren
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Hält eine Anfrage beim Lizenz-Server offen. Sobald dort etwas geändert wird
     * (Key gesperrt, Server gesperrt, global aus ...), antwortet er sofort, und das
     * Plugin prüft seine Lizenz direkt neu. So wirken Sperren in etwa einer Sekunde.
     */
    private void liveLoop() {
        long backoff = 5_000;
        while (running) {
            try {
                String body = "{\"serverId\":" + q(serverId) + ",\"rev\":" + knownRevision + "}";
                HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/wait"))
                        .timeout(Duration.ofSeconds(45))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "AntiXray")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                Matcher m = REV.matcher(res.body());
                if (res.statusCode() == 200 && m.find()) {
                    long rev = Long.parseLong(m.group(1));
                    if (rev != knownRevision) {
                        boolean first = knownRevision == -1;
                        knownRevision = rev;
                        if (!first) runOnMain(this::checkNow);
                    }
                    backoff = 5_000;
                    continue;
                }
                // z.B. älterer Lizenz-Server ohne /api/wait: selten erneut versuchen
                backoff = res.statusCode() == 404 ? 300_000 : backoff;
            } catch (InterruptedException e) {
                return;
            } catch (IOException | RuntimeException e) {
                // Verbindung weg: unten warten und neu verbinden
            }
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                return;
            }
            backoff = Math.min(backoff * 2, 60_000);
        }
    }

    private void runOnMain(Runnable r) {
        if (!running || !plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTask(plugin, r);
        } catch (RuntimeException ignored) {
            // Plugin wird gerade deaktiviert
        }
    }

    void checkNow() {
        if (baseUrl.isEmpty()) return;
        if (checking) {
            recheck = true;
            return;
        }
        checking = true;
        secondsSinceCheck = 0;
        String key = plugin.getConfig().getString("license-key", "").trim();
        String body = heartbeatJson(key);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Result r = key.isEmpty() ? new Result(State.NO_KEY, DEFAULT_INTERVAL_SECONDS, null) : send(body);
            Bukkit.getScheduler().runTask(plugin, () -> apply(r));
        });
    }

    private record Result(State state, int interval, Set<String> bypass) {}

    private void apply(Result r) {
        checking = false;
        try {
            applyResult(r);
        } finally {
            if (recheck) {
                recheck = false;
                checkNow();
            }
        }
    }

    private void applyResult(Result r) {
        intervalSeconds = Math.max(5, Math.min(600, r.interval));
        if (r.bypass != null) plugin.setBypassPlayers(r.bypass);
        State next = r.state;
        if (next == State.VALID) {
            lastValidAt = System.currentTimeMillis();
        } else if (next == State.UNREACHABLE && state == State.VALID) {
            if (System.currentTimeMillis() - lastValidAt < GRACE_MILLIS) {
                return; // kurzer Ausfall des Lizenz-Servers: weiterlaufen
            }
        }
        State old = state;
        state = next;
        if (old != next) {
            plugin.getLogger().info("Lizenz: " + next.text);
            plugin.updateActive();
        }
    }

    /** Wird auf dem Haupt-Thread gebaut, weil es Bukkit-Daten liest. */
    private String heartbeatJson(String key) {
        return "{"
                + "\"key\":" + q(key)
                + ",\"serverId\":" + q(serverId)
                + ",\"port\":" + Bukkit.getPort()
                + ",\"motd\":" + q(Bukkit.getMotd())
                + ",\"version\":" + q(Bukkit.getBukkitVersion())
                + ",\"software\":" + q(Bukkit.getName())
                + ",\"players\":" + Bukkit.getOnlinePlayers().size()
                + ",\"maxPlayers\":" + Bukkit.getMaxPlayers()
                + ",\"pluginVersion\":" + q(plugin.getDescription().getVersion())
                + ",\"antixrayActive\":" + plugin.isActive()
                + ",\"adminPanel\":" + plugin.getConfig().getBoolean("admin-panel.enabled", true)
                + ",\"playerNames\":" + playerNamesJson()
                + "}";
    }

    private String playerNamesJson() {
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        int n = 0;
        for (var p : Bukkit.getOnlinePlayers()) {
            if (n++ >= 200) break;
            if (!first) b.append(',');
            first = false;
            b.append(q(p.getName()));
        }
        return b.append(']').toString();
    }

    private Result send(String body) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/check"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AntiXray")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) return new Result(State.UNREACHABLE, DEFAULT_INTERVAL_SECONDS, null);
            Matcher s = STATUS.matcher(res.body());
            if (!s.find()) return new Result(State.UNREACHABLE, DEFAULT_INTERVAL_SECONDS, null);
            Matcher i = INTERVAL.matcher(res.body());
            int interval = i.find() ? Integer.parseInt(i.group(1)) : DEFAULT_INTERVAL_SECONDS;
            return new Result(State.fromServer(s.group(1)), interval, parseBypass(res.body()));
        } catch (IOException | IllegalArgumentException e) {
            return new Result(State.UNREACHABLE, DEFAULT_INTERVAL_SECONDS, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(State.UNREACHABLE, DEFAULT_INTERVAL_SECONDS, null);
        }
    }

    /** Liest die Spielernamen aus "bypass":["a","b"] der Antwort. */
    private static Set<String> parseBypass(String body) {
        Set<String> out = new HashSet<>();
        Matcher m = BYPASS.matcher(body);
        if (!m.find()) return out;
        Matcher n = NAME.matcher(m.group(1));
        while (n.find()) out.add(n.group(1).toLowerCase(Locale.ROOT));
        return out;
    }

    private static String q(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }
}
