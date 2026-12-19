package dev.antixray.license;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Alle Daten des Lizenz-Servers. Wird als JSON-Datei gespeichert und, falls
 * GIST_ID und GITHUB_TOKEN gesetzt sind, zusätzlich in einem GitHub Gist
 * (für Hoster wie Render, deren Dateisystem beim Neustart gelöscht wird).
 * Alle öffentlichen Methoden sind synchronisiert.
 */
final class Store {

    static final long ONLINE_MILLIS = 75_000;

    static final class Monitor {
        String id = "";
        String name = "";
        String url = "";
        String status = "unknown";   // up | down | unknown
        long ms = -1;
        long checkedAt = 0;
        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", name);
            m.put("url", url);
            m.put("status", status);
            m.put("ms", ms);
            m.put("checkedAt", checkedAt);
            return m;
        }
    }

    static final class Category {
        String id = "";
        String name = "";
        String url = "";
        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", name);
            m.put("url", url);
            return m;
        }
    }

    static final class LicenseKey {
        String key;
        String name = "";
        boolean active = true;
        long createdAt;
        long expiresAt;   // 0 = nie
        int maxServers;   // 0 = unbegrenzt
        /** Spieler (klein geschrieben), bei denen AntiXray aus ist (sie sehen alle Erze). */
        final java.util.LinkedHashSet<String> bypass = new java.util.LinkedHashSet<>();
        /** Für welches Plugin der Key gilt: "antixray" oder "winterranks". */
        String product = "antixray";
        /** WinterRanks: Spieler (klein geschrieben), die ingame /rang benutzen dürfen. */
        final java.util.LinkedHashSet<String> rankAdmins = new java.util.LinkedHashSet<>();
        /** WinterRanks: dürfen OPs /rang zusätzlich benutzen? */
        boolean opsAllowed = true;

        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("name", name);
            m.put("active", active);
            m.put("createdAt", createdAt);
            m.put("expiresAt", expiresAt);
            m.put("maxServers", maxServers);
            m.put("bypass", new ArrayList<>(bypass));
            m.put("product", product);
            m.put("rankAdmins", new ArrayList<>(rankAdmins));
            m.put("opsAllowed", opsAllowed);
            return m;
        }

        static LicenseKey fromJson(Map<String, Object> m) {
            LicenseKey k = new LicenseKey();
            k.key = Json.str(m, "key", "");
            k.name = Json.str(m, "name", "");
            k.active = Json.bool(m, "active", true);
            k.createdAt = Json.num(m, "createdAt", 0);
            k.expiresAt = Json.num(m, "expiresAt", 0);
            k.maxServers = (int) Json.num(m, "maxServers", 0);
            if (m.get("bypass") instanceof List<?> l) {
                for (Object o : l) if (o instanceof String bp && !bp.isBlank()) k.bypass.add(bp.toLowerCase());
            }
            k.product = productOf(Json.str(m, "product", "antixray"));
            if (m.get("rankAdmins") instanceof List<?> l) {
                for (Object o : l) if (o instanceof String ra && !ra.isBlank()) k.rankAdmins.add(ra.toLowerCase());
            }
            k.opsAllowed = Json.bool(m, "opsAllowed", true);
            return k;
        }
    }

    static final class ServerInfo {
        String serverId;
        String key = "";
        String ip = "";
        int port;
        String motd = "";
        String version = "";
        String software = "";
        int players;
        int maxPlayers;
        String pluginVersion = "";
        boolean antixrayActive;
        boolean blocked;
        long firstSeen;
        long lastSeen;
        String lastStatus = "";
        boolean adminPanel;
        /** Welches Plugin sich meldet: "antixray" oder "winterranks". */
        String product = "antixray";
        final List<String> playerNames = new ArrayList<>();
        // Live-Karte + Live-Monitor: nur im Speicher, nicht gespeichert.
        long liveAt;
        List<Map<String, Object>> livePlayers = new ArrayList<>();
        final java.util.ArrayDeque<Map<String, Object>> liveEvents = new java.util.ArrayDeque<>();

        boolean online(long now) {
            return now - lastSeen < ONLINE_MILLIS;
        }

        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("serverId", serverId);
            m.put("key", key);
            m.put("ip", ip);
            m.put("port", port);
            m.put("motd", motd);
            m.put("version", version);
            m.put("software", software);
            m.put("players", players);
            m.put("maxPlayers", maxPlayers);
            m.put("pluginVersion", pluginVersion);
            m.put("antixrayActive", antixrayActive);
            m.put("blocked", blocked);
            m.put("firstSeen", firstSeen);
            m.put("lastSeen", lastSeen);
            m.put("lastStatus", lastStatus);
            m.put("adminPanel", adminPanel);
            m.put("product", product);
            m.put("playerNames", new ArrayList<>(playerNames));
            return m;
        }

        static ServerInfo fromJson(Map<String, Object> m) {
            ServerInfo s = new ServerInfo();
            s.serverId = Json.str(m, "serverId", "");
            s.key = Json.str(m, "key", "");
            s.ip = Json.str(m, "ip", "");
            s.port = (int) Json.num(m, "port", 0);
            s.motd = Json.str(m, "motd", "");
            s.version = Json.str(m, "version", "");
            s.software = Json.str(m, "software", "");
            s.players = (int) Json.num(m, "players", 0);
            s.maxPlayers = (int) Json.num(m, "maxPlayers", 0);
            s.pluginVersion = Json.str(m, "pluginVersion", "");
            s.antixrayActive = Json.bool(m, "antixrayActive", false);
            s.blocked = Json.bool(m, "blocked", false);
            s.firstSeen = Json.num(m, "firstSeen", 0);
            s.lastSeen = Json.num(m, "lastSeen", 0);
            s.lastStatus = Json.str(m, "lastStatus", "");
            s.adminPanel = Json.bool(m, "adminPanel", false);
            s.product = productOf(Json.str(m, "product", "antixray"));
            if (m.get("playerNames") instanceof List<?> l) {
                for (Object o : l) if (o instanceof String ps) s.playerNames.add(ps);
            }
            return s;
        }
    }

    // ------------------------------------------------------------------ Zustand

    private final Logger log;
    private final Path file;
    private final String gistId;
    private final String githubToken;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    boolean globalEnabled = true;
    String publicUrl = "";
    int heartbeatSeconds = 30;
    String brandName = "";
    String theme = "";
    String totpSecret = "";
    boolean totpEnabled = false;
    String appData = "";
    final List<Category> categories = new ArrayList<>();
    final List<Monitor> monitors = new ArrayList<>();
    final Map<String, LicenseKey> keys = new LinkedHashMap<>();
    final Map<String, ServerInfo> servers = new LinkedHashMap<>();
    final Deque<Map<String, Object>> events = new ArrayDeque<>();

    /** Datei muss geschrieben werden. */
    private boolean dirty;
    /** Wichtige Änderung (Keys, Einstellungen, Sperren): auch ins Gist. */
    private boolean importantDirty;
    private long lastGistSave;

    /** Wird bei jeder wichtigen Änderung erhöht. Plugins warten per Long-Polling darauf. */
    private long revision = 1;
    private CompletableFuture<Long> nextChange = new CompletableFuture<>();

    Store(Path dataDir, Logger log) {
        this.log = log;
        this.file = dataDir.resolve("data.json");
        this.gistId = env("GIST_ID");
        this.githubToken = env("GITHUB_TOKEN");
    }

    private static String env(String k) {
        String v = System.getenv(k);
        return v == null ? "" : v.trim();
    }

    boolean gistEnabled() {
        return !gistId.isEmpty() && !githubToken.isEmpty();
    }

    // ------------------------------------------------------------------ Laden / Speichern

    synchronized void load() throws IOException {
        String text = null;
        if (gistEnabled()) {
            text = loadFromGist();
            if (text != null) log.info("Daten aus GitHub Gist geladen.");
        }
        if (text == null && Files.exists(file)) {
            text = Files.readString(file);
            log.info("Daten aus " + file + " geladen.");
        }
        if (text == null || text.isBlank()) {
            log.info("Keine gespeicherten Daten gefunden, starte leer.");
            return;
        }
        fromJson(Json.parseObject(text));
    }

    @SuppressWarnings("unchecked")
    private void fromJson(Map<String, Object> root) {
        globalEnabled = Json.bool(root, "globalEnabled", true);
        publicUrl = Json.str(root, "publicUrl", "");
        heartbeatSeconds = (int) Math.max(10, Math.min(300, Json.num(root, "heartbeatSeconds", 30)));
        brandName = Json.str(root, "brandName", "");
        theme = Json.str(root, "theme", "");
        totpSecret = Json.str(root, "totpSecret", "");
        totpEnabled = Json.bool(root, "totpEnabled", false);
        appData = Json.str(root, "appData", "");
        monitors.clear();
        if (root.get("monitors") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map) {
                    Map<String, Object> mm = (Map<String, Object>) o;
                    Monitor mo = new Monitor();
                    mo.id = Json.str(mm, "id", "").trim();
                    mo.name = Json.str(mm, "name", "").trim();
                    mo.url = Json.str(mm, "url", "").trim();
                    mo.status = Json.str(mm, "status", "unknown");
                    mo.ms = (long) Json.num(mm, "ms", -1);
                    mo.checkedAt = (long) Json.num(mm, "checkedAt", 0);
                    if (!mo.id.isEmpty() && !mo.url.isEmpty()) monitors.add(mo);
                }
            }
        }
        categories.clear();
        keys.clear();
        servers.clear();
        events.clear();
        if (root.get("categories") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map) {
                    Map<String, Object> mm = (Map<String, Object>) o;
                    Category c = new Category();
                    c.id = Json.str(mm, "id", "").trim();
                    c.name = Json.str(mm, "name", "").trim();
                    c.url = Json.str(mm, "url", "").trim();
                    if (!c.id.isEmpty() && !c.name.isEmpty()) categories.add(c);
                }
            }
        }
        if (root.get("keys") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map) {
                    LicenseKey k = LicenseKey.fromJson((Map<String, Object>) o);
                    if (!k.key.isEmpty()) keys.put(k.key, k);
                }
            }
        }
        if (root.get("servers") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map) {
                    ServerInfo s = ServerInfo.fromJson((Map<String, Object>) o);
                    if (!s.serverId.isEmpty()) servers.put(s.serverId, s);
                }
            }
        }
        if (root.get("events") instanceof List<?> l) {
            for (Object o : l) if (o instanceof Map) events.addLast((Map<String, Object>) o);
        }
    }

    private Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("globalEnabled", globalEnabled);
        m.put("publicUrl", publicUrl);
        m.put("heartbeatSeconds", heartbeatSeconds);
        m.put("brandName", brandName);
        m.put("theme", theme);
        m.put("totpSecret", totpSecret);
        m.put("totpEnabled", totpEnabled);
        m.put("appData", appData);
        List<Object> mons = new ArrayList<>();
        for (Monitor mo : monitors) mons.add(mo.toJson());
        m.put("monitors", mons);
        List<Object> cats = new ArrayList<>();
        for (Category c : categories) cats.add(c.toJson());
        m.put("categories", cats);
        List<Object> k = new ArrayList<>();
        for (LicenseKey lk : keys.values()) k.add(lk.toJson());
        m.put("keys", k);
        List<Object> s = new ArrayList<>();
        for (ServerInfo si : servers.values()) s.add(si.toJson());
        m.put("servers", s);
        m.put("events", new ArrayList<>(events));
        return m;
    }

    synchronized void markDirty(boolean important) {
        dirty = true;
        if (important) {
            importantDirty = true;
            // Alle wartenden Plugins sofort wecken.
            revision++;
            CompletableFuture<Long> done = nextChange;
            nextChange = new CompletableFuture<>();
            done.complete(revision);
        }
    }

    synchronized long revision() {
        return revision;
    }

    /** Wird erfüllt, sobald sich das nächste Mal etwas Wichtiges ändert. */
    synchronized CompletableFuture<Long> nextChange() {
        return nextChange;
    }

    /** Regelmäßig aufgerufen: schreibt die Datei und ggf. das Gist. */
    void flush(boolean force) {
        String text;
        boolean toGist;
        synchronized (this) {
            long now = System.currentTimeMillis();
            toGist = gistEnabled() && (importantDirty || (dirty && now - lastGistSave > 15 * 60_000L) || (force && dirty));
            if (!dirty && !force) return;
            text = Json.write(toJson());
            dirty = false;
            if (toGist) {
                importantDirty = false;
                lastGistSave = now;
            }
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("data.json.tmp");
            Files.writeString(tmp, text);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warning("Konnte " + file + " nicht schreiben: " + e.getMessage());
        }
        if (toGist && !saveToGist(text)) {
            synchronized (this) {
                importantDirty = true; // später erneut versuchen
            }
        }
    }

    private static final String GIST_FILE = "antixray-license-data.json";

    @SuppressWarnings("unchecked")
    private String loadFromGist() {
        try {
            HttpResponse<String> res = http.send(gistRequest().GET().build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warning("Gist konnte nicht geladen werden (HTTP " + res.statusCode() + ").");
                return null;
            }
            Map<String, Object> gist = Json.parseObject(res.body());
            if (!(gist.get("files") instanceof Map<?, ?> files)) return null;
            Object f = files.get(GIST_FILE);
            if (!(f instanceof Map)) return null;
            Map<String, Object> fm = (Map<String, Object>) f;
            if (Json.bool(fm, "truncated", false)) {
                String raw = Json.str(fm, "raw_url", "");
                HttpResponse<String> r2 = http.send(HttpRequest.newBuilder(URI.create(raw))
                        .header("Authorization", "Bearer " + githubToken).GET().build(), HttpResponse.BodyHandlers.ofString());
                return r2.statusCode() == 200 ? r2.body() : null;
            }
            return Json.str(fm, "content", null);
        } catch (IOException | IllegalArgumentException e) {
            log.warning("Gist konnte nicht geladen werden: " + e.getMessage());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private boolean saveToGist(String text) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("content", text);
        Map<String, Object> files = new LinkedHashMap<>();
        files.put(GIST_FILE, content);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("files", files);
        try {
            HttpResponse<String> res = http.send(gistRequest()
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8))
                    .build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                log.warning("Gist konnte nicht gespeichert werden (HTTP " + res.statusCode() + ").");
                return false;
            }
            return true;
        } catch (IOException e) {
            log.warning("Gist konnte nicht gespeichert werden: " + e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private HttpRequest.Builder gistRequest() {
        return HttpRequest.newBuilder(URI.create("https://api.github.com/gists/" + gistId))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", "Bearer " + githubToken)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "AntiXray-LicenseServer");
    }

    // ------------------------------------------------------------------ Ereignisse

    synchronized void event(String type, String text) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("time", System.currentTimeMillis());
        e.put("type", type);
        e.put("text", text);
        events.addFirst(e);
        while (events.size() > 200) events.removeLast();
        dirty = true;
    }

    // ------------------------------------------------------------------ Keys

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Bekannte Produkte. Alles Unbekannte gilt als AntiXray (ältere Daten und Plugins). */
    static String productOf(String p) {
        return "winterranks".equals(p) ? "winterranks" : "antixray";
    }

    static String newKeyString() {
        return newKeyString("AX");
    }

    static String newKeyString(String prefix) {
        StringBuilder b = new StringBuilder(prefix);
        for (int g = 0; g < 4; g++) {
            b.append('-');
            for (int c = 0; c < 5; c++) b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }

    static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}
