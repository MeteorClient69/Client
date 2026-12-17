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

    @Override
    public void onEnable() {
        saveDefaultConfig();
        settings = Settings.load(getConfig(), getLogger());
        masks = new MaskManager(this);

        getServer().getPluginManager().registerEvents(new BlockListener(masks), this);
        startTasks();

        PluginCommand cmd = getCommand("antixray");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        stopTasks();
        for (Player p : Bukkit.getOnlinePlayers()) masks.revealAll(p);
        masks.clear();
    }

    Settings settings() {
        return settings;
    }

    private void startTasks() {
        revealTask = Bukkit.getScheduler().runTaskTimer(this, masks::tick, 20L, settings.revealIntervalTicks);

        if (settings.useProtocolLib && Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            protocolLib = new ProtocolLibHook(this);
            protocolLib.register(masks);
            getLogger().info("ProtocolLib gefunden: Chunk-Pakete werden direkt erkannt.");
        } else {
            viewTracker = new ViewTracker(this, masks);
            trackerTask = Bukkit.getScheduler().runTaskTimer(this, viewTracker::tick, 20L, 10L);
            getLogger().info("Reiner Spigot-Modus aktiv (ProtocolLib nicht genutzt).");
        }
    }

    private void stopTasks() {
        if (revealTask != null) revealTask.cancel();
        if (trackerTask != null) trackerTask.cancel();
        if (protocolLib != null) protocolLib.unregister();
        revealTask = trackerTask = null;
        protocolLib = null;
        viewTracker = null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                stopTasks();
                for (Player p : Bukkit.getOnlinePlayers()) masks.revealAll(p);
                masks.clear();
                reloadConfig();
                settings = Settings.load(getConfig(), getLogger());
                startTasks();
                sender.sendMessage(ChatColor.GREEN + "AntiXray neu geladen. Neue Chunks werden maskiert.");
            }
            case "status" -> {
                String mode = protocolLib != null ? "ProtocolLib" : "Spigot";
                sender.sendMessage(ChatColor.GRAY + "AntiXray: Modus " + ChatColor.WHITE + mode
                        + ChatColor.GRAY + ", maskierte Blöcke: " + ChatColor.WHITE + masks.maskedCount()
                        + ChatColor.GRAY + ", Aufdeck-Radius: " + ChatColor.WHITE + settings.revealRadius);
            }
            default -> {
                sender.sendMessage(ChatColor.RED + "Benutzung: /" + label + " <reload|status>");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("reload", "status").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        return List.of();
    }
}
