package dev.antixray.license;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schach-Modul: Stockfish per UCI (eigener Prozess) und Brett-Erkennung aus Fotos.
 * Die Erkennung nutzt die Claude-API (Umgebungsvariable ANTHROPIC_API_KEY).
 */
final class ChessService {

    private static final Logger LOG = Logger.getLogger("Schach");
    private static final Pattern FEN = Pattern.compile(
            "^([pnbrqkPNBRQK1-8]{1,8}/){7}[pnbrqkPNBRQK1-8]{1,8} [wb] (-|K?Q?k?q?) (-|[a-h][36]) \\d{1,3} \\d{1,4}$");
    private static final Pattern INFO_SCORE = Pattern.compile("score (cp|mate) (-?\\d+)");
    private static final Pattern INFO_DEPTH = Pattern.compile("(?:^| )depth (\\d+)");
    private static final Pattern INFO_MPV = Pattern.compile("multipv (\\d+)");
    private static final Pattern INFO_PV = Pattern.compile(" pv ((?:[a-h][1-8][a-h][1-8][qrbn]? ?)+)");

    private final String enginePath;
    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private Process proc;
    private BufferedReader in;
    private BufferedWriter out;

    ChessService() {
        String p = env("STOCKFISH_PATH", "");
        if (p.isEmpty()) {
            for (String c : new String[]{"/usr/games/stockfish", "/usr/bin/stockfish", "/usr/local/bin/stockfish"}) {
                if (Files.isExecutable(Path.of(c))) { p = c; break; }
            }
        }
        this.enginePath = p.isEmpty() ? "stockfish" : p;
        this.apiKey = env("ANTHROPIC_API_KEY", "");
        this.model = env("ANTHROPIC_MODEL", "claude-sonnet-5-5");
        this.baseUrl = env("ANTHROPIC_BASE_URL", "https://api.anthropic.com");
    }

