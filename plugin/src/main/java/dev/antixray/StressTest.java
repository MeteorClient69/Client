package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Server-LASTTEST zum Prüfen der zugewiesenen Ressourcen (CPU/RAM/TPS).
 * Erzeugt gezielt und BEGRENZT Last auf dem eigenen Server, mit Live-Metriken,
 * Höchstwerten und automatischem Stopp. Alles ist gedeckelt, damit nichts
 * außer Kontrolle gerät (max. Dauer, RAM nur bis zu einem Sicherheitsabstand,
 * TPS-Verzögerung begrenzt, damit der Watchdog den Server nicht killt).
 *
 * Bewusst serverweit – kein Ziel auf einzelne Spieler (das wäre kein
 * Ressourcentest, sondern Schikane). Aufruf über die Admin-Bridge: axstress ...
 */
final class StressTest {

    private final AntiXrayPlugin plugin;

    private volatile boolean cpuRun;
    private volatile long cpuEnd;
    private int cpuThreads;
    private final List<Thread> threads = new ArrayList<>();

    private volatile byte[][] ram;
    private long ramMb;
    private long ramEnd;

    private BukkitTask tpsTask;
    private int tpsMs;
    private long tpsEnd;

    @SuppressWarnings("unused")
    private static volatile double sink;

    StressTest(AntiXrayPlugin plugin) {
        this.plugin = plugin;
    }

