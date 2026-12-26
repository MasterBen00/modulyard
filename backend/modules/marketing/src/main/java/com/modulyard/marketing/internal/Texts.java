package com.modulyard.marketing.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Cleans and checks what people type. */
final class Texts {

    private Texts() {}

    /** One line without control characters, or null when nothing is left. */
    static String line(String text) {
        if (text == null) return null;
        var plain = text.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        return plain.isEmpty() ? null : plain;
    }

    /** Keeps line ends. */
    static String lines(String text) {
        if (text == null) return null;
        var plain = text.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\n]]+", " ").strip();
        return plain.isEmpty() ? null : plain;
    }

    static boolean isEmail(String text) { return text.length() <= 254 && text.matches("[^\\s@<>\",;:\\p{Cntrl}]+@[^\\s@<>\",;:\\p{Cntrl}]+\\.[^\\s@<>\",;:\\p{Cntrl}]+"); }

    static String email(String text) {
        var found = line(text);
        return found == null ? null : found.toLowerCase(Locale.ROOT);
    }

    /** Only looks at how the address is written. The server never opens it, so nobody can use us to reach an internal address. */
    static boolean isWebAddress(String url) {
        if (url == null || url.length() > 2000 || !url.matches("(?i)https?://[!-~]+") || url.matches(".*[\"<>\\\\^`{}|].*")) return false;
        try {
            var uri = new URI(url);
            return uri.getHost() != null && uri.getRawUserInfo() == null && (uri.getHost().contains(".") || uri.getHost().equals("localhost"));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    static boolean isLink(String url) {
        return isWebAddress(url) || url != null && url.length() <= 2000 && url.matches("(?i)mailto:[^\\s@<>\",;:?&{}]+@[^\\s@<>\",;:?&{}]+\\.[^\\s@<>\",;:?&{}]+");
    }
}
