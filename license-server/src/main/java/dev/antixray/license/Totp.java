package dev.antixray.license;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;

/**
 * Zeitbasierte Einmalcodes (TOTP, RFC 6238) – kompatibel mit Google Authenticator,
 * Authy & Co. 30-Sekunden-Schritte, 6 Stellen, HMAC-SHA1.
 */
final class Totp {
    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RNG = new SecureRandom();

    private Totp() {}

    /** Neues Geheimnis (20 Byte) als Base32-String. */
    static String newSecret() {
        byte[] b = new byte[20];
        RNG.nextBytes(b);
        return base32Encode(b);
    }

    /** Prüft einen Code gegen das Geheimnis, mit ±1 Zeitschritt Toleranz. */
    static boolean verify(String base32Secret, String code) {
        if (base32Secret == null || base32Secret.isEmpty() || code == null) return false;
        code = code.replaceAll("\\s", "");
        if (!code.matches("\\d{6}")) return false;
        byte[] key;
        try { key = base32Decode(base32Secret); } catch (RuntimeException e) { return false; }
        long t = System.currentTimeMillis() / 1000L / 30L;
        for (long w = -1; w <= 1; w++) {
            if (codeAt(key, t + w).equals(code)) return true;
        }
        return false;
    }

    /** otpauth-URL für QR-Code / manuelle Einrichtung. */
    static String otpauthUrl(String issuer, String account, String secret) {
        String iss = urlEnc(issuer), acc = urlEnc(account);
        return "otpauth://totp/" + iss + ":" + acc + "?secret=" + secret
                + "&issuer=" + iss + "&algorithm=SHA1&digits=6&period=30";
    }

    private static String codeAt(byte[] key, long counter) {
        byte[] data = new byte[8];
        for (int i = 7; i >= 0; i--) { data[i] = (byte) (counter & 0xff); counter >>= 8; }
        byte[] hash;
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            hash = mac.doFinal(data);
        } catch (Exception e) {
            return "";
        }
        int off = hash[hash.length - 1] & 0x0f;
        int bin = ((hash[off] & 0x7f) << 24) | ((hash[off + 1] & 0xff) << 16)
                | ((hash[off + 2] & 0xff) << 8) | (hash[off + 3] & 0xff);
        return String.format("%06d", bin % 1_000_000);
    }

    static String base32Encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                sb.append(B32.charAt((buffer >> bits) & 0x1f));
            }
        }
        if (bits > 0) sb.append(B32.charAt((buffer << (5 - bits)) & 0x1f));
        return sb.toString();
    }

    static byte[] base32Decode(String s) {
        s = s.trim().replaceAll("[\\s=]", "").toUpperCase();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char c : s.toCharArray()) {
            int v = B32.indexOf(c);
            if (v < 0) throw new IllegalArgumentException("Ungültiges Base32-Zeichen");
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    private static String urlEnc(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
}
