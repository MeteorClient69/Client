package de.winterferien.ranks.rank;

import java.util.ArrayList;
import java.util.List;

public class Rank {

    private final String id;
    private String prefix = "";
    private String suffix = "";
    private String nameColor = "&f";
    private String chatColor = "&f";
    private int weight = 1;
    private String icon = "PAPER";
    private boolean isDefault = false;
    private boolean chatColors = false;
    private final List<String> permissions = new ArrayList<>();

    public Rank(String id) {
        this.id = id;
    }

    public String getId() { return id; }
    public String getPrefix() { return prefix; }
    public void setPrefix(String prefix) { this.prefix = prefix == null ? "" : prefix; }
    public String getSuffix() { return suffix; }
    public void setSuffix(String suffix) { this.suffix = suffix == null ? "" : suffix; }
    public String getNameColor() { return nameColor; }
    public void setNameColor(String nameColor) { this.nameColor = nameColor == null ? "" : nameColor; }
    public String getChatColor() { return chatColor; }
    public void setChatColor(String chatColor) { this.chatColor = chatColor == null ? "" : chatColor; }
    public int getWeight() { return weight; }
    public void setWeight(int weight) { this.weight = Math.max(0, Math.min(999, weight)); }
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
    public boolean isDefault() { return isDefault; }
    public void setDefault(boolean d) { this.isDefault = d; }
    public boolean isChatColors() { return chatColors; }
    public void setChatColors(boolean chatColors) { this.chatColors = chatColors; }
    public List<String> getPermissions() { return permissions; }
}
