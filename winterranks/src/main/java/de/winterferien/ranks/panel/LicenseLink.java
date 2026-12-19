package de.winterferien.ranks.panel;

import de.winterferien.ranks.WinterRanks;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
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
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Verbindung zum Niko-Panel: Lizenz prüfen (Heartbeat + Live-Verbindung) und
 * Befehle aus dem Panel abholen. Ist keine Panel-Adresse eingebaut, ist das
 * Key-System aus und das Plugin läuft immer.
 */
public final class LicenseLink {

    public enum State {
        OFF("Key-System aus"),
        PENDING("wird geprüft ..."),
        VALID("gültig"),
        NO_KEY("kein Key gesetzt"),
        INVALID("Key unbekannt"),
        REVOKED("Key deaktiviert"),
        EXPIRED("Key abgelaufen"),
        BLOCKED("dieser Server ist gesperrt"),
        LIMIT("zu viele Server mit diesem Key"),
        DISABLED("vom Entwickler deaktiviert"),
        UNREACHABLE("Panel nicht erreichbar");

        public final String text;

        State(String text) {
            this.text = text;
        }

        static State fromServer(String s) {
            return switch (s) {
                case "valid" -> VALID;
                case "invalid" -> INVALID;
                case "revoked" -> REVOKED;
                case "expired" -> EXPIRED;
                case "blocked" -> BLOCKED;
                case "limit" -> LIMIT;
                case "disabled" -> DISABLED;
                default -> UNREACHABLE;
            };
        }
    }

    private static final long GRACE_MILLIS = Duration.ofHours(6).toMillis();
    private static final int DEFAULT_INTERVAL = 30;
    private static final Pattern REV = Pattern.compile("\"rev\"\\s*:\\s*(-?\\d+)");
    private static final Pattern CMD = Pattern.compile(
            "\\{\\s*\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"cmd\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\}");

    private final WinterRanks plugin;
    private final String baseUrl;
    private final String serverId;
    private final HttpClient http;
    private volatile State state;
    private volatile Set<String> rankAdmins = Set.of();
    private volatile boolean opsAllowed = true;
    private long lastValidAt;
    private int interval = DEFAULT_INTERVAL;
    private int secondsSince;
    private boolean checking;
    private boolean recheck;
    private BukkitTask task;
    private volatile boolean running;
    private volatile long knownRev = -1;
    private Thread liveThread;
    private Thread pullThread;

