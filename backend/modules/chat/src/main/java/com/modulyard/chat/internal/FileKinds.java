package com.modulyard.chat.internal;

import com.modulyard.platform.Problem;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** Which files can be sent, and how each is shown. The type a browser is told comes from here, never from whoever sent the file. */
final class FileKinds {

    private static final String OFFICE = "application/vnd.openxmlformats-officedocument.";
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("pdf", "application/pdf"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"), Map.entry("txt", "text/plain"), Map.entry("md", "text/plain"), Map.entry("csv", "text/csv"),
            Map.entry("docx", OFFICE + "wordprocessingml.document"), Map.entry("xlsx", OFFICE + "spreadsheetml.sheet"), Map.entry("pptx", OFFICE + "presentationml.presentation"),
            Map.entry("doc", "application/msword"), Map.entry("xls", "application/vnd.ms-excel"), Map.entry("ppt", "application/vnd.ms-powerpoint"), Map.entry("zip", "application/zip"),
            Map.entry("webm", "audio/webm"), Map.entry("ogg", "audio/ogg"), Map.entry("m4a", "audio/mp4"), Map.entry("mp3", "audio/mpeg"), Map.entry("wav", "audio/wav"), Map.entry("mp4", "video/mp4"));

    private FileKinds() {}

    record Checked(String name, String type, String look, byte[] content) {}

    static Checked check(String given, byte[] content) {
        var name = String.valueOf(given).replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        var ending = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        var type = TYPES.get(ending);
        if (type == null) throw Problem.invalidField("file", "This kind of file is not accepted.");
        if (name.length() > 200) throw Problem.invalidField("file", "Use a file name of at most 200 characters.");
        if (content.length == 0) throw Problem.invalidField("file", "This file is empty.");
        if (!looksRight(ending, content)) throw Problem.invalidField("file", "The contents do not match the file name ending ." + ending + ".");
        return new Checked(name, type, type.startsWith("image/") ? "IMAGE" : type.startsWith("audio/") ? "VOICE" : ending.equals("pdf") ? "PDF" : "FILE", content);
    }

    /** Checks the first bytes, so a program cannot pretend to be a picture. */
    private static boolean looksRight(String ending, byte[] c) {
        return switch (ending) {
            case "pdf" -> starts(c, 0, "%PDF-");
            case "png" -> starts(c, 0, "\u0089PNG");
            case "jpg", "jpeg" -> starts(c, 0, "\u00ff\u00d8\u00ff");
            case "gif" -> starts(c, 0, "GIF8");
            case "webp" -> starts(c, 0, "RIFF") && starts(c, 8, "WEBP");
            case "wav" -> starts(c, 0, "RIFF") && starts(c, 8, "WAVE");
            case "webm" -> starts(c, 0, "\u001a\u0045\u00df\u00a3");
            case "ogg" -> starts(c, 0, "OggS");
            case "m4a", "mp4" -> starts(c, 4, "ftyp");
            case "mp3" -> starts(c, 0, "ID3") || c.length > 1 && (c[0] & 0xff) == 0xff && (c[1] & 0xe0) == 0xe0;
            case "docx", "xlsx", "pptx", "zip" -> starts(c, 0, "PK");
            case "doc", "xls", "ppt" -> starts(c, 0, "\u00d0\u00cf\u0011\u00e0");
            default -> {
                for (int i = 0; i < Math.min(c.length, 8000); i++) if (c[i] == 0) yield false;
                yield true;
            }
        };
    }

    private static boolean starts(byte[] content, int at, String wanted) {
        var bytes = wanted.getBytes(StandardCharsets.ISO_8859_1);
        return content.length >= at + bytes.length && Arrays.equals(content, at, at + bytes.length, bytes, 0, bytes.length);
    }
}
