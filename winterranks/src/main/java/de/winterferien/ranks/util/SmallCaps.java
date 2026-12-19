package de.winterferien.ranks.util;

/** Wandelt Text in kleine Grossbuchstaben um, z. B. "Prompter" zu "ᴘʀᴏᴍᴘᴛᴇʀ". */
public final class SmallCaps {

    private SmallCaps() {
    }

    private static final String FROM = "abcdefghijklmnopqrstuvwxyz";
    private static final String[] TO = {
            "ᴀ", "ʙ", "ᴄ", "ᴅ", "ᴇ", "ꜰ", "ɢ", "ʜ", "ɪ", "ᴊ", "ᴋ", "ʟ", "ᴍ",
            "ɴ", "ᴏ", "ᴘ", "ǫ", "ʀ", "ꜱ", "ᴛ", "ᴜ", "ᴠ", "ᴡ", "x", "ʏ", "ᴢ"
    };

    public static String convert(String in) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < in.length(); i++) {
            char c = in.charAt(i);
            // Farbcodes wie &a oder &#FFFFFF nicht anfassen
            if ((c == '&' || c == '\u00a7') && i + 1 < in.length()) {
                char n = in.charAt(i + 1);
                if (n == '#' && i + 8 <= in.length()) {
                    sb.append(in, i, i + 8);
                    i += 7;
                    continue;
                }
                sb.append(c).append(n);
                i++;
                continue;
            }
            int idx = FROM.indexOf(Character.toLowerCase(c));
            sb.append(idx >= 0 ? TO[idx] : String.valueOf(c));
        }
        return sb.toString();
    }
}