    public LicenseLink(WinterRanks plugin) {
        this.plugin = plugin;
        String url = readBuiltInUrl();
        this.baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.serverId = loadServerId();
        this.state = baseUrl.isEmpty() ? State.OFF : State.PENDING;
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

    public State state() {
        return state;
    }

    public boolean systemOn() {
        return !baseUrl.isEmpty();
    }

    /** Darf das Plugin gerade arbeiten? */
    public boolean allowsRunning() {
        return state == State.OFF || state == State.VALID;
    }

    /** Darf dieser Absender /rang benutzen? Im Panel festgelegt. */
    public boolean mayManage(CommandSender s) {
        if (!(s instanceof Player p)) return true;
        if (state == State.OFF) return p.isOp() || p.hasPermission("winterranks.admin");
        if (rankAdmins.contains(p.getName().toLowerCase(Locale.ROOT))) return true;
        if (opsAllowed && p.isOp()) return true;
        return p.hasPermission("winterranks.admin");
    }

    public Set<String> rankAdmins() {
        return rankAdmins;
    }

    public boolean opsAllowed() {
        return opsAllowed;
    }

    // ------------------------------------------------------------------ Start / Stopp

    public void start() {
        if (baseUrl.isEmpty()) return;
        running = true;
        checkNow();
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (++secondsSince >= interval) checkNow();
        }, 20L, 20L);
        liveThread = new Thread(this::liveLoop, "WinterRanks-Live");
        liveThread.setDaemon(true);
        liveThread.start();
        if (plugin.getConfig().getBoolean("admin-panel.enabled", true)) {
            pullThread = new Thread(this::pullLoop, "WinterRanks-Panel");
            pullThread.setDaemon(true);
            pullThread.start();
        }
    }

    public void stop() {
        running = false;
        if (task != null) task.cancel();
        task = null;
        if (liveThread != null) liveThread.interrupt();
        if (pullThread != null) pullThread.interrupt();
        liveThread = null;
        pullThread = null;
    }

    // ------------------------------------------------------------------ Lizenz

    private record Result(State state, int interval, Set<String> admins, Boolean opsAllowed) {
    }

    public void checkNow() {
        if (baseUrl.isEmpty()) return;
        if (checking) {
            recheck = true;
            return;
        }
        checking = true;
        secondsSince = 0;
        String key = plugin.getConfig().getString("license-key", "").trim();
        String body = heartbeatJson(key);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Result r = key.isEmpty() ? new Result(State.NO_KEY, DEFAULT_INTERVAL, null, null) : send(body);
            runOnMain(() -> apply(r));
        });
    }

    private void apply(Result r) {
        checking = false;
        try {
            interval = Math.max(5, Math.min(600, r.interval));
            if (r.admins != null) rankAdmins = Set.copyOf(r.admins);
            if (r.opsAllowed != null) opsAllowed = r.opsAllowed;
            State next = r.state;
            if (next == State.VALID) {
                lastValidAt = System.currentTimeMillis();
            } else if (next == State.UNREACHABLE && state == State.VALID
                    && System.currentTimeMillis() - lastValidAt < GRACE_MILLIS) {
                return; // kurzer Ausfall: weiterlaufen
            }
            State old = state;
            state = next;
            if (old != next) {
                plugin.getLogger().info("Lizenz: " + next.text);
                plugin.onLicenseChange();
            }
        } finally {
            if (recheck) {
                recheck = false;
                checkNow();
            }
        }
    }

    private String heartbeatJson(String key) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("product", "winterranks");
        m.put("key", key);
        m.put("serverId", serverId);
        m.put("port", Bukkit.getPort());
        m.put("motd", Bukkit.getMotd());
        m.put("version", Bukkit.getBukkitVersion());
        m.put("software", Bukkit.getName());
        m.put("players", Bukkit.getOnlinePlayers().size());
        m.put("maxPlayers", Bukkit.getMaxPlayers());
        m.put("pluginVersion", plugin.getDescription().getVersion());
        m.put("antixrayActive", allowsRunning());
        m.put("adminPanel", plugin.getConfig().getBoolean("admin-panel.enabled", true));
        List<Object> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (names.size() >= 200) break;
            names.add(p.getName());
        }
        m.put("playerNames", names);
        return Json.write(m);
    }

    private Result send(String body) {
        try {
            HttpResponse<String> res = http.send(post("/api/check", body, 15), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) return new Result(State.UNREACHABLE, DEFAULT_INTERVAL, null, null);
            Map<String, Object> r = Json.parseObject(res.body());
            String status = Json.str(r, "status", "");
            if (status.isEmpty()) return new Result(State.UNREACHABLE, DEFAULT_INTERVAL, null, null);
            Set<String> admins = new HashSet<>();
            if (r.get("rankAdmins") instanceof List<?> l) {
                for (Object o : l) if (o instanceof String s) admins.add(s.toLowerCase(Locale.ROOT));
            }
            Boolean ops = r.containsKey("opsAllowed") ? Json.bool(r, "opsAllowed", true) : null;
            return new Result(State.fromServer(status), (int) Json.num(r, "interval", DEFAULT_INTERVAL), admins, ops);
        } catch (IOException | RuntimeException e) {
            return new Result(State.UNREACHABLE, DEFAULT_INTERVAL, null, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(State.UNREACHABLE, DEFAULT_INTERVAL, null, null);
        }
    }

    /** Wartet beim Panel auf Änderungen (Key gesperrt, Rang-Admins geändert ...). */
    private void liveLoop() {
        long backoff = 5_000;
        while (running) {
            try {
                String body = "{\"serverId\":" + Json.write(serverId) + ",\"rev\":" + knownRev + "}";
                HttpResponse<String> res = http.send(post("/api/wait", body, 45), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                Matcher m = REV.matcher(res.body());
                if (res.statusCode() == 200 && m.find()) {
                    long rev = Long.parseLong(m.group(1));
                    if (rev != knownRev) {
                        boolean first = knownRev == -1;
                        knownRev = rev;
                        if (!first) runOnMain(this::checkNow);
                    }
                    backoff = 5_000;
                    continue;
                }
            } catch (InterruptedException e) {
                return;
            } catch (IOException | RuntimeException ignored) {
            }
            if (!sleep(backoff)) return;
            backoff = Math.min(backoff * 2, 60_000);
        }
    }

    // ------------------------------------------------------------------ Panel-Befehle

    private void pullLoop() {
        long backoff = 5_000;
        while (running) {
            try {
                String body = "{\"serverId\":" + Json.write(serverId) + "}";
                HttpResponse<String> res = http.send(post("/api/admin-pull", body, 45), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (res.statusCode() == 200) {
                    Matcher m = CMD.matcher(res.body());
                    while (m.find()) handle(m.group(1), unescape(m.group(2)));
                    backoff = 5_000;
                    continue;
                }
                if (res.statusCode() == 404) backoff = 300_000;
            } catch (InterruptedException e) {
                return;
            } catch (IOException | RuntimeException ignored) {
            }
            if (!sleep(backoff)) return;
            backoff = Math.min(backoff * 2, 60_000);
        }
    }

    private void handle(String id, String cmd) {
        String out;
        if (!cmd.startsWith("wrpanel ")) {
            out = "{\"ok\":false,\"error\":\"Nur WinterRanks-Befehle erlaubt\"}";
        } else if (!allowsRunning()) {
            out = "{\"ok\":false,\"error\":\"Lizenz: " + state.text + "\"}";
        } else {
            CompletableFuture<String> done = new CompletableFuture<>();
            runOnMain(() -> {
                try {
                    done.complete(PanelCommands.handle(plugin, cmd.substring(8).trim()));
                } catch (Throwable t) {
                    done.complete("{\"ok\":false,\"error\":" + Json.write(String.valueOf(t.getMessage())) + "}");
                }
            });
            try {
                out = done.get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                out = "{\"ok\":false,\"error\":\"Zeitüberschreitung\"}";
            }
        }
        String body = "{\"serverId\":" + Json.write(serverId) + ",\"id\":" + Json.write(id) + ",\"output\":" + Json.write(out) + "}";
        try {
            http.send(post("/api/admin-result", body, 15), HttpResponse.BodyHandlers.discarding());
        } catch (IOException ignored) {
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ Hilfen

    private HttpRequest post(String path, String body, int timeoutSec) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(timeoutSec))
                .header("Content-Type", "application/json")
                .header("User-Agent", "WinterRanks")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }

    private void runOnMain(Runnable r) {
        if (!plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTask(plugin, r);
        } catch (RuntimeException ignored) {
        }
    }

    private static boolean sleep(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            return false;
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
                    case 'u' -> {
                        if (i + 4 < s.length()) {
                            b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> b.append(n);
                }
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