    private static String env(String k, String def) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? def : v.trim();
    }

    boolean recognitionEnabled() {
        return !apiKey.isEmpty();
    }

    // ------------------------------------------------------------------ Engine

    private void ensureEngine() throws IOException {
        if (proc != null && proc.isAlive()) return;
        proc = new ProcessBuilder(enginePath).redirectErrorStream(true).start();
        in = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
        out = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8));
        send("uci");
        readUntil("uciok", 5000);
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        send("setoption name Threads value " + threads);
        send("setoption name Hash value 64");
        send("isready");
        readUntil("readyok", 5000);
        LOG.info("Stockfish gestartet: " + enginePath);
    }

    private void stopEngine() {
        if (proc != null) {
            proc.destroyForcibly();
            try { proc.waitFor(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        proc = null;
    }

    private void send(String cmd) throws IOException {
        out.write(cmd);
        out.write('\n');
        out.flush();
    }

    private String readLine(long deadline) throws IOException {
        while (!in.ready()) {
            if (System.currentTimeMillis() > deadline || !proc.isAlive()) throw new IOException("Engine antwortet nicht");
            try { Thread.sleep(5); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
        }
        String line = in.readLine();
        if (line == null) throw new IOException("Engine beendet");
        return line;
    }

    private void readUntil(String prefix, long timeoutMs) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            if (readLine(deadline).startsWith(prefix)) return;
        }
    }

    /** Prüft die Stellung grob, damit Stockfish keine unmöglichen Stellungen bekommt. */
    static String checkFen(String fen) {
        fen = fen == null ? "" : fen.trim().replaceAll("\\s+", " ");
        if (!FEN.matcher(fen).matches()) throw new IllegalArgumentException("Ungültige Stellung (FEN)");
        String[] ranks = fen.split(" ")[0].split("/");
        int wk = 0, bk = 0;
        for (int r = 0; r < 8; r++) {
            int n = 0;
            for (char c : ranks[r].toCharArray()) {
                if (Character.isDigit(c)) n += c - '0';
                else {
                    n++;
                    if (c == 'K') wk++;
                    if (c == 'k') bk++;
                    if ((c == 'P' || c == 'p') && (r == 0 || r == 7)) throw new IllegalArgumentException("Bauern dürfen nicht auf Reihe 1 oder 8 stehen");
                }
            }
            if (n != 8) throw new IllegalArgumentException("Reihe " + (8 - r) + " hat nicht 8 Felder");
        }
        if (wk != 1 || bk != 1) throw new IllegalArgumentException("Es braucht genau einen weissen und einen schwarzen König");
        return fen;
    }

    /** Analysiert die Stellung. Bewertungen immer aus Sicht von Weiss (+ = Weiss besser). */
    synchronized Map<String, Object> analyze(String fen, long millis, int lines) throws IOException {
        fen = checkFen(fen);
        millis = Math.max(200, Math.min(millis, 5000));
        lines = Math.max(1, Math.min(lines, 10));
        boolean blackToMove = fen.split(" ")[1].equals("b");
        try {
            return runAnalysis(fen, millis, lines, blackToMove);
        } catch (IOException e) {
            LOG.warning("Stockfish neu gestartet: " + e.getMessage());
            stopEngine();
            throw new IOException("Engine-Fehler, bitte nochmal versuchen");
        }
    }

    private Map<String, Object> runAnalysis(String fen, long millis, int lines, boolean blackToMove) throws IOException {
        ensureEngine();
        send("setoption name MultiPV value " + lines);
        send("isready");
        readUntil("readyok", 5000);
        send("position fen " + fen);
        send("go movetime " + millis);

        Map<Integer, Map<String, Object>> best = new TreeMap<>();
        String bestmove = null;
        long deadline = System.currentTimeMillis() + millis + 5000;
        while (bestmove == null) {
            String line = readLine(deadline);
            if (line.startsWith("bestmove")) {
                bestmove = line.split(" ")[1];
            } else if (line.startsWith("info") && line.contains(" pv ")) {
                Matcher sc = INFO_SCORE.matcher(line), dp = INFO_DEPTH.matcher(line), mp = INFO_MPV.matcher(line), pv = INFO_PV.matcher(line);
                if (!sc.find() || !pv.find()) continue;
                if (line.contains("lowerbound") || line.contains("upperbound")) continue;
                int k = mp.find() ? Integer.parseInt(mp.group(1)) : 1;
                long v = Long.parseLong(sc.group(2));
                if (blackToMove) v = -v;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("depth", dp.find() ? Long.parseLong(dp.group(1)) : 0L);
                m.put("scoreType", sc.group(1));
                m.put("score", v);
                List<Object> moves = new ArrayList<>();
                for (String mv : pv.group(1).trim().split(" ")) if (moves.size() < 12) moves.add(mv);
                m.put("pv", moves);
                best.put(k, m);
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("bestmove", bestmove);
        res.put("lines", new ArrayList<Object>(best.values()));
        return res;
    }

    // ------------------------------------------------------------------ Foto-Erkennung

    private static final String PROMPT = """
            Auf dem Bild ist ein Schachbrett (echtes Brett, Bildschirm oder Buchdiagramm).
            Bestimme die Stellung aller Figuren, Feld für Feld.

            Gib die Stellung aus Sicht von Weiss an: Reihe 8 zuerst, Reihe 1 zuletzt, jede Reihe von Linie a bis h.
            Zeichen in englischer FEN-Notation: Weiss gross (K Q R B N P), Schwarz klein (k q r b n p), leeres Feld ".".

            Achte genau auf die Ausrichtung: Wenn Koordinaten am Rand sichtbar sind, nutze sie.
            Sonst gilt: Das Eckfeld rechts unten aus Sicht des Spielers, der unten sitzt, ist hell.
            Wenn die schwarzen Figuren unten stehen, drehe die Stellung so, dass sie aus Sicht von Weiss stimmt.

            Gib zusätzlich an, wo im Bild die Seite von Weiss (Reihe 1) liegt: "unten", "oben", "links" oder "rechts".

            Ist kein Schachbrett zu sehen, antworte mit {"board": false}.

            Antworte NUR mit JSON in genau diesem Format, ohne weiteren Text:
            {"board": true, "ranks": ["rnbqkbnr", "pppppppp", "........", "........", "........", "........", "PPPPPPPP", "RNBQKBNR"], "white_side": "unten", "confidence": "hoch|mittel|tief", "note": "kurzer Hinweis auf Deutsch, falls etwas unsicher ist, sonst leer"}
            """;

    /** Fehler der Claude-API verständlich auf Deutsch übersetzen. */
    static String apiError(int code, String body) {
        String msg = "";
        try {
            Object err = Json.parseObject(body).get("error");
            if (err instanceof Map<?, ?> m && m.get("message") != null) msg = String.valueOf(m.get("message"));
        } catch (RuntimeException ignored) { }
        String low = msg.toLowerCase();
        if (low.contains("credit balance")) return "Kein Guthaben auf deinem Anthropic-Konto. Lade unter console.anthropic.com bei Billing Guthaben auf.";
        if (code == 401 || low.contains("api key")) return "API-Key ungültig. Prüfe ANTHROPIC_API_KEY auf Render.";
        if (code == 404 || low.contains("model")) return "Modell nicht verfügbar (" + msg + "). Setze ANTHROPIC_MODEL auf Render.";
        if (code == 429) return "Zu viele Anfragen, warte kurz und versuche es nochmal.";
        if (code == 529 || code >= 500) return "Claude ist gerade überlastet, versuche es gleich nochmal.";
        return "Erkennung fehlgeschlagen (" + code + (msg.isEmpty() ? "" : ": " + msg) + ")";
    }

    Map<String, Object> recognize(String mediaType, String base64) throws IOException, InterruptedException {
        if (!recognitionEnabled()) throw new IllegalStateException("Foto-Erkennung ist nicht eingerichtet (ANTHROPIC_API_KEY fehlt)");
        if (!mediaType.matches("image/(jpeg|png|webp)")) mediaType = "image/jpeg";
        if (!base64.matches("[A-Za-z0-9+/=]+")) throw new IllegalArgumentException("Ungültiges Bild");

        Map<String, Object> img = new LinkedHashMap<>();
        img.put("type", "image");
        img.put("source", Map.of("type", "base64", "media_type", mediaType, "data", base64));
        Map<String, Object> msg = Map.of("role", "user", "content", List.of(img, Map.of("type", "text", "text", PROMPT)));
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("model", model);
        req.put("max_tokens", 700);
        req.put("messages", List.of(msg));

        HttpRequest r = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/messages"))
                .timeout(Duration.ofSeconds(90))
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(req)))
                .build();
        HttpResponse<String> resp = http.send(r, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            LOG.warning("Claude-API " + resp.statusCode() + ": " + resp.body());
            throw new IOException(apiError(resp.statusCode(), resp.body()));
        }

        StringBuilder text = new StringBuilder();
        Object content = Json.parseObject(resp.body()).get("content");
        if (content instanceof List<?> l) {
            for (Object o : l) if (o instanceof Map<?, ?> m && "text".equals(m.get("type"))) text.append(m.get("text"));
        }
        int a = text.indexOf("{"), b = text.lastIndexOf("}");
        if (a < 0 || b < a) throw new IOException("Die Erkennung hat keine Stellung geliefert");
        Map<String, Object> res = Json.parseObject(text.substring(a, b + 1));
        if (Boolean.FALSE.equals(res.get("board"))) throw new IOException("Kein Schachbrett erkannt");
        Object ranks = res.get("ranks");
        if (!(ranks instanceof List<?> rl) || rl.size() != 8) throw new IOException("Es wurden nicht 8 Reihen erkannt");

        StringBuilder placement = new StringBuilder();
        for (Object row : rl) {
            String s = String.valueOf(row).replaceAll("[^KQRBNPkqrbnp.]", "");
            if (s.length() != 8) throw new IOException("Eine Reihe hat nicht 8 Felder");
            if (placement.length() > 0) placement.append('/');
            int empty = 0;
            for (char c : s.toCharArray()) {
                if (c == '.') empty++;
                else { if (empty > 0) { placement.append(empty); empty = 0; } placement.append(c); }
            }
            if (empty > 0) placement.append(empty);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("placement", placement.toString());
        out.put("confidence", Json.str(res, "confidence", ""));
        out.put("note", Json.str(res, "note", ""));
        String side = Json.str(res, "white_side", "unten");
        out.put("whiteSide", side.matches("unten|oben|links|rechts") ? side : "unten");
        return out;
    }
}
