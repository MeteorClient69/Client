package dev.antixray;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;

public final class AntiXrayPlugin extends JavaPlugin {

    private Settings settings;
    private MaskManager masks;
    private ProtocolLibHook protocolLib;
    private ViewTracker viewTracker;
    private BukkitTask revealTask;
    private BukkitTask trackerTask;
    private LicenseManager license;
    private RemoteAdmin remoteAdmin;
    private ActionMonitor monitor;
    private StressTest stress;

    /** Gesammelte Live-Meldungen fürs Panel abholen (leert die Warteschlange). */
    String drainMonitorEvents(int max) {
        return monitor != null ? monitor.drain(max) : "[]";
    }

    /** Server-Lasttest (CPU/RAM/TPS) fürs Admin-Panel. */
    StressTest stress() {
        if (stress == null) stress = new StressTest(this);
        return stress;
    }
    private OreFinder oreFinder;
    private boolean active;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        settings = Settings.load(getConfig(), getLogger());

        if (getConfig().getBoolean("hide-plugin-commands", true)) {
            CommandLog.hide(java.util.Set.of("erze", "oresearch", "erzsuche", "finder", "antixray"));
        }
        masks = new MaskManager(this);

        getServer().getPluginManager().registerEvents(new BlockListener(masks), this);

        oreFinder = new OreFinder(this);
        getServer().getPluginManager().registerEvents(oreFinder, this);
        PluginCommand find = getCommand("erze");
        if (find != null) find.setExecutor(oreFinder);

        license = new LicenseManager(this);
        updateActive();
        license.start();

        if (getConfig().getBoolean("admin-panel.enabled", true) && !license.baseUrl().isEmpty()) {
            remoteAdmin = new RemoteAdmin(this, license.baseUrl(), license.serverId(), license.http());
            remoteAdmin.start();
            if (getConfig().getBoolean("live-monitor.enabled", true)) {
                monitor = new ActionMonitor(this);
                getServer().getPluginManager().registerEvents(monitor, this);
            }
        }