    String handle(String cmd) {
        String[] t = cmd.strip().split("\\s+");
        if (t.length < 2) return status();
        String op = t[1].toLowerCase(Locale.ROOT);
        try {
            switch (op) {
                case "status":
                    return status();
                case "stop":
                    stopAll();
                    return status();
                case "start": {
                    if (t.length < 3) return err("start cpu|ram|tps ...");
                    String mode = t[2].toLowerCase(Locale.ROOT);
                    switch (mode) {
                        case "cpu": {
                            int n = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() * 2, intArg(t, 3, 2)));
                            int sec = secs(t, 4);
                            startCpu(n, sec);
                            break;
                        }
                        case "ram": {
                            long mb = Math.max(16, intArg(t, 3, 256));
                            int sec = secs(t, 4);
                            startRam(mb, sec);
                            break;
                        }
                        case "tps": {
                            int ms = Math.max(1, Math.min(45, intArg(t, 3, 25)));
                            int sec = secs(t, 4);
                            startTps(ms, sec);
                            break;
                        }
                        default:
                            return err("Unbekannter Modus");
                    }
                    return status();
                }
                default:
                    return err("Unbekannte Aktion");
            }
        } catch (NumberFormatException e) {
            return err("Ungültige Zahl");
        } catch (Throwable e) {
            return err(e.getClass().getSimpleName());
        }
    }

    private static int intArg(String[] t, int i, int def) {
        return i < t.length ? Integer.parseInt(t[i]) : def;
    }

    private static int secs(String[] t, int i) {
        return Math.max(1, Math.min(300, intArg(t, i, 30)));
    }

    // -------------------------------------------------------------- CPU
    private void startCpu(int n, int sec) {
        stopCpu();
        cpuThreads = n;
        cpuEnd = System.currentTimeMillis() + sec * 1000L;
        cpuRun = true;
        for (int i = 0; i < n; i++) {
            Thread th = new Thread(() -> {
                double x = 1.0;
                while (cpuRun && System.currentTimeMillis() < cpuEnd) {
                    for (int k = 0; k < 200_000; k++) x += Math.sqrt(k * 1.3 + x) - Math.cbrt(x + 1);
                }
                sink = x;
            }, "AntiXray-Stress-CPU-" + i);
            th.setDaemon(true);
            th.start();
            threads.add(th);
        }
        Bukkit.getScheduler().runTaskLater(plugin, this::stopCpu, sec * 20L);
        plugin.getLogger().info("Lasttest: CPU-Last gestartet (" + n + " Threads, " + sec + "s).");
    }

    private void stopCpu() {
        cpuRun = false;
        for (Thread th : threads) th.interrupt();
        threads.clear();
        cpuThreads = 0;
    }

    // -------------------------------------------------------------- RAM
    private void startRam(long mb, int sec) {
        releaseRam();
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        long max = rt.maxMemory();
        long safety = 192L * 1024 * 1024;
        long freeMb = Math.max(0, (max - used - safety) / (1024 * 1024));
        long want = Math.min(mb, freeMb);
        int blocks = (int) Math.max(0, want / 8);
        byte[][] held = new byte[blocks][];
        long got = 0;
        try {
            for (int i = 0; i < blocks; i++) {
                held[i] = new byte[8 * 1024 * 1024];
                for (int j = 0; j < held[i].length; j += 4096) held[i][j] = (byte) j; // belegen, damit es wirklich reserviert ist
                got += 8;
            }
        } catch (OutOfMemoryError oom) {
            // soweit es ging; Rest freigeben
        }
        ram = held;
        ramMb = got;
        ramEnd = System.currentTimeMillis() + sec * 1000L;
        Bukkit.getScheduler().runTaskLater(plugin, this::releaseRam, sec * 20L);
        plugin.getLogger().info("Lasttest: RAM belegt (" + got + " MB, " + sec + "s).");
    }

    private void releaseRam() {
        ram = null;
        ramMb = 0;
        ramEnd = 0;
    }

    // -------------------------------------------------------------- TPS (Haupt-Thread bremsen)
    private void startTps(int ms, int sec) {
        stopTps();
        tpsMs = ms;
        tpsEnd = System.currentTimeMillis() + sec * 1000L;
        tpsTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (System.currentTimeMillis() >= tpsEnd) { stopTps(); return; }
            try { Thread.sleep(tpsMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }, 1L, 1L);
        plugin.getLogger().info("Lasttest: TPS-Verzögerung " + ms + " ms/Tick für " + sec + "s.");
    }

    private void stopTps() {
        if (tpsTask != null) tpsTask.cancel();
        tpsTask = null;
        tpsMs = 0;
        tpsEnd = 0;
    }

    void stopAll() {
        stopCpu();
        releaseRam();
        stopTps();
    }

    // -------------------------------------------------------------- Metriken
    private String status() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        double tps = 20.0;
        try {
            Object arr = Bukkit.getServer().getClass().getMethod("getTPS").invoke(Bukkit.getServer());
            if (arr instanceof double[] d && d.length > 0) tps = d[0];
        } catch (Throwable ignored) {}
        double cpu = -1, sys = -1;
        try {
            java.lang.management.OperatingSystemMXBean b = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (b instanceof com.sun.management.OperatingSystemMXBean os) {
                cpu = os.getProcessCpuLoad();
                sys = os.getCpuLoad();
            }
        } catch (Throwable ignored) {}
        int entities = 0, chunks = 0;
        for (World w : Bukkit.getWorlds()) {
            entities += w.getEntities().size();
            chunks += w.getLoadedChunks().length;
        }
        long now = System.currentTimeMillis();
        long left = Math.max(0, Math.max(cpuEnd, Math.max(ramEnd, tpsEnd)) - now) / 1000;
        boolean running = cpuRun || ram != null || tpsTask != null;
        return "{\"ok\":true,\"running\":" + running
                + ",\"cpuThreads\":" + cpuThreads
                + ",\"ramHeldMb\":" + ramMb
                + ",\"tpsMs\":" + tpsMs
                + ",\"secsLeft\":" + left
                + ",\"cores\":" + rt.availableProcessors()
                + ",\"m\":{"
                + "\"tps\":" + round(Math.min(20.0, tps))
                + ",\"ramUsedMb\":" + usedMb
                + ",\"ramMaxMb\":" + maxMb
                + ",\"cpu\":" + round(cpu)
                + ",\"sys\":" + round(sys)
                + ",\"players\":" + Bukkit.getOnlinePlayers().size()
                + ",\"entities\":" + entities
                + ",\"chunks\":" + chunks
                + "}}";
    }

    private static double round(double v) {
        if (v < 0 || Double.isNaN(v)) return -1;
        return Math.round(v * 100.0) / 100.0;
    }

    private static String err(String m) {
        return "{\"ok\":false,\"error\":\"" + m.replace("\"", "'") + "\"}";
    }
}
