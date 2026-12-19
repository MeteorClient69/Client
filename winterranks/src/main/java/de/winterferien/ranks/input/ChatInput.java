package de.winterferien.ranks.input;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.util.Colors;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Fragt einen Text über den Chat ab. "abbrechen" bricht ab, "-" heisst leer.
 * Texte über 256 Zeichen: Teile mit "++" am Ende schicken, sie werden zusammengesetzt.
 */
public class ChatInput {

    private record Pending(Consumer<String> done, Runnable cancel, StringBuilder buffer) {
    }

    private final WinterRanks plugin;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    public ChatInput(WinterRanks plugin) {
        this.plugin = plugin;
    }

    public void ask(Player p, String question, String current, Consumer<String> done, Runnable cancel) {
        pending.put(p.getUniqueId(), new Pending(done, cancel, new StringBuilder()));
        p.closeInventory();
        p.sendMessage("");
        plugin.msg(p, "&b" + question);
        if (current != null) {
            String shown = current.isEmpty() ? "(leer)" : current;
            BaseComponent[] label = TextComponent.fromLegacyText(Colors.color("&7Aktuell: &f"));
            TextComponent value = new TextComponent(shown);
            value.setColor(net.md_5.bungee.api.ChatColor.WHITE);
            BaseComponent[] preview = TextComponent.fromLegacyText(Colors.color("  &8(&7Vorschau: &r" + current + "&8)"));
            p.spigot().sendMessage(join(label, new BaseComponent[]{value}, preview));

            if (!current.isEmpty() && current.length() <= 256) {
                TextComponent edit = new TextComponent(Colors.color("&a&l[Aktuellen Text zum Bearbeiten in den Chat holen]"));
                edit.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, current));
                edit.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text(Colors.color("&7Klicken, dann im Chat ändern und Enter drücken"))));
                p.spigot().sendMessage(edit);
            }
        }
        plugin.msg(p, "&7Schreib den Text in den Chat. &f- &7= leer, &cabbrechen &7= zurück.");
        plugin.msg(p, "&7Zu lang für den Chat? Schick ihn in Teilen und häng an jeden Teil ausser dem letzten &f++ &7an.");
    }

    /** Wird aus dem (asynchronen) Chat-Event aufgerufen. true = Nachricht war eine Eingabe. */
    public boolean handle(Player p, String message) {
        Pending pe = pending.get(p.getUniqueId());
        if (pe == null) return false;
        if (message.equalsIgnoreCase("abbrechen") || message.equalsIgnoreCase("cancel")) {
            pending.remove(p.getUniqueId());
            Bukkit.getScheduler().runTask(plugin, () -> {
                plugin.msg(p, "&cAbgebrochen.");
                if (pe.cancel() != null) pe.cancel().run();
            });
            return true;
        }
        if (message.endsWith("++")) {
            pe.buffer().append(message, 0, message.length() - 2);
            int len = pe.buffer().length();
            Bukkit.getScheduler().runTask(plugin, () ->
                    plugin.msg(p, "&7Teil gespeichert (&f" + len + " &7Zeichen). Schick den nächsten Teil."));
            return true;
        }
        pending.remove(p.getUniqueId());
        String full = pe.buffer() + message;
        String value = full.trim().equals("-") ? "" : full;
        Bukkit.getScheduler().runTask(plugin, () -> pe.done().accept(value));
        return true;
    }

    public void cancel(UUID uuid) {
        pending.remove(uuid);
    }

    private static BaseComponent[] join(BaseComponent[]... parts) {
        int n = 0;
        for (BaseComponent[] a : parts) n += a.length;
        BaseComponent[] out = new BaseComponent[n];
        int i = 0;
        for (BaseComponent[] a : parts) for (BaseComponent c : a) out[i++] = c;
        return out;
    }
}
