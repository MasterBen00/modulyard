package com.modulyard.platform;

import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * One email. Nothing in it is proven: anybody can write any sender.
 *
 * @param raw exactly as it arrived; @param from only the address, or null; @param files without pictures that belong to the text, such as logos
 */
public record IncomingMail(byte[] raw, String from, String fromName, String subject, Map<String, String> headers, List<File> files) {

    public record File(String name, byte[] content) {}

    private static final int DEEPEST = 10, MOST_FILES = 50;

    public static IncomingMail parse(byte[] raw) {
        try {
            var message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
            var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
            for (var all = message.getAllHeaders(); all.hasMoreElements(); ) {
                var header = all.nextElement();
                headers.merge(header.getName(), MimeUtility.unfold(header.getValue()), (a, b) -> a + " " + b);
            }
            var files = new ArrayList<File>();
            collect(message, files, 0);
            var from = message.getFrom();
            var first = from != null && from.length > 0 && from[0] instanceof InternetAddress a ? a : null;
            return new IncomingMail(raw, first == null ? null : line(first.getAddress(), 254), first == null ? null : line(first.getPersonal(), 200), line(message.getSubject(), 500), headers, files);
        } catch (MessagingException | IOException | IllegalArgumentException e) {
            throw Problem.invalid("This is not an email that can be read.");
        }
    }

    private static void collect(Part part, List<File> files, int depth) throws MessagingException, IOException {
        if (depth > DEEPEST || files.size() >= MOST_FILES) return;
        boolean attached = Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition());
        if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart parts) {
            for (int i = 0; i < parts.getCount(); i++) collect(parts.getBodyPart(i), files, depth + 1);
        } else if (attached || part.getFileName() != null && part.getHeader("Content-ID") == null) {
            var name = part.getFileName() == null ? "" : line(MimeUtility.decodeText(part.getFileName()), 200);
            try (var in = part.getInputStream()) { files.add(new File(name == null || name.isEmpty() ? "a file without a name" : name, in.readAllBytes())); }
        }
    }

    private static String line(String text, int most) {
        if (text == null) return null;
        var clean = text.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        return clean.length() > most ? clean.substring(0, most) : clean;
    }

    /** The words of the mail, or null. Read only when somebody needs them. */
    public String text() {
        try {
            var texts = new String[2];
            words(new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw)), texts, 0);
            var text = texts[0] != null && !texts[0].isBlank() ? texts[0].replace("\r\n", "\n").strip() : texts[1] == null ? "" : plain(texts[1]);
            return text.isEmpty() ? null : text.replace("\0", "");
        } catch (MessagingException | IOException | IllegalArgumentException e) {
            return null;
        }
    }

    /** Everybody it was sent to, in small letters. */
    public List<String> receivers() {
        var all = new ArrayList<String>();
        for (var name : List.of("To", "Cc", "Bcc")) {
            if (headers.get(name) == null) continue;
            try {
                for (var a : InternetAddress.parseHeader(headers.get(name), false)) if (a.getAddress() != null && a.getAddress().contains("@")) all.add(a.getAddress().toLowerCase(java.util.Locale.ROOT));
            } catch (MessagingException odd) {
                // One line that cannot be read does not hide the others.
            }
        }
        return all.stream().distinct().toList();
    }

    private static void words(Part part, String[] texts, int depth) throws MessagingException, IOException {
        if (depth > DEEPEST || part.getFileName() != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) return;
        if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart parts) for (int i = 0; i < parts.getCount(); i++) words(parts.getBodyPart(i), texts, depth + 1);
        else if (part.isMimeType("text/plain") || part.isMimeType("text/html")) {
            int place = part.isMimeType("text/plain") ? 0 : 1;
            if (texts[place] == null && part.getContent() instanceof String text) texts[place] = text;
        }
    }

    /** Only words are kept from a page. They are shown as text, so nothing in it can run. */
    public static String plain(String html) {
        var page = html.replaceAll("\\s+", " ");
        var text = new StringBuilder();
        int at = 0;
        for (int tag; (tag = page.indexOf('<', at)) >= 0; ) {
            text.append(page, at, tag);
            var name = page.substring(tag, Math.min(tag + 12, page.length())).toLowerCase(java.util.Locale.ROOT);
            var end = name.startsWith("<!--") ? "-->" : ">";
            for (var hidden : List.of("script", "style", "title")) if (name.startsWith("<" + hidden)) end = "</" + hidden;
            if (name.matches("(<br|</(p|div|tr|li|h[1-6]|blockquote))\\b.*")) text.append('\n');
            int next = page.indexOf(end, tag);
            if (next < 0) return tidy(text);
            at = next + (end.startsWith("</") ? 0 : end.length());
        }
        return tidy(text.append(page.substring(at)));
    }

    private static String tidy(CharSequence text) {
        return org.springframework.web.util.HtmlUtils.htmlUnescape(text.toString()).replace('\u00a0', ' ').replaceAll(" ?\n ?", "\n").replaceAll("\n{3,}", "\n\n").strip();
    }
}
