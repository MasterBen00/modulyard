package com.modulyard.documents.internal;

import com.modulyard.platform.Problem;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Which files are accepted, and how each kind is shown. */
final class Kinds {

    static final String OFFICE = "application/vnd.openxmlformats-officedocument.";
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("pdf", "application/pdf"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"), Map.entry("txt", "text/plain"), Map.entry("md", "text/plain"), Map.entry("csv", "text/csv"),
            // Sent as plain bytes, so no browser runs what is inside.
            Map.entry("html", "application/octet-stream"), Map.entry("htm", "application/octet-stream"), Map.entry("svg", "application/octet-stream"),
            Map.entry("docx", OFFICE + "wordprocessingml.document"), Map.entry("xlsx", OFFICE + "spreadsheetml.sheet"), Map.entry("pptx", OFFICE + "presentationml.presentation"),
            Map.entry("doc", "application/msword"), Map.entry("xls", "application/vnd.ms-excel"), Map.entry("ppt", "application/vnd.ms-powerpoint"), Map.entry("zip", "application/zip"));
    static final Set<String> IMAGES = Set.of("png", "jpg", "jpeg", "gif", "webp");
    static final Set<String> PLAIN = Set.of("txt", "md", "csv", "html", "htm");
    static final Set<String> NEW_OFFICE = Set.of("docx", "xlsx", "pptx");

    private Kinds() {}

    /** @param kind the ending of the file name in small letters */
    record Checked(String fileName, String kind, byte[] content) {}

    static Checked check(String given, byte[] content) {
        var name = String.valueOf(given).replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        var kind = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        if (!TYPES.containsKey(kind)) throw Problem.invalidField("file", "This kind of file is not accepted.");
        if (name.length() > 200) throw Problem.invalidField("file", "Use a file name of at most 200 characters.");
        if (content.length == 0) throw Problem.invalidField("file", "This file is empty.");
        if (!looksRight(kind, content)) throw Problem.invalidField("file", "The contents do not match the file name ending ." + kind + ".");
        return new Checked(name, kind, content);
    }

    static String contentType(String kind) { return TYPES.getOrDefault(kind, "application/octet-stream"); }
    /** Pictures whose words can be recognised. */
    static final Set<String> SCANS = Set.of("png", "jpg", "jpeg", "gif");

    static boolean hasText(String kind) { return kind.equals("pdf") || PLAIN.contains(kind) || NEW_OFFICE.contains(kind); }

    /** How the browser shows it: PDF, IMAGE, TEXT or NONE. Office files are shown as a PDF made from them. */
    static String look(String kind) {
        return kind.equals("pdf") || NEW_OFFICE.contains(kind) ? "PDF" : IMAGES.contains(kind) ? "IMAGE" : PLAIN.contains(kind) ? "TEXT" : "NONE";
    }

    /** Checks the first bytes, so a program cannot pretend to be a picture. */
    private static boolean looksRight(String kind, byte[] c) {
        return switch (kind) {
            case "pdf" -> starts(c, "%PDF-");
            case "png" -> starts(c, "\u0089PNG");
            case "jpg", "jpeg" -> starts(c, "\u00ff\u00d8\u00ff");
            case "gif" -> starts(c, "GIF8");
            case "webp" -> starts(c, "RIFF") && c.length > 12 && new String(c, 8, 4, StandardCharsets.ISO_8859_1).equals("WEBP");
            case "docx", "xlsx", "pptx", "zip" -> starts(c, "PK");
            case "doc", "xls", "ppt" -> starts(c, "\u00d0\u00cf\u0011\u00e0");
            default -> {
                if (starts(c, "\u00ff\u00fe") || starts(c, "\u00fe\u00ff")) yield true;
                for (int i = 0; i < Math.min(c.length, 8000); i++) if (c[i] == 0) yield false;
                yield true;
            }
        };
    }

    private static boolean starts(byte[] content, String prefix) {
        var wanted = prefix.getBytes(StandardCharsets.ISO_8859_1);
        return content.length >= wanted.length && Arrays.equals(content, 0, wanted.length, wanted, 0, wanted.length);
    }
}
