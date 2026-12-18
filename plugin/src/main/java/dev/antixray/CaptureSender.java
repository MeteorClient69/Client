package dev.antixray;

import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Set;

/**
 * Ein CommandSender mit Admin-Rechten, der alle Nachrichten einsammelt statt sie
 * in die Konsole zu schreiben. So kann die Ausgabe eines Befehls ans Panel zurück.
 */
final class CaptureSender implements CommandSender {

    private final StringBuilder out = new StringBuilder();
    private final Spigot spigot = new Spigot() {
        @Override public void sendMessage(BaseComponent component) { append(component.toLegacyText()); }
        @Override public void sendMessage(BaseComponent... components) { append(BaseComponent.toLegacyText(components)); }
        @Override public void sendMessage(java.util.UUID sender, BaseComponent... components) { sendMessage(components); }
        @Override public void sendMessage(java.util.UUID sender, BaseComponent component) { sendMessage(component); }
    };

    private void append(String s) {
        String clean = org.bukkit.ChatColor.stripColor(s == null ? "" : s);
        if (!clean.isBlank() || out.isEmpty()) out.append(clean).append('\n');
    }

    String output() {
        return out.toString().strip();
    }

    @Override public void sendMessage(String message) { append(message); }
    @Override public void sendMessage(String... messages) { for (String m : messages) append(m); }
    @Override public void sendMessage(java.util.UUID sender, String message) { append(message); }
    @Override public void sendMessage(java.util.UUID sender, String... messages) { for (String m : messages) append(m); }

    @Override public Server getServer() { return Bukkit.getServer(); }
    @Override public String getName() { return "AntiXray-Panel"; }
    @Override public Spigot spigot() { return spigot; }

    // Rechte: wie Konsole / OP
    @Override public boolean isPermissionSet(String name) { return true; }
    @Override public boolean isPermissionSet(Permission perm) { return true; }
    @Override public boolean hasPermission(String name) { return true; }
    @Override public boolean hasPermission(Permission perm) { return true; }
    @Override public boolean isOp() { return true; }
    @Override public void setOp(boolean value) { }
    @Override public Set<PermissionAttachmentInfo> getEffectivePermissions() { return Set.of(); }

    @Override public PermissionAttachment addAttachment(Plugin plugin) { return null; }
    @Override public PermissionAttachment addAttachment(Plugin plugin, String name, boolean value) { return null; }
    @Override public PermissionAttachment addAttachment(Plugin plugin, int ticks) { return null; }
    @Override public PermissionAttachment addAttachment(Plugin plugin, String name, boolean value, int ticks) { return null; }
    @Override public void removeAttachment(PermissionAttachment attachment) { }
    @Override public void recalculatePermissions() { }
}
