package de.winterferien.ranks.rank;

import de.winterferien.ranks.WinterRanks;
import de.winterferien.ranks.util.SmallCaps;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.logging.Level;

public class RankManager {

    private final WinterRanks plugin;
    private final Map<String, Rank> ranks = new LinkedHashMap<>();
    private final Map<UUID, String> players = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private File ranksFile;
    private File playersFile;

    public RankManager(WinterRanks plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ laden / speichern

    public void load() {
        ranks.clear();
        players.clear();
        names.clear();

        ranksFile = new File(plugin.getDataFolder(), "ranks.yml");
        if (!ranksFile.exists()) plugin.saveResource("ranks.yml", false);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(ranksFile);
        ConfigurationSection sec = y.getConfigurationSection("ranks");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(key);
                if (s == null) continue;
                Rank r = new Rank(key.toLowerCase(Locale.ROOT));
                r.setPrefix(s.getString("prefix", ""));
                r.setSuffix(s.getString("suffix", ""));
                r.setNameColor(s.getString("name-color", "&f"));
                r.setChatColor(s.getString("chat-color", "&f"));
                r.setWeight(s.getInt("weight", 1));
                r.setIcon(s.getString("icon", "PAPER"));
                r.setDefault(s.getBoolean("default", false));
                r.setChatColors(s.getBoolean("chat-colors", false));
                r.getPermissions().addAll(s.getStringList("permissions"));
                ranks.put(r.getId(), r);
            }
        }
        if (ranks.isEmpty()) {
            Rank r = new Rank("spieler");
            r.setPrefix("&7" + SmallCaps.convert("spieler") + " &8┃ ");
            r.setWeight(0);
            r.setDefault(true);
            ranks.put(r.getId(), r);
            saveRanks();
        }
        ensureDefault();

        playersFile = new File(plugin.getDataFolder(), "players.yml");
        if (!playersFile.exists()) plugin.saveResource("players.yml", false);
        YamlConfiguration py = YamlConfiguration.loadConfiguration(playersFile);
        ConfigurationSection ps = py.getConfigurationSection("players");
        if (ps != null) {
            for (String key : ps.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    String rank = ps.getString(key + ".rank");
                    String name = ps.getString(key + ".name", "");
                    if (rank != null) players.put(id, rank.toLowerCase(Locale.ROOT));
                    if (!name.isEmpty()) names.put(id, name);
                } catch (IllegalArgumentException ignored) {
                    plugin.getLogger().warning("Ungültige UUID in players.yml: " + key);
                }
            }
        }
    }

    public void saveRanks() {
        YamlConfiguration y = new YamlConfiguration();
        for (Rank r : ranks.values()) {
            String p = "ranks." + r.getId() + ".";
            y.set(p + "prefix", r.getPrefix());
            y.set(p + "suffix", r.getSuffix());
            y.set(p + "name-color", r.getNameColor());
            y.set(p + "chat-color", r.getChatColor());
            y.set(p + "weight", r.getWeight());
            y.set(p + "icon", r.getIcon());
            y.set(p + "default", r.isDefault());
            y.set(p + "chat-colors", r.isChatColors());
            y.set(p + "permissions", new ArrayList<>(r.getPermissions()));
        }
        try {
            y.save(ranksFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "ranks.yml konnte nicht gespeichert werden", e);
        }
    }

    public void savePlayers() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, String> e : players.entrySet()) {
            y.set("players." + e.getKey() + ".rank", e.getValue());
            y.set("players." + e.getKey() + ".name", names.getOrDefault(e.getKey(), ""));
        }
        try {
            y.save(playersFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "players.yml konnte nicht gespeichert werden", e);
        }
    }

    // ------------------------------------------------------------------ Ränge

    public Collection<Rank> all() {
        return ranks.values();
    }

    public List<Rank> sorted() {
        List<Rank> list = new ArrayList<>(ranks.values());
        list.sort(Comparator.comparingInt(Rank::getWeight).reversed().thenComparing(Rank::getId));
        return list;
    }

    public Rank get(String id) {
        return id == null ? null : ranks.get(id.toLowerCase(Locale.ROOT));
    }

    public Rank getDefault() {
        for (Rank r : ranks.values()) if (r.isDefault()) return r;
        return ranks.values().stream().min(Comparator.comparingInt(Rank::getWeight)).orElse(null);
    }

    public Rank create(String id) {
        String key = id.toLowerCase(Locale.ROOT);
        Rank r = new Rank(key);
        r.setPrefix("&7" + SmallCaps.convert(key) + " &8┃ ");
        r.setWeight(1);
        ranks.put(key, r);
        saveRanks();
        return r;
    }

    public void delete(Rank r) {
        ranks.remove(r.getId());
        players.values().removeIf(v -> v.equals(r.getId()));
        ensureDefault();
        saveRanks();
        savePlayers();
    }

    public void setDefault(Rank r) {
        for (Rank o : ranks.values()) o.setDefault(o == r);
        saveRanks();
    }

    private void ensureDefault() {
        if (ranks.isEmpty()) return;
        long count = ranks.values().stream().filter(Rank::isDefault).count();
        if (count == 1) return;
        Rank keep = ranks.values().stream().filter(Rank::isDefault).findFirst()
                .orElse(ranks.values().stream().min(Comparator.comparingInt(Rank::getWeight)).orElseThrow());
        for (Rank o : ranks.values()) o.setDefault(o == keep);
    }

    public static boolean validId(String id) {
        return id != null && id.matches("[a-zA-Z0-9_]{1,16}");
    }

    // ------------------------------------------------------------------ Spieler

    public Rank getRank(UUID uuid) {
        Rank r = get(players.get(uuid));
        return r != null ? r : getDefault();
    }

    public void setRank(UUID uuid, String name, Rank rank) {
        if (rank == null || rank.isDefault()) {
            players.remove(uuid);
        } else {
            players.put(uuid, rank.getId());
        }
        if (name != null) names.put(uuid, name);
        savePlayers();
    }

    public void remember(Player p) {
        String old = names.put(p.getUniqueId(), p.getName());
        if (players.containsKey(p.getUniqueId()) && !p.getName().equals(old)) savePlayers();
    }

    public int count(Rank r) {
        if (r.isDefault()) return -1;
        int n = 0;
        for (String v : players.values()) if (v.equals(r.getId())) n++;
        return n;
    }

    public List<String> members(Rank r) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<UUID, String> e : players.entrySet()) {
            if (e.getValue().equals(r.getId())) out.add(names.getOrDefault(e.getKey(), e.getKey().toString()));
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** Sucht einen Spieler nach Namen: online, dann bekannte Namen. */
    public UUID findByName(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        for (Map.Entry<UUID, String> e : names.entrySet()) {
            if (e.getValue().equalsIgnoreCase(name)) return e.getKey();
        }
        return null;
    }

    /** Alle Spieler mit eigenem Rang (UUID zu Rang-ID). */
    public Map<UUID, String> assignments() {
        return new LinkedHashMap<>(players);
    }

    public String nameOf(UUID uuid) {
        return names.getOrDefault(uuid, uuid.toString());
    }
}
