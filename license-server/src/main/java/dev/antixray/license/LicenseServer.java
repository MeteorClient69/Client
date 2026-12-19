package dev.antixray.license;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Lizenz-Server für AntiXray mit Web-Panel.
 *
 * <p>Umgebungsvariablen:
 * <ul>
 *   <li>PORT – Port (Standard 8080, Render setzt ihn selbst)</li>
 *   <li>ADMIN_PASSWORD – Passwort für das Panel (sonst wird eins erzeugt und geloggt)</li>
 *   <li>DATA_DIR – Ordner für data.json (Standard ./data)</li>
 *   <li>GIST_ID, GITHUB_TOKEN – optional: Daten zusätzlich in einem GitHub Gist sichern</li>
 *   <li>TRUST_PROXY – true, wenn hinter einem Reverse-Proxy (auf Render automatisch)</li>
 * </ul>
 */
public final class LicenseServer {

    private static final Logger LOG = Logger.getLogger("LicenseServer");
    private static final long SESSION_MILLIS = 12L * 60 * 60 * 1000;

    private final Store store;
    private final String adminPassword;
    private final boolean trustProxy;
    private final byte[] pluginJar;
    private final byte[] winterRanksJar;
    private final byte[] panelHtml;
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    private final Map<String, int[]> loginFails = new ConcurrentHashMap<>();
    private final Map<String, Long> loginLockedUntil = new ConcurrentHashMap<>();
    private final AdminBridge admin = new AdminBridge();
    private final ChessService chess = new ChessService();
    private final ScheduledExecutorService monitorExec = Executors.newSingleThreadScheduledExecutor();
    private final HttpClient monitorHttp = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.logging.SimpleFormatter.format", "[%1$tT] %4$s: %5$s%6$s%n");
        int port = Integer.parseInt(envOr("PORT", "8080"));
        Path dataDir = Path.of(envOr("DATA_DIR", "data"));
        Files.createDirectories(dataDir);

        Store store = new Store(dataDir, LOG);
        store.load();
        if (store.gistEnabled()) LOG.info("GitHub-Gist-Sicherung ist eingerichtet.");
        else LOG.info("Keine Gist-Sicherung, Daten liegen in " + dataDir.toAbsolutePath()
                + " (auf Render nur mit Persistent Disk dauerhaft).");

        String password = envOr("ADMIN_PASSWORD", "");
        if (password.isEmpty()) {
            Path pwFile = dataDir.resolve("admin-password.txt");
            if (Files.exists(pwFile)) {
                password = Files.readString(pwFile).trim();
            } else {
                password = Store.randomToken(9);
                Files.writeString(pwFile, password);
            }
            LOG.warning("ADMIN_PASSWORD nicht gesetzt. Panel-Passwort: " + password);
        }
        boolean trustProxy = Boolean.parseBoolean(envOr("TRUST_PROXY", "false")) || System.getenv("RENDER") != null;

