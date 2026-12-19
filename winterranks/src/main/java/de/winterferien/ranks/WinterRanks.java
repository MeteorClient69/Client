package de.winterferien.ranks;

import de.winterferien.ranks.command.RankCommand;
import de.winterferien.ranks.display.DisplayManager;
import de.winterferien.ranks.gui.GuiListener;
import de.winterferien.ranks.gui.Menu;
import de.winterferien.ranks.input.ChatInput;
import de.winterferien.ranks.listener.PlayerListener;
import de.winterferien.ranks.panel.LicenseLink;
import de.winterferien.ranks.rank.RankManager;
import de.winterferien.ranks.util.Colors;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class WinterRanks extends JavaPlugin {

    private RankManager ranks;
    private DisplayManager display;
    private ChatInput input;
    private LicenseLink license;
    /** Läuft die Anzeige (Tab, Nametag) gerade? */
    private boolean displayRunning;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ranks = new RankManager(this);
        ranks.load();
        display = new DisplayManager(this);
        input = new ChatInput(this);

        Bukkit.getPluginManager().registerEvents(new PlayerListener(this), this);
        Bukkit.getPluginManager().registerEvents(new GuiListener(), this);

        PluginCommand cmd = getCommand("rang");
        if (cmd != null) {
            RankCommand rc = new RankCommand(this);
            cmd.setExecutor(rc);
            cmd.setTabCompleter(rc);
        }

        warnConflicts();
        for (Player p : Bukkit.getOnlinePlayers()) ranks.remember(p);
        license = new LicenseLink(this);
        if (license.systemOn()) {
            getLogger().info("Key-System aktiv, Lizenz wird geprüft ...");
        }
        onLicenseChange();
        license.start();
        getLogger().info("WinterRanks geladen: " + ranks.all().size() + " Ränge.");
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu) p.closeInventory();
        }
        if (license != null) license.stop();
        if (display != null) display.shutdown();
        displayRunning = false;
    }

    /** Wird aufgerufen, wenn sich der Lizenzstatus ändert. Schaltet die Anzeige an oder aus. */
    public void onLicenseChange() {
        boolean run = active();
        if (run && !displayRunning) {
            display.start();
            display.refreshAll();
            displayRunning = true;
        } else if (!run && displayRunning) {
            display.shutdown();
            displayRunning = false;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu) p.closeInventory();
            }
        }
        if (!run && license.state() != LicenseLink.State.PENDING) {
            getLogger().warning("WinterRanks ist inaktiv. Lizenz: " + license.state().text);
        }
    }

    /** Darf das Plugin gerade arbeiten (Lizenz gültig oder Key-System aus)? */
    public boolean active() {
        return license == null || license.allowsRunning();
    }

    public LicenseLink license() {
        return license;
    }

    private void warnConflicts() {
        String[] conflicts = {"TAB", "EssentialsChat", "PrefiX", "NametagEdit", "ChatControl", "LPC"};
        for (String name : conflicts) {
            if (Bukkit.getPluginManager().getPlugin(name) != null) {
                getLogger().warning(name + " ist installiert und kann mit WinterRanks kollidieren (Chat, Tab oder Nametag). Am besten entfernen.");
            }
        }
    }

    public void reloadAll() {
        reloadConfig();
        ranks.load();
        if (active()) {
            display.start();
            display.resetDisabled();
            display.refreshAll();
        }
    }

    public void saveAndRefresh() {
        ranks.saveRanks();
        if (active()) display.refreshAll();
    }

    public void msg(CommandSender to, String text) {
        to.sendMessage(Colors.color(getConfig().getString("messages.prefix", "&b❄ &8┃ &7") + text));
    }

    public void sendColorHelp(CommandSender s) {
        msg(s, "&b&lFarb-Hilfe");
        String[] lines = {
                "&0&\u200b0 &1&\u200b1 &2&\u200b2 &3&\u200b3 &4&\u200b4 &5&\u200b5 &6&\u200b6 &7&\u200b7",
                "&8&\u200b8 &9&\u200b9 &a&\u200ba &b&\u200bb &c&\u200bc &d&\u200bd &e&\u200be &f&\u200bf",
                "&l&\u200bl fett&r  &o&\u200bo kursiv&r  &n&\u200bn unterstrichen&r  &m&\u200bm durch&r  &\u200br reset",
                "",
                "&7Hex-Farbe: &f&\u200b#FF8800Text &8» &#FF8800Text",
                "&7Verlauf: &f<\u200bgradient:#F42020:#00D48A>Text</gradient>",
                "&8» &r<gradient:#F42020:#00D48A>&lWinterferienRP</gradient>",
                "&7Mehr Farben: &f<\u200bgradient:#F42020:#C021AA:#0090FF>Text</gradient>",
                "&7Auch fertige Codes aus Gradient-Generatoren",
                "&7(&f&\u200b#F42020s&\u200b#F1173Bo...&7) funktionieren.",
                "",
                "&7Testen: &f/rang preview <Text>"
        };
        for (String l : lines) s.sendMessage(Colors.color("&8 ") + Colors.color(l));
    }

    public RankManager ranks() {
        return ranks;
    }

    public DisplayManager display() {
        return display;
    }

    public ChatInput input() {
        return input;
    }
}