        PluginCommand cmd = getCommand("antixray");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        if (remoteAdmin != null) remoteAdmin.stop();
        if (stress != null) stress.stopAll();
        if (oreFinder != null) oreFinder.stopAll();
        if (license != null) license.stop();
        if (masks != null) deactivate();
    }

    /** Schaltet das Anti-X-Ray an oder aus, je nach lokalem Schalter und Lizenz. */
    void updateActive() {
        boolean shouldRun = getConfig().getBoolean("enabled", true) && license.allowsRunning();
        if (shouldRun && !active) {
            startTasks();
            active = true;
            getLogger().info("AntiXray ist aktiv.");
        } else if (!shouldRun && active) {
            deactivate();
            String why = !getConfig().getBoolean("enabled", true) ? "lokal ausgeschaltet" : "Lizenz: " + license.state().text;
            getLogger().warning("AntiXray ist inaktiv (" + why + ").");
        } else if (!shouldRun && license.state() != LicenseManager.State.PENDING) {
            String why = !getConfig().getBoolean("enabled", true) ? "lokal ausgeschaltet" : "Lizenz: " + license.state().text;
            getLogger().warning("AntiXray ist inaktiv (" + why + ").");
        }
    }

    private void deactivate() {
        stopTasks();
        for (Player p : Bukkit.getOnlinePlayers()) masks.revealAll(p);
        masks.clear();
        active = false;
    }

    boolean isActive() {
        return active;
    }

    /** Spieler, für die AntiXray vom Panel aus abgeschaltet wurde (klein geschrieben). */
    private volatile java.util.Set<String> bypassPlayers = java.util.Set.of();

    boolean isBypassed(String playerName) {
        return playerName != null && bypassPlayers.contains(playerName.toLowerCase(java.util.Locale.ROOT));
    }

    /** Vom Lizenz-Server gelieferte Bypass-Liste übernehmen und Betroffene sofort anpassen. */
    void setBypassPlayers(java.util.Set<String> names) {
        java.util.Set<String> old = bypassPlayers;
        if (old.equals(names)) return;
        bypassPlayers = java.util.Set.copyOf(names);
        if (!active) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            String n = p.getName().toLowerCase(java.util.Locale.ROOT);
            boolean nowBypassed = bypassPlayers.contains(n);
            if (nowBypassed && !old.contains(n)) {
                masks.revealAll(p);                       // Erze wieder zeigen
                if (oreFinder != null) oreFinder.notifyGranted(p);
            } else if (!nowBypassed && old.contains(n)) {
                remaskLoadedChunksFor(p);                 // wieder verstecken
            }
        }
    }

    Settings settings() {
        return settings;
    }

    private void startTasks() {
        revealTask = Bukkit.getScheduler().runTaskTimer(this, masks::tick, 20L, settings.revealIntervalTicks);

        if (settings.useProtocolLib && Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            try {
                protocolLib = new ProtocolLibHook(this);
                protocolLib.register(masks, this::fallBackToSpigotMode);
                getLogger().info("ProtocolLib gefunden: Chunk-Pakete werden direkt erkannt.");
                maskAlreadyLoadedChunks();
                return;
            } catch (RuntimeException | LinkageError e) {
                protocolLib = null;
                getLogger().warning("ProtocolLib konnte nicht genutzt werden (" + e + ").");
            }
        }
        startViewTracker();
    }

    /**
     * Beim (Wieder-)Einschalten: Chunks, die Spieler schon geladen haben, sofort maskieren.
     * Im ProtocolLib-Modus kämen sonst nur neu gesendete Chunks dran. Verteilt über
     * mehrere Ticks, damit es nicht ruckelt.
     */
    private void maskAlreadyLoadedChunks() {
        long delay = 1;
        for (Player player : Bukkit.getOnlinePlayers()) delay = remaskLoadedChunksFor(player, delay);
    }

    /** Wie oben, aber nur für einen Spieler (z.B. wenn sein Bypass aufgehoben wird). */
    long remaskLoadedChunksFor(Player player, long startDelay) {
        int view = Bukkit.getViewDistance();
        long delay = startDelay;
        org.bukkit.World world = player.getWorld();
        int pcx = player.getLocation().getBlockX() >> 4;
        int pcz = player.getLocation().getBlockZ() >> 4;
        for (int cx = pcx - view; cx <= pcx + view; cx++) {
            for (int cz = pcz - view; cz <= pcz + view; cz++) {
                if (!world.isChunkLoaded(cx, cz)) continue;
                int fx = cx, fz = cz;
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (active) masks.maskChunk(player, world, fx, fz);
                }, delay++ / 8 + 1); // 8 Chunks pro Tick
            }
        }
        return delay;
    }

    void remaskLoadedChunksFor(Player player) {
        remaskLoadedChunksFor(player, 1);
    }

    private void startViewTracker() {
        viewTracker = new ViewTracker(this, masks);
        trackerTask = Bukkit.getScheduler().runTaskTimer(this, viewTracker::tick, 20L, 10L);
        getLogger().info("Reiner Spigot-Modus aktiv (ProtocolLib nicht genutzt).");
    }

    /** ProtocolLib ist im Betrieb gescheitert: abmelden und Spigot-Modus starten. */
    private void fallBackToSpigotMode() {
        if (!active || protocolLib == null) return;
        try {
            protocolLib.unregister();
        } catch (RuntimeException | LinkageError ignored) {
            // egal, wir hören ohnehin auf
        }
        protocolLib = null;
        startViewTracker();
    }

    private void stopTasks() {
        if (revealTask != null) revealTask.cancel();
        if (trackerTask != null) trackerTask.cancel();
        if (protocolLib != null) {
            try {
                protocolLib.unregister();
            } catch (RuntimeException | LinkageError ignored) {
                // ProtocolLib evtl. schon entladen
            }
        }
        revealTask = trackerTask = null;
        protocolLib = null;
        viewTracker = null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                if (active) deactivate();
                reloadConfig();
                settings = Settings.load(getConfig(), getLogger());
                updateActive();
                license.checkNow();
                license.refreshTelemetry();
                sender.sendMessage(ChatColor.GREEN + "AntiXray neu geladen.");
            }
            case "on", "off" -> {
                boolean on = sub.equals("on");
                getConfig().set("enabled", on);
                saveConfig();
                updateActive();
                if (on && !active) {
                    sender.sendMessage(ChatColor.YELLOW + "Eingeschaltet, aber inaktiv: Lizenz " + license.state().text + ".");
                } else {
                    sender.sendMessage(on ? ChatColor.GREEN + "AntiXray eingeschaltet." : ChatColor.RED + "AntiXray ausgeschaltet.");
                }
            }
            case "key" -> {
                if (args.length < 2) {
                    sender.sendMessage(ChatColor.RED + "Benutzung: /" + label + " key <Lizenz-Key>");
                    return true;
                }
                getConfig().set("license-key", args[1].trim());
                saveConfig();
                license.checkNow();
                sender.sendMessage(ChatColor.GRAY + "Key gespeichert, wird geprüft. Ergebnis mit /" + label + " status.");
            }
            case "status" -> {
                String mode = protocolLib != null ? "ProtocolLib" : "Spigot";
                sender.sendMessage(ChatColor.GRAY + "AntiXray: " + (active ? ChatColor.GREEN + "aktiv" : ChatColor.RED + "inaktiv")
                        + ChatColor.GRAY + " | Schalter: " + ChatColor.WHITE + (getConfig().getBoolean("enabled", true) ? "an" : "aus")
                        + ChatColor.GRAY + " | Lizenz: " + ChatColor.WHITE + license.state().text);
                if (active) {
                    sender.sendMessage(ChatColor.GRAY + "Modus " + ChatColor.WHITE + mode
                            + ChatColor.GRAY + ", maskierte Blöcke: " + ChatColor.WHITE + masks.maskedCount()
                            + ChatColor.GRAY + ", Aufdeck-Radius: " + ChatColor.WHITE + settings.revealRadius);
                }
            }
            default -> {
                sender.sendMessage(ChatColor.RED + "Benutzung: /" + label + " <status|on|off|key|reload>");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("status", "on", "off", "key", "reload").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        return List.of();
    }
}