        new LicenseServer(store, password, trustProxy).start(port);
    }

    private static String envOr(String k, String def) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? def : v.trim();
    }

    LicenseServer(Store store, String adminPassword, boolean trustProxy) throws IOException {
        this.store = store;
        this.adminPassword = adminPassword;
        this.trustProxy = trustProxy;
        this.pluginJar = resource("/antixray-plugin.jar");
        this.winterRanksJar = resource("/winterranks-plugin.jar");
        this.panelHtml = resource("/web/index.html");
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = LicenseServer.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("Ressource fehlt: " + name);
            return in.readAllBytes();
        }
    }

    // Item-Icons (Minecraft-Texturen) als statische Dateien, nach Bedarf geladen und zwischengespeichert.
    private final java.util.Map<String, byte[]> iconCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final byte[] NO_ICON = new byte[0];

    private void serveItem(HttpExchange ex, String name) throws IOException {
        if (!name.matches("[a-z0-9_]{1,64}\\.png")) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        byte[] data = iconCache.computeIfAbsent(name, n -> {
            try { return resource("/web/items/" + n); } catch (IOException e) { return NO_ICON; }
        });
        if (data == NO_ICON) {
            ex.getResponseHeaders().set("Content-Type", "image/png");
            ex.sendResponseHeaders(404, -1);
            return;
        }
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=604800, immutable");
        send(ex, 200, "image/png", data);
    }

    // Stockfish als WebAssembly: rechnet direkt im Browser auf dem eigenen PC/Handy statt auf dem Server.
    private final java.util.Map<String, byte[]> engineCache = new java.util.concurrent.ConcurrentHashMap<>();

    private void serveEngine(HttpExchange ex, String name) throws IOException {
        String type = switch (name) {
            case "stockfish.js" -> "text/javascript; charset=utf-8";
            case "stockfish.wasm" -> "application/wasm";
            case "COPYING.txt", "README.txt" -> "text/plain; charset=utf-8";
            default -> null;
        };
        if (type == null) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        byte[] data = engineCache.computeIfAbsent(name, n -> {
            try { return resource("/web/engine/" + n); } catch (IOException e) { return NO_ICON; }
        });
        if (data == NO_ICON) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
        send(ex, 200, type, data);
    }

    void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 64);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();

        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        timer.scheduleWithFixedDelay(() -> {
            try {
                store.flush(false);
            } catch (RuntimeException e) {
                LOG.warning("Speichern fehlgeschlagen: " + e);
            }
            long now = System.currentTimeMillis();
            sessions.values().removeIf(exp -> exp < now);
            loginLockedUntil.values().removeIf(t -> t < now);
        }, 5, 5, TimeUnit.SECONDS);
        monitorExec.scheduleWithFixedDelay(() -> {
            try { checkMonitors(); } catch (RuntimeException e) { LOG.warning("Monitor-Check fehlgeschlagen: " + e); }
        }, 8, 60, TimeUnit.SECONDS);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> store.flush(true)));

        LOG.info("Lizenz-Server läuft auf Port " + port + ". Panel: http://localhost:" + port + "/");
    }

    // ================================================================== Routing

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");

            if (path.equals("/") || path.equals("/index.html")) {
                ex.getResponseHeaders().set("X-Frame-Options", "DENY");
                send(ex, 200, "text/html; charset=utf-8", panelHtml);
            } else if (path.equals("/health") || path.equals("/healthz")) {
                send(ex, 200, "text/plain", "ok".getBytes(StandardCharsets.UTF_8));
            } else if (path.startsWith("/engine/") && (method.equals("GET") || method.equals("HEAD"))) {
                serveEngine(ex, path.substring("/engine/".length()));
            } else if (path.startsWith("/items/") && (method.equals("GET") || method.equals("HEAD"))) {
                serveItem(ex, path.substring("/items/".length()));
            } else if (path.equals("/api/check") && method.equals("POST")) {
                handleCheck(ex);
            } else if (path.equals("/api/wait") && method.equals("POST")) {
                handleWait(ex);
            } else if (path.equals("/api/telemetry") && method.equals("POST")) {
                handleTelemetry(ex);
            } else if (path.equals("/api/admin-pull") && method.equals("POST")) {
                admin.handlePull(ex);
            } else if (path.equals("/api/admin-result") && method.equals("POST")) {
                admin.handleResult(ex);
            } else if (path.equals("/api/login") && method.equals("POST")) {
                handleLogin(ex);
            } else if (path.equals("/api/login-info") && method.equals("GET")) {
                boolean tf; synchronized (store) { tf = store.totpEnabled; }
                json(ex, 200, Map.of("twoFactor", tf));
            } else if (path.startsWith("/api/admin/")) {
                if (!authorized(ex)) {
                    json(ex, 401, Map.of("error", "Nicht angemeldet"));
                    return;
                }
                handleAdmin(ex, path.substring("/api/admin/".length()), method);
            } else {
                json(ex, 404, Map.of("error", "Nicht gefunden"));
            }
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", e.getMessage() == null ? "Ungültige Anfrage" : e.getMessage()));
        } catch (Exception e) {
            LOG.warning("Fehler bei " + ex.getRequestURI() + ": " + e);
            json(ex, 500, Map.of("error", "Interner Fehler"));
        } finally {
            BODY.remove();
            ex.close();
        }
    }

    // ================================================================== Plugin-Schnittstelle

    private void handleCheck(HttpExchange ex) throws IOException {
        Map<String, Object> req = Json.parseObject(body(ex, 16 * 1024));
        String key = Json.str(req, "key", "").trim();
        String serverId = Json.str(req, "serverId", "").trim();
        if (serverId.isEmpty() || serverId.length() > 64) throw new IllegalArgumentException("serverId fehlt");
        String product = Store.productOf(Json.str(req, "product", "antixray"));
        long now = System.currentTimeMillis();
        String ip = clientIp(ex);
        List<String> rankAdmins = new ArrayList<>();
        boolean opsAllowed = true;

        String status;
        int interval;
        List<String> bypass = new ArrayList<>();
        synchronized (store) {
            interval = store.heartbeatSeconds;
            Store.ServerInfo s = store.servers.get(serverId);
            boolean isNew = s == null;
            boolean wasOnline = s != null && s.online(now);
            if (s == null) {
                s = new Store.ServerInfo();
                s.serverId = serverId;
                s.firstSeen = now;
                store.servers.put(serverId, s);
            }
            String oldStatus = s.lastStatus;
            s.key = cut(key, 64);
            s.ip = ip;
            s.port = (int) Json.num(req, "port", 0);
            s.motd = cut(Json.str(req, "motd", ""), 120);
            s.version = cut(Json.str(req, "version", ""), 60);
            s.software = cut(Json.str(req, "software", ""), 40);
            s.players = (int) Json.num(req, "players", 0);
            s.maxPlayers = (int) Json.num(req, "maxPlayers", 0);
            s.pluginVersion = cut(Json.str(req, "pluginVersion", ""), 20);
            s.antixrayActive = Json.bool(req, "antixrayActive", false);
            s.adminPanel = Json.bool(req, "adminPanel", false);
            s.product = product;
            s.playerNames.clear();
            if (req.get("playerNames") instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof String pn && !pn.isBlank() && s.playerNames.size() < 200) s.playerNames.add(cut(pn, 16));
                }
            }
            s.lastSeen = now;

            status = decide(key, s, now);
            s.lastStatus = status;
            Store.LicenseKey lk = store.keys.get(key);
            if (lk != null) {
                bypass.addAll(lk.bypass);
                rankAdmins.addAll(lk.rankAdmins);
                opsAllowed = lk.opsAllowed;
            }

            String label = ip + (s.port > 0 ? ":" + s.port : "");
            if (isNew) store.event("server", "Neuer Server " + label + " (" + keyLabel(key) + "): " + status);
            else if (!wasOnline) store.event("server", "Server " + label + " wieder online: " + status);
            else if (!status.equals(oldStatus)) store.event("status", "Server " + label + ": " + oldStatus + " → " + status);
            store.markDirty(false);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("status", status);
        res.put("interval", interval);
        res.put("bypass", bypass);
        if (product.equals("winterranks")) {
            res.put("rankAdmins", rankAdmins);
            res.put("opsAllowed", opsAllowed);
        }
        json(ex, 200, res);
    }

    /**
     * Live-Karte: das Plugin schickt häufig die Spielerpositionen. Rein ephemer, wird nicht
     * gespeichert und löst keine Revisionsänderung aus (sonst würde /api/wait ständig aufwachen).
     */
    private void handleTelemetry(HttpExchange ex) throws IOException {
        Map<String, Object> req = Json.parseObject(body(ex, 64 * 1024));
        String key = Json.str(req, "key", "").trim();
        String serverId = Json.str(req, "serverId", "").trim();
        if (serverId.isEmpty()) { json(ex, 200, Map.of("ok", true)); return; }
        long now = System.currentTimeMillis();
        synchronized (store) {
            Store.ServerInfo s = store.servers.get(serverId);
            // Nur für bekannte Server mit passendem Key und aktivem Admin-Panel annehmen.
            if (s == null || !s.key.equals(cut(key, 64)) || !s.adminPanel) { json(ex, 200, Map.of("ok", true)); return; }
            List<Map<String, Object>> out = new ArrayList<>();
            if (req.get("players") instanceof List<?> l) {
                for (Object o : l) {
                    if (!(o instanceof Map<?, ?> pm) || out.size() >= 200) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> p = (Map<String, Object>) pm;
                    String world = Json.str(p, "world", "NORMAL");
                    if (!world.equals("NETHER") && !world.equals("THE_END")) world = "NORMAL";
                    Map<String, Object> q = new LinkedHashMap<>();
                    q.put("name", cut(Json.str(p, "name", "?"), 16));
                    q.put("world", world);
                    q.put("x", (int) Json.num(p, "x", 0));
                    q.put("y", (int) Json.num(p, "y", 0));
                    q.put("z", (int) Json.num(p, "z", 0));
                    q.put("health", (int) Json.num(p, "health", 0));
                    q.put("maxHealth", (int) Math.max(1, Json.num(p, "maxHealth", 20)));
                    q.put("ping", (int) Json.num(p, "ping", 0));
                    q.put("gm", cut(Json.str(p, "gm", ""), 12));
                    q.put("op", Json.bool(p, "op", false));
                    out.add(q);
                }
            }
            s.livePlayers = out;
            s.liveAt = now;
            if (req.get("events") instanceof List<?> evs) {
                for (Object o : evs) {
                    if (!(o instanceof Map<?, ?> em)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> e = (Map<String, Object>) em;
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("t", (long) Json.num(e, "t", now));
                    ev.put("who", cut(Json.str(e, "who", "?"), 16));
                    ev.put("kind", cut(Json.str(e, "kind", ""), 12));
                    ev.put("text", cut(Json.str(e, "text", ""), 160));
                    s.liveEvents.addLast(ev);
                    while (s.liveEvents.size() > 200) s.liveEvents.pollFirst();
                }
            }
        }
        json(ex, 200, Map.of("ok", true));
    }

    /**
     * Long-Polling: Das Plugin schickt die zuletzt bekannte Revision. Ist sie veraltet,
     * kommt die Antwort sofort, sonst erst bei der nächsten Änderung (oder nach 25 s).
     * Danach prüft das Plugin seine Lizenz sofort neu. So wirken Sperren in ~1 Sekunde.
     */
    private void handleWait(HttpExchange ex) throws IOException {
        Map<String, Object> req = Json.parseObject(body(ex, 4096));
        long known = Json.num(req, "rev", -1);
        long current = store.revision();
        CompletableFuture<Long> change = store.nextChange();
        if (known == current) {
            try {
                current = change.get(25, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                current = store.revision();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException e) {
                current = store.revision();
            }
        }
        json(ex, 200, Map.of("rev", current));
    }

    /** Entscheidet, ob ein Server laufen darf. Aufruf nur mit Lock auf store. */
    private String decide(String key, Store.ServerInfo s, long now) {
        // Der globale Schalter gilt nur für AntiXray.
        if (!store.globalEnabled && s.product.equals("antixray")) return "disabled";
        Store.LicenseKey k = store.keys.get(key);
        if (k == null) return "invalid";
        if (!k.product.equals(s.product)) return "invalid";
        if (!k.active) return "revoked";
        if (k.expiresAt > 0 && now > k.expiresAt) return "expired";
        if (s.blocked) return "blocked";
        if (k.maxServers > 0) {
            int others = 0;
            for (Store.ServerInfo o : store.servers.values()) {
                if (o != s && o.key.equals(key) && o.online(now) && "valid".equals(o.lastStatus)) others++;
            }
            if (others >= k.maxServers) return "limit";
        }
        return "valid";
    }

    private String keyLabel(String key) {
        Store.LicenseKey k = store.keys.get(key);
        if (k == null) return key.isEmpty() ? "ohne Key" : "unbekannter Key";
        return k.name.isEmpty() ? k.key : k.name;
    }

    // ================================================================== Anmeldung

    private void handleLogin(HttpExchange ex) throws IOException {
        String ip = clientIp(ex);
        long now = System.currentTimeMillis();
        Long locked = loginLockedUntil.get(ip);
        if (locked != null && locked > now) {
            json(ex, 429, Map.of("error", "Zu viele Fehlversuche. Bitte in ein paar Minuten erneut versuchen."));
            return;
        }
        Map<String, Object> req = Json.parseObject(body(ex, 4096));
        String pw = Json.str(req, "password", "");
        String code = Json.str(req, "code", "");
        boolean pwProvided = !pw.isEmpty();
        boolean ok = MessageDigest.isEqual(pw.getBytes(StandardCharsets.UTF_8), adminPassword.getBytes(StandardCharsets.UTF_8));
        boolean twoFa;
        String secret;
        synchronized (store) { twoFa = store.totpEnabled; secret = store.totpSecret; }
        boolean codeOk = twoFa && Totp.verify(secret, code);
        boolean badPw = pwProvided && !ok;
        // Erfolg: mit 2FA genügt entweder nur ein gültiger Code (Code-Login) oder
        // Passwort + Code. Ohne 2FA muss das Passwort stimmen.
        boolean success = twoFa ? (codeOk && (!pwProvided || ok)) : ok;
        if (!success) {
            boolean badCode = twoFa && !code.isBlank() && !codeOk;
            boolean penalize = badPw || badCode || (!twoFa && !ok);
            if (penalize) {
                int[] fails = loginFails.computeIfAbsent(ip, k -> new int[1]);
                if (++fails[0] >= 8) {
                    loginLockedUntil.put(ip, now + 10 * 60_000L);
                    fails[0] = 0;
                    store.event("security", "Login von " + ip + " nach 8 Fehlversuchen für 10 Minuten gesperrt");
                }
                try { Thread.sleep(600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            String err = badPw || (!twoFa && !ok) ? "Falsches Passwort"
                    : (code.isBlank() ? "2FA-Code erforderlich" : "Code ungültig oder abgelaufen");
            int httpCode = (twoFa && !badPw) ? 401 : 403;
            json(ex, httpCode, Map.of("error", err, "need2fa", twoFa));
            return;
        }
        loginFails.remove(ip);
        String token = Store.randomToken(32);
        sessions.put(token, now + SESSION_MILLIS);
        json(ex, 200, Map.of("token", token));
    }

    private boolean authorized(HttpExchange ex) {
        String token = null;
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) token = auth.substring(7).trim();
        if (token == null) token = query(ex).get("token"); // für Download-Links
        if (token == null) return false;
        Long exp = sessions.get(token);
        return exp != null && exp > System.currentTimeMillis();
    }

    // ================================================================== Admin-API

    private void handleAdmin(HttpExchange ex, String route, String method) throws IOException {
        String[] parts = route.split("/");
        switch (parts[0]) {
            case "state" -> json(ex, 200, state(ex));
            case "logout" -> {
                String auth = ex.getRequestHeaders().getFirst("Authorization");
                if (auth != null && auth.startsWith("Bearer ")) sessions.remove(auth.substring(7).trim());
                json(ex, 200, Map.of("ok", true));
            }
            case "settings" -> {
                requirePost(method);
                Map<String, Object> req = Json.parseObject(body(ex, 4096));
                synchronized (store) {
                    if (req.containsKey("globalEnabled")) {
                        boolean on = Json.bool(req, "globalEnabled", true);
                        if (on != store.globalEnabled) {
                            store.globalEnabled = on;
                            store.event("global", on ? "Plugin global EINGESCHALTET" : "Plugin global AUSGESCHALTET");
                        }
                    }
                    if (req.containsKey("publicUrl")) {
                        store.publicUrl = cleanUrl(Json.str(req, "publicUrl", ""));
                    }
                    if (req.containsKey("heartbeatSeconds")) {
                        store.heartbeatSeconds = (int) Math.max(10, Math.min(300, Json.num(req, "heartbeatSeconds", 30)));
                    }
                    if (req.containsKey("brandName")) {
                        store.brandName = cut(Json.str(req, "brandName", "").trim(), 40);
                    }
                    if (req.containsKey("theme")) {
                        store.theme = cut(Json.str(req, "theme", ""), 400);
                    }
                    if (req.containsKey("appData")) {
                        store.appData = cut(Json.str(req, "appData", ""), 300_000);
                    }
                    store.markDirty(true);
                }
                json(ex, 200, state(ex));
            }
            case "keys" -> handleKeys(ex, parts, method);
            case "servers" -> handleServers(ex, parts, method);
            case "categories" -> handleCategories(ex, parts, method);
            case "monitors" -> handleMonitors(ex, parts, method);
            case "2fa" -> handle2fa(ex, parts, method);
            case "download" -> handleDownload(ex);
            case "chess" -> handleChess(ex, parts, method);
            case "winterranks" -> handleWinterRanks(ex, parts, method);
            default -> json(ex, 404, Map.of("error", "Nicht gefunden"));
        }
    }

    private void handleKeys(HttpExchange ex, String[] parts, String method) throws IOException {
        requirePost(method);
        if (parts.length == 1) {
            // Neuen Key anlegen
            Map<String, Object> req = Json.parseObject(body(ex, 4096));
            Store.LicenseKey k = new Store.LicenseKey();
            k.product = Store.productOf(Json.str(req, "product", "antixray"));
            synchronized (store) {
                String prefix = k.product.equals("winterranks") ? "WR" : "AX";
                do { k.key = Store.newKeyString(prefix); } while (store.keys.containsKey(k.key));
                k.name = cut(Json.str(req, "name", "").trim(), 60);
                k.maxServers = (int) Math.max(0, Math.min(1000, Json.num(req, "maxServers", 1)));
                long days = Json.num(req, "days", 0);
                k.createdAt = System.currentTimeMillis();
                k.expiresAt = days > 0 ? k.createdAt + days * 86_400_000L : 0;
                store.keys.put(k.key, k);
                store.event("key", "Key erstellt: " + (k.name.isEmpty() ? k.key : k.name));
                store.markDirty(true);
            }
            json(ex, 200, Map.of("key", k.key));
            return;
        }
        String key = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
        String action = parts.length > 2 ? parts[2] : "";
        Map<String, Object> req = Json.parseObject(body(ex, 4096).isBlank() ? "{}" : body(ex, 0));
        synchronized (store) {
            Store.LicenseKey k = store.keys.get(key);
            if (k == null) throw new IllegalArgumentException("Key nicht gefunden");
            String label = k.name.isEmpty() ? k.key : k.name;
            switch (action) {
                case "active" -> {
                    k.active = Json.bool(req, "active", true);
                    store.event("key", "Key " + label + (k.active ? " aktiviert" : " deaktiviert"));
                }
                case "update" -> {
                    if (req.containsKey("name")) k.name = cut(Json.str(req, "name", "").trim(), 60);
                    if (req.containsKey("maxServers")) k.maxServers = (int) Math.max(0, Math.min(1000, Json.num(req, "maxServers", 0)));
                    if (req.containsKey("days")) {
                        long days = Json.num(req, "days", 0);
                        k.expiresAt = days > 0 ? System.currentTimeMillis() + days * 86_400_000L : 0;
                    }
                    store.event("key", "Key " + label + " bearbeitet");
                }
                case "delete" -> {
                    store.keys.remove(key);
                    store.event("key", "Key gelöscht: " + label);
                }
                case "bypass" -> {
                    String add = Json.str(req, "add", "").trim().toLowerCase();
                    String remove = Json.str(req, "remove", "").trim().toLowerCase();
                    if (!add.isEmpty()) {
                        if (!add.matches("[a-z0-9_.]{1,24}")) throw new IllegalArgumentException("Ungültiger Spielername");
                        if (k.bypass.add(add)) store.event("key", "AntiXray für Spieler " + add + " aus (Key " + label + ")");
                    }
                    if (!remove.isEmpty() && k.bypass.remove(remove)) {
                        store.event("key", "AntiXray für Spieler " + remove + " wieder an (Key " + label + ")");
                    }
                }
                case "rankadmins" -> {
                    String add = Json.str(req, "add", "").trim().toLowerCase();
                    String remove = Json.str(req, "remove", "").trim().toLowerCase();
                    if (!add.isEmpty()) {
                        if (!add.matches("[a-z0-9_.]{1,20}")) throw new IllegalArgumentException("Ungültiger Spielername");
                        if (k.rankAdmins.size() >= 100) throw new IllegalArgumentException("Zu viele Spieler");
                        if (k.rankAdmins.add(add)) store.event("key", add + " darf jetzt /rang benutzen (Key " + label + ")");
                    }
                    if (!remove.isEmpty() && k.rankAdmins.remove(remove)) {
                        store.event("key", remove + " darf /rang nicht mehr benutzen (Key " + label + ")");
                    }
                    if (req.containsKey("opsAllowed")) {
                        k.opsAllowed = Json.bool(req, "opsAllowed", true);
                        store.event("key", "OPs dürfen /rang " + (k.opsAllowed ? "benutzen" : "nicht mehr benutzen") + " (Key " + label + ")");
                    }
                }
                default -> throw new IllegalArgumentException("Unbekannte Aktion");
            }
            store.markDirty(true);
        }
        json(ex, 200, state(ex));
    }

    private void handle2fa(HttpExchange ex, String[] parts, String method) throws IOException {
        requirePost(method);
        String action = parts.length > 1 ? parts[1] : "";
        Map<String, Object> req = Json.parseObject(body(ex, 2048));
        String pw = Json.str(req, "password", "");
        boolean pwOk = MessageDigest.isEqual(pw.getBytes(StandardCharsets.UTF_8), adminPassword.getBytes(StandardCharsets.UTF_8));
        switch (action) {
            case "setup" -> {
                // Neues Geheimnis erzeugen (noch nicht aktiv) und zum Einrichten zurückgeben.
                if (!pwOk) throw new IllegalArgumentException("Passwort bestätigen, um 2FA einzurichten");
                String secret;
                synchronized (store) {
                    if (store.totpEnabled) throw new IllegalArgumentException("2FA ist bereits aktiv");
                    secret = Totp.newSecret();
                    store.totpSecret = secret;
                    store.markDirty(true);
                }
                json(ex, 200, Map.of("secret", secret, "otpauth", Totp.otpauthUrl(brandForOtp(), "Admin", secret)));
            }
            case "enable" -> {
                if (!pwOk) throw new IllegalArgumentException("Passwort bestätigen");
                String code = Json.str(req, "code", "");
                synchronized (store) {
                    if (store.totpSecret.isEmpty()) throw new IllegalArgumentException("Erst einrichten");
                    if (!Totp.verify(store.totpSecret, code)) throw new IllegalArgumentException("Code ungültig – bitte den aktuellen aus der App eingeben");
                    store.totpEnabled = true;
                    store.event("security", "Zwei-Faktor-Anmeldung aktiviert");
                    store.markDirty(true);
                }
                json(ex, 200, Map.of("ok", true));
            }
            case "disable" -> {
                if (!pwOk) throw new IllegalArgumentException("Passwort bestätigen");
                String code = Json.str(req, "code", "");
                synchronized (store) {
                    if (!store.totpEnabled) throw new IllegalArgumentException("2FA ist nicht aktiv");
                    if (!Totp.verify(store.totpSecret, code)) throw new IllegalArgumentException("Code ungültig");
                    store.totpEnabled = false;
                    store.totpSecret = "";
                    store.event("security", "Zwei-Faktor-Anmeldung deaktiviert");
                    store.markDirty(true);
                }
                json(ex, 200, Map.of("ok", true));
            }
            default -> throw new IllegalArgumentException("Unbekannte Aktion");
        }
    }

    private Map<String, Object> hostHealth() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        double cpu = -1, sys = -1;
        try {
            java.lang.management.OperatingSystemMXBean b = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (b instanceof com.sun.management.OperatingSystemMXBean os) { cpu = os.getProcessCpuLoad(); sys = os.getCpuLoad(); }
        } catch (Throwable ignored) {}
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("cpu", cpu); h.put("sys", sys);
        h.put("ramUsedMb", usedMb); h.put("ramMaxMb", maxMb);
        h.put("cores", rt.availableProcessors());
        return h;
    }

    private String brandForOtp() {
        String b;
        synchronized (store) { b = store.brandName; }
        b = b == null ? "" : b.replaceAll("[:?#]", " ").trim();
        return b.isEmpty() ? "Niko Web Panel" : b;
    }

    private void handleMonitors(HttpExchange ex, String[] parts, String method) throws IOException {
        requirePost(method);
        if (parts.length == 1) {
            Map<String, Object> req = Json.parseObject(body(ex, 2048));
            String name = cut(Json.str(req, "name", "").trim(), 60);
            String url = cleanCatUrl(Json.str(req, "url", ""));
            if (url.isEmpty()) throw new IllegalArgumentException("URL fehlt (http:// oder https://)");
            synchronized (store) {
                if (store.monitors.size() >= 50) throw new IllegalArgumentException("Zu viele Monitore");
                Store.Monitor mo = new Store.Monitor();
                mo.id = "m" + Store.randomToken(6);
                mo.name = name.isEmpty() ? url : name;
                mo.url = url;
                store.monitors.add(mo);
                store.markDirty(true);
            }
            checkMonitorsSoon();
            json(ex, 200, state(ex));
            return;
        }
        String id = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
        String action = parts.length > 2 ? parts[2] : "";
        synchronized (store) {
            Store.Monitor mo = null;
            for (Store.Monitor x : store.monitors) if (x.id.equals(id)) { mo = x; break; }
            if (mo == null) throw new IllegalArgumentException("Monitor nicht gefunden");
            if (action.equals("delete")) store.monitors.remove(mo);
            else throw new IllegalArgumentException("Unbekannte Aktion");
            store.markDirty(true);
        }
        json(ex, 200, state(ex));
    }

    private void checkMonitorsSoon() {
        monitorExec.schedule(this::checkMonitors, 300, TimeUnit.MILLISECONDS);
    }

    private void checkMonitors() {
        List<Store.Monitor> list;
        synchronized (store) { list = new ArrayList<>(store.monitors); }
        boolean changed = false;
        for (Store.Monitor mo : list) {
            String status; long ms;
            long t0 = System.currentTimeMillis();
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(mo.url))
                        .timeout(Duration.ofSeconds(10)).method("HEAD", HttpRequest.BodyPublishers.noBody())
                        .header("User-Agent", "NikoPanel-Monitor").build();
                HttpResponse<Void> res = monitorHttp.send(req, HttpResponse.BodyHandlers.discarding());
                ms = System.currentTimeMillis() - t0;
                status = res.statusCode() < 500 ? "up" : "down";
            } catch (Exception e) {
                // HEAD nicht unterstützt? Dann GET versuchen.
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(mo.url))
                            .timeout(Duration.ofSeconds(10)).GET().header("User-Agent", "NikoPanel-Monitor").build();
                    HttpResponse<Void> res = monitorHttp.send(req, HttpResponse.BodyHandlers.discarding());
                    ms = System.currentTimeMillis() - t0;
                    status = res.statusCode() < 500 ? "up" : "down";
                } catch (Exception e2) {
                    ms = -1; status = "down";
                }
            }
            synchronized (store) {
                for (Store.Monitor cur : store.monitors) {
                    if (cur.id.equals(mo.id)) {
                        if (!status.equals(cur.status)) changed = true;
                        cur.status = status; cur.ms = ms; cur.checkedAt = System.currentTimeMillis();
                        break;
                    }
                }
            }
        }
        if (changed) store.markDirty(false);
    }

    private static String cleanCatUrl(String u) {
        u = u == null ? "" : u.trim();
        if (u.isEmpty()) return "";
        if (!u.matches("(?i)https?://.*")) throw new IllegalArgumentException("Die URL muss mit http:// oder https:// beginnen");
        return u.length() > 300 ? u.substring(0, 300) : u;
    }

    private void handleCategories(HttpExchange ex, String[] parts, String method) throws IOException {
        requirePost(method);
        if (parts.length == 1) {
            Map<String, Object> req = Json.parseObject(body(ex, 2048));
            String name = cut(Json.str(req, "name", "").trim(), 40);
            if (name.isEmpty()) throw new IllegalArgumentException("Name fehlt");
            synchronized (store) {
                if (store.categories.size() >= 30) throw new IllegalArgumentException("Zu viele Kategorien");
                Store.Category c = new Store.Category();
                c.id = "c" + Store.randomToken(6);
                c.name = name;
                c.url = cleanCatUrl(Json.str(req, "url", ""));
                store.categories.add(c);
                store.event("category", "Kategorie erstellt: " + name);
                store.markDirty(true);
            }
            json(ex, 200, state(ex));
            return;
        }
        String id = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
        String action = parts.length > 2 ? parts[2] : "";
        String raw = body(ex, 2048);
        Map<String, Object> req = Json.parseObject(raw.isBlank() ? "{}" : raw);
        synchronized (store) {
            Store.Category c = null;
            for (Store.Category x : store.categories) if (x.id.equals(id)) { c = x; break; }
            if (c == null) throw new IllegalArgumentException("Kategorie nicht gefunden");
            switch (action) {
                case "update" -> {
                    if (req.containsKey("name")) {
                        String name = cut(Json.str(req, "name", "").trim(), 40);
                        if (!name.isEmpty()) c.name = name;
                    }
                    if (req.containsKey("url")) c.url = cleanCatUrl(Json.str(req, "url", ""));
                    store.event("category", "Kategorie bearbeitet: " + c.name);
                }
                case "delete" -> {
                    store.categories.remove(c);
                    store.event("category", "Kategorie gelöscht: " + c.name);
                }
                default -> throw new IllegalArgumentException("Unbekannte Aktion");
            }
            store.markDirty(true);
        }
        json(ex, 200, state(ex));
    }

    private void handleServers(HttpExchange ex, String[] parts, String method) throws IOException {
        requirePost(method);
        if (parts.length < 3) throw new IllegalArgumentException("Aktion fehlt");
        String id = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
        Map<String, Object> req = Json.parseObject(body(ex, 4096).isBlank() ? "{}" : body(ex, 0));

        if (parts[2].equals("exec")) {
            handleExec(ex, id, req);
            return;
        }
        synchronized (store) {
            Store.ServerInfo s = store.servers.get(id);
            if (s == null) throw new IllegalArgumentException("Server nicht gefunden");
            String label = s.ip + (s.port > 0 ? ":" + s.port : "");
            switch (parts[2]) {
                case "block" -> {
                    s.blocked = Json.bool(req, "blocked", true);
                    store.event("server", "Server " + label + (s.blocked ? " gesperrt" : " entsperrt"));
                }
                case "adopt" -> {
                    String k = s.key == null ? "" : s.key.trim();
                    if (!k.matches("[A-Za-z0-9-]{4,64}")) throw new IllegalArgumentException("Dieser Server sendet keinen gültigen Key");
                    if (store.keys.containsKey(k)) throw new IllegalArgumentException("Key existiert schon");
                    Store.LicenseKey lk = new Store.LicenseKey();
                    lk.key = k;
                    lk.name = cut(s.motd.replaceAll("§.", "").trim().isEmpty() ? label : s.motd.replaceAll("§.", "").trim(), 60);
                    lk.maxServers = 1;
                    lk.createdAt = System.currentTimeMillis();
                    store.keys.put(k, lk);
                    s.blocked = false;
                    store.event("key", "Key von Server " + label + " übernommen");
                }
                case "forget" -> {
                    store.servers.remove(id);
                    store.event("server", "Server " + label + " aus der Liste entfernt");
                }
                default -> throw new IllegalArgumentException("Unbekannte Aktion");
            }
            store.markDirty(true);
        }
        json(ex, 200, state(ex));
    }

    /** Panel führt einen Konsolen-Befehl auf einem Server aus und wartet kurz auf die Ausgabe. */
    private void handleExec(HttpExchange ex, String id, Map<String, Object> req) throws IOException {
        String command = Json.str(req, "command", "").trim();
        if (command.isEmpty()) throw new IllegalArgumentException("Kein Befehl");
        if (command.length() > 512) throw new IllegalArgumentException("Befehl zu lang");
        String label;
        synchronized (store) {
            Store.ServerInfo s = store.servers.get(id);
            if (s == null) throw new IllegalArgumentException("Server nicht gefunden");
            if (!s.online(System.currentTimeMillis())) throw new IllegalArgumentException("Server ist offline");
            if (!s.adminPanel) throw new IllegalArgumentException("Auf diesem Server ist das Admin-Panel nicht aktiviert (admin-panel.enabled in der config.yml)");
            label = s.ip + (s.port > 0 ? ":" + s.port : "");
            store.event("command", "Befehl auf " + label + ": " + command);
            store.markDirty(false);
        }
        String output = admin.exec(id, command);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("output", output);
        json(ex, 200, res);
    }

    /**
     * WinterRanks im Panel bearbeiten: schickt einen "wrpanel ..."-Befehl an den Server und
     * gibt die JSON-Antwort des Plugins zurück. Nur Abfragen werden nicht im Verlauf geloggt.
     */
    private void handleWinterRanks(HttpExchange ex, String[] parts, String method) throws IOException {
        requirePost(method);
        if (parts.length < 2) throw new IllegalArgumentException("Server fehlt");
        String id = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
        Map<String, Object> req = Json.parseObject(body(ex, 64 * 1024));
        String command = Json.str(req, "command", "").trim();
        if (!command.matches("(state|rank|delete|default|setplayer|settings)( [A-Za-z0-9_.=-]{1,40000})*")) {
            throw new IllegalArgumentException("Ungültiger Befehl");
        }
        String label;
        synchronized (store) {
            Store.ServerInfo s = store.servers.get(id);
            if (s == null || !s.product.equals("winterranks")) throw new IllegalArgumentException("Server nicht gefunden");
            if (!s.online(System.currentTimeMillis())) throw new IllegalArgumentException("Server ist offline");
            if (!s.adminPanel) throw new IllegalArgumentException("Auf diesem Server ist die Panel-Verbindung aus (admin-panel.enabled in der config.yml)");
            if (!"valid".equals(s.lastStatus)) throw new IllegalArgumentException("Die Lizenz dieses Servers ist nicht gültig");
            label = s.ip + (s.port > 0 ? ":" + s.port : "");
            if (!command.equals("state")) {
                String verb = command.split(" ", 2)[0];
                String what = switch (verb) {
                    case "rank" -> "Rang bearbeitet";
                    case "delete" -> "Rang gelöscht: " + command.substring(7);
                    case "default" -> "Standard-Rang: " + command.substring(8);
                    case "setplayer" -> "Rang gesetzt: " + command.substring(10);
                    default -> "Einstellungen geändert";
                };
                store.event("winterranks", "WinterRanks auf " + label + ": " + what);
                store.markDirty(false);
            }
        }
        String output = admin.exec(id, "wrpanel " + command);
        Object parsed;
        try {
            parsed = Json.parse(output);
        } catch (RuntimeException e) {
            parsed = Map.of("ok", false, "error", output);
        }
        json(ex, 200, parsed);
    }

    private Map<String, Object> state(HttpExchange ex) {
        long now = System.currentTimeMillis();
        Map<String, Object> m = new LinkedHashMap<>();
        synchronized (store) {
            Map<String, int[]> perKey = new HashMap<>(); // [online, gesamt]
            int online = 0, players = 0;
            List<Object> servers = new ArrayList<>();
            for (Store.ServerInfo s : store.servers.values()) {
                boolean on = s.online(now);
                int[] c = perKey.computeIfAbsent(s.key, k -> new int[2]);
                c[1]++;
                if (on) {
                    c[0]++;
                    if (s.product.equals("antixray")) {
                        online++;
                        players += s.players;
                    }
                }
                Map<String, Object> j = s.toJson();
                j.put("online", on);
                j.put("keyName", keyLabel(s.key));
                boolean liveFresh = now - s.liveAt < 15_000;
                j.put("livePlayers", liveFresh ? s.livePlayers : new ArrayList<>());
                j.put("liveAt", s.liveAt);
                List<Object> evs = new ArrayList<>(s.liveEvents);
                int from = Math.max(0, evs.size() - 80);
                j.put("liveEvents", evs.subList(from, evs.size()));
                servers.add(j);
            }
            List<Object> keys = new ArrayList<>();
            for (Store.LicenseKey k : store.keys.values()) {
                Map<String, Object> j = k.toJson();
                int[] c = perKey.getOrDefault(k.key, new int[2]);
                j.put("serversOnline", c[0]);
                j.put("serversTotal", c[1]);
                j.put("expired", k.expiresAt > 0 && now > k.expiresAt);
                j.put("bypass", new ArrayList<>(k.bypass));
                keys.add(j);
            }
            Map<String, Object> settings = new LinkedHashMap<>();
            settings.put("globalEnabled", store.globalEnabled);
            settings.put("publicUrl", store.publicUrl);
            settings.put("detectedUrl", detectedUrl(ex));
            settings.put("heartbeatSeconds", store.heartbeatSeconds);
            settings.put("gistBackup", store.gistEnabled());
            settings.put("brandName", store.brandName);
            settings.put("theme", store.theme);
            settings.put("twoFactor", store.totpEnabled);
            settings.put("appData", store.appData);
            m.put("health", hostHealth());
            List<Object> cats = new ArrayList<>();
            for (Store.Category c : store.categories) cats.add(c.toJson());
            m.put("categories", cats);
            List<Object> mons = new ArrayList<>();
            for (Store.Monitor mo : store.monitors) mons.add(mo.toJson());
            m.put("monitors", mons);
            m.put("now", now);
            m.put("settings", settings);
            long axKeys = store.keys.values().stream().filter(k -> k.product.equals("antixray")).count();
            m.put("stats", Map.of("keys", axKeys, "serversOnline", online, "players", players));
            m.put("keys", keys);
            m.put("servers", servers);
            m.put("events", new ArrayList<>(store.events));
        }
        return m;
    }

    // ================================================================== Plugin-Download

    private void handleDownload(HttpExchange ex) throws IOException {
        Map<String, String> q = query(ex);
        String key = q.getOrDefault("key", "");
        String url;
        synchronized (store) {
            if (!key.isEmpty() && !store.keys.containsKey(key)) throw new IllegalArgumentException("Key nicht gefunden");
            url = store.publicUrl.isEmpty() ? detectedUrl(ex) : store.publicUrl;
        }
        String product = Store.productOf(q.getOrDefault("product", "antixray"));
        synchronized (store) {
            Store.LicenseKey lk = store.keys.get(key);
            if (lk != null) product = lk.product;
        }
        boolean wr = product.equals("winterranks");
        byte[] jar = customizePluginJar(wr ? winterRanksJar : pluginJar, url, key);
        String base = wr ? "WinterRanks" : "AntiXray";
        Headers h = ex.getResponseHeaders();
        h.set("Content-Disposition", "attachment; filename=\"" + base + (key.isEmpty() ? "" : "-" + key) + ".jar\"");
        h.set("Cache-Control", "no-store");
        send(ex, 200, "application/java-archive", jar);
    }

    /** Baut Server-Adresse und Key in eine Kopie der Plugin-JAR ein. */
    static byte[] customizePluginJar(byte[] original, String url, String key) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(original.length + 1024);
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(original));
             ZipOutputStream zout = new ZipOutputStream(out)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                byte[] data = zin.readAllBytes();
                if (e.getName().equals("license.properties")) {
                    data = ("url=" + url.replace("\\", "\\\\") + "\n").getBytes(StandardCharsets.ISO_8859_1);
                } else if (e.getName().equals("config.yml") && !key.isEmpty()) {
                    String cfg = new String(data, StandardCharsets.UTF_8);
                    cfg = cfg.replaceFirst("(?m)^license-key:.*$", "license-key: \"" + key + "\"");
                    data = cfg.getBytes(StandardCharsets.UTF_8);
                }
                ZipEntry n = new ZipEntry(e.getName());
                n.setTime(e.getTime());
                zout.putNextEntry(n);
                zout.write(data);
                zout.closeEntry();
            }
        }
        return out.toByteArray();
    }

    // ================================================================== Hilfen

    private String detectedUrl(HttpExchange ex) {
        Headers h = ex.getRequestHeaders();
        String host = trustProxy && h.getFirst("X-Forwarded-Host") != null ? h.getFirst("X-Forwarded-Host") : h.getFirst("Host");
        if (host == null) host = "localhost";
        String proto = trustProxy && h.getFirst("X-Forwarded-Proto") != null ? h.getFirst("X-Forwarded-Proto") : "http";
        return proto.split(",")[0].trim() + "://" + host.split(",")[0].trim();
    }

    private String clientIp(HttpExchange ex) {
        if (trustProxy) {
            String fwd = ex.getRequestHeaders().getFirst("X-Forwarded-For");
            if (fwd != null && !fwd.isBlank()) return cut(fwd.split(",")[0].trim(), 64);
        }
        return ex.getRemoteAddress().getAddress().getHostAddress();
    }

    // ================================================================== Schach

    private void handleChess(HttpExchange ex, String[] parts, String method) throws IOException {
        String sub = parts.length > 1 ? parts[1] : "";
        try {
            switch (sub) {
                case "info" -> json(ex, 200, Map.of("recognition", chess.recognitionEnabled()));
                case "analyze" -> {
                    requirePost(method);
                    Map<String, Object> req = Json.parseObject(body(ex, 4096));
                    json(ex, 200, chess.analyze(Json.str(req, "fen", ""),
                            Json.num(req, "millis", 2000), (int) Json.num(req, "lines", 3)));
                }
                case "recognize" -> {
                    requirePost(method);
                    Map<String, Object> req = Json.parseObject(body(ex, 8_000_000));
                    json(ex, 200, chess.recognize(Json.str(req, "mediaType", "image/jpeg"), Json.str(req, "image", "")));
                }
                default -> json(ex, 404, Map.of("error", "Nicht gefunden"));
            }
        } catch (IllegalStateException | IOException e) {
            json(ex, 503, Map.of("error", e.getMessage() == null ? "Fehler" : e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            json(ex, 503, Map.of("error", "Abgebrochen"));
        }
    }

    private static String cleanUrl(String u) {
        u = u.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.isEmpty()) return "";
        if (!u.startsWith("http://") && !u.startsWith("https://")) throw new IllegalArgumentException("Adresse muss mit http:// oder https:// beginnen");
        return cut(u, 200);
    }

    private static void requirePost(String method) {
        if (!method.equals("POST")) throw new IllegalArgumentException("POST erwartet");
    }

    private static String cut(String s, int max) {
        return s == null ? "" : (s.length() > max ? s.substring(0, max) : s);
    }

    /**
     * Body der aktuellen Anfrage. Jede Anfrage läuft komplett auf einem Thread,
     * deshalb wird er pro Thread zwischengespeichert und in handle() geleert.
     * (HttpExchange-Attribute gelten für den ganzen Kontext, nicht pro Anfrage.)
     */
    private static final ThreadLocal<String> BODY = new ThreadLocal<>();

    /** Liest den Body einmal (max = 0: bereits gelesenen zurückgeben). */
    private static String body(HttpExchange ex, int max) throws IOException {
        String cached = BODY.get();
        if (cached != null) return cached;
        try (InputStream in = ex.getRequestBody()) {
            byte[] b = in.readNBytes(Math.max(max, 1) + 1);
            if (b.length > Math.max(max, 1)) throw new IllegalArgumentException("Anfrage zu groß");
            String s = new String(b, StandardCharsets.UTF_8);
            BODY.set(s);
            return s;
        }
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return m;
        for (String p : q.split("&")) {
            int eq = p.indexOf('=');
            if (eq <= 0) continue;
            m.put(URLDecoder.decode(p.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(p.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static void json(HttpExchange ex, int code, Object body) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, code, "application/json; charset=utf-8", Json.write(body).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int code, String type, byte[] data) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        if (ex.getRequestMethod().equals("HEAD") || data.length == 0) {
            // HEAD-Anfragen (z.B. Render-Prüfungen) bekommen nur Header, keinen Body.
            ex.sendResponseHeaders(code, -1);
            return;
        }
        ex.sendResponseHeaders(code, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    // ================================================================== Admin-Bridge

    /**
     * Vermittelt Konsolen-Befehle zwischen Panel und Plugin. Rein im Speicher, nichts
     * wird gesichert. Das Plugin hält per /api/admin-pull eine Anfrage offen; kommt ein
     * Befehl, wird sie geweckt. Die Ausgabe kommt per /api/admin-result zurück.
     */
    final class AdminBridge {
        private final class Pending {
            final String id = Store.randomToken(8);
            final String command;
            final CompletableFuture<String> result = new CompletableFuture<>();
            Pending(String command) { this.command = command; }
        }

        private final Map<String, java.util.concurrent.ConcurrentLinkedQueue<Pending>> queues = new ConcurrentHashMap<>();
        private final Map<String, Pending> byId = new ConcurrentHashMap<>();
        private final Map<String, CompletableFuture<Void>> waiters = new ConcurrentHashMap<>();

        /** Panel: Befehl einreihen, Plugin wecken, bis zu 12 s auf die Ausgabe warten. */
        String exec(String serverId, String command) {
            Pending p = new Pending(command);
            queues.computeIfAbsent(serverId, k -> new java.util.concurrent.ConcurrentLinkedQueue<>()).add(p);
            byId.put(p.id, p);
            CompletableFuture<Void> w = waiters.remove(serverId);
            if (w != null) w.complete(null);
            try {
                return p.result.get(12, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                return "(keine Antwort vom Server innerhalb 12 s - läuft das Plugin und ist admin-panel.enabled true?)";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "(abgebrochen)";
            } catch (ExecutionException e) {
                return "(Fehler)";
            } finally {
                byId.remove(p.id);
            }
        }

        /** Plugin: offene Befehle abholen (Long-Poll bis 25 s). */
        void handlePull(HttpExchange ex) throws IOException {
            Map<String, Object> req = Json.parseObject(body(ex, 4096));
            String serverId = Json.str(req, "serverId", "");
            if (serverId.isEmpty()) throw new IllegalArgumentException("serverId fehlt");
            var q = queues.computeIfAbsent(serverId, k -> new java.util.concurrent.ConcurrentLinkedQueue<>());
            if (q.isEmpty()) {
                CompletableFuture<Void> w = new CompletableFuture<>();
                waiters.put(serverId, w);
                try {
                    if (q.isEmpty()) w.get(25, TimeUnit.SECONDS);
                } catch (TimeoutException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException ignored) {
                } finally {
                    waiters.remove(serverId, w);
                }
            }
            List<Object> cmds = new ArrayList<>();
            for (Pending p = q.poll(); p != null; p = q.poll()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", p.id);
                c.put("cmd", p.command);
                cmds.add(c);
            }
            json(ex, 200, Map.of("commands", cmds));
        }

        /** Plugin: Ausgabe eines Befehls zurückmelden. */
        void handleResult(HttpExchange ex) throws IOException {
            // Groß genug auch für Karten-Kacheln (Base64-Bilddaten).
            Map<String, Object> req = Json.parseObject(body(ex, 1_200_000));
            String id = Json.str(req, "id", "");
            String output = Json.str(req, "output", "");
            Pending p = byId.get(id);
            if (p != null) p.result.complete(output);
            json(ex, 200, Map.of("ok", true));
        }
    }
}
