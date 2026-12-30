package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import jakarta.mail.BodyPart;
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
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Turns an email that a mail service hands in into a new ticket or an answer. */
@Component
class Incoming {

    /** @param to every address it was sent to; @param headers by name, as they were in the mail; @param files names only, for mail that is handed in without them */
    record Mail(String from, String fromName, List<String> to, String subject, String text, String html, Map<String, String> headers, List<String> files) {}
    /** @param result "new", "answer", "known" or "ignored" */
    record Outcome(String result, UUID ticket, String reason) {}

    private static final int DEEPEST = 10;

    private final DSLContext db;
    private final Tickets tickets;
    private final Settings settings;
    private final Addresses addresses;
    private final Problems problems;
    private final Keeping keeping;

    Incoming(DSLContext db, Tickets tickets, Settings settings, Addresses addresses, Problems problems, Keeping keeping) {
        this.db = db;
        this.tickets = tickets;
        this.settings = settings;
        this.addresses = addresses;
        this.problems = problems;
        this.keeping = keeping;
    }

    /** A whole mail, with its files. */
    Outcome receive(byte[] raw) {
        var mail = parse(raw);
        var files = mail.files().isEmpty() ? List.<com.modulyard.platform.IncomingMail.File>of() : com.modulyard.platform.IncomingMail.parse(raw).files();
        // What is no file of its own, such as the logo below a name, is not worth a word.
        var outcome = receive(new Mail(mail.from(), mail.fromName(), mail.to(), mail.subject(), mail.text(), mail.html(), mail.headers(), List.of()));
        if (List.of("new", "answer").contains(outcome.result())) keeping.keep(outcome.ticket(), files);
        return outcome;
    }

    Outcome receive(Mail mail) {
        var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        if (mail.headers() != null) mail.headers().forEach((name, value) -> { if (value != null) headers.put(name, value.strip()); });
        var from = address(mail.from());
        if (from == null) throw Problem.invalidField("from", "Give the sender's email address.");
        var own = settings.get().address();
        if (own != null && (from.equals(own) || from.matches(java.util.regex.Pattern.quote(own.substring(0, own.indexOf('@'))) + "\\+.*@" + java.util.regex.Pattern.quote(own.substring(own.indexOf('@') + 1)))))
            return new Outcome("ignored", null, "This came from the help desk's own address.");

        if (problems.blocked(from)) return new Outcome("ignored", null, "This sender is on the list of blocked senders.");

        var id = headers.getOrDefault("Message-ID", "");
        id = id.isEmpty() ? null : id.substring(0, Math.min(id.length(), 500));
        if (id != null) {
            // The mail service may hand in the same mail twice, also at the same moment.
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended('helpdesk mail ' || ? || ' ' || ?, 0))", Actor.current().requireCompany().toString(), id);
            var known = db.fetchOne("SELECT ticket_id FROM helpdesk.message WHERE external_id = ?", id);
            if (known != null) return new Outcome("known", known.get(0, UUID.class), "This mail was handed in before.");
        }
        var name = mail.fromName() == null || mail.fromName().isBlank() ? null : mail.fromName().replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        var writer = new Tickets.Writer(name == null ? from : name.substring(0, Math.min(name.length(), 200)), from, id, automatic(headers, from));
        var text = answerOnly(mail.text() != null && !mail.text().isBlank() ? mail.text() : plain(mail.html() == null ? "" : mail.html())).replace("\u0000", "");

        var places = new ArrayList<>(mail.to() == null ? List.<String>of() : mail.to());
        for (var header : List.of("To", "Cc", "Delivered-To", "X-Original-To", "In-Reply-To", "References")) places.add(headers.getOrDefault(header, ""));
        places.removeAll(Collections.singleton(null));
        var ticket = addresses.find(String.join(" ", places)).orElse(null);
        if (ticket == null) ticket = problems.flood(from).orElse(null);
        boolean isNew = ticket == null;
        if (isNew) {
            ticket = tickets.open("EMAIL", mail.subject(), text, null, null, writer);
            if (!writer.automatic()) tickets.confirm(ticket);
        } else {
            tickets.said(ticket, text, writer);
        }
        if (mail.files() != null && !mail.files().isEmpty()) {
            var names = String.join(", ", mail.files().stream().limit(20).toList());
            tickets.systemNote(ticket, "This email had files that were not handed in with it: " + names.substring(0, Math.min(names.length(), 2000)) + ". Ask for them another way if you need them.");
        }
        return new Outcome(isNew ? "new" : "answer", ticket, null);
    }

    private static String address(String text) {
        if (text == null) return null;
        try {
            var found = InternetAddress.parseHeader(text, false);
            var address = found.length == 0 || found[0].getAddress() == null ? "" : found[0].getAddress().toLowerCase(Locale.ROOT);
            return address.matches("[^\\s@<>\",;:]+@[^\\s@<>\",;:]+\\.[^\\s@<>\",;:]+") && address.length() <= 254 ? address : null;
        } catch (MessagingException e) {
            return null;
        }
    }

    /** Written by a program, by the signs that RFC 3834 and common mail programs use. */
    static boolean automatic(Map<String, String> headers, String from) {
        var submitted = headers.getOrDefault("Auto-Submitted", "no").toLowerCase(Locale.ROOT);
        var precedence = headers.getOrDefault("Precedence", "").toLowerCase(Locale.ROOT);
        return !submitted.startsWith("no") || List.of("bulk", "list", "junk", "auto_reply").contains(precedence)
                || headers.containsKey("List-Id") || headers.containsKey("List-Unsubscribe") || headers.containsKey("X-Autoreply") || headers.containsKey("X-Autorespond")
                || headers.getOrDefault("Return-Path", "").replace(" ", "").equals("<>") || from.matches("(mailer-daemon|postmaster|no-?reply|do-?not-?reply)@.*");
    }

    /** Leaves out our own mail that the answer quotes. */
    static String answerOnly(String text) {
        var lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        int end = lines.length;
        for (int i = 0; i < lines.length; i++) if (lines[i].contains(Outgoing.CUT)) {
            end = i;
            // The line above it is the mail program's own, such as "On Monday Rima wrote:".
            while (end > 0 && (lines[end - 1].isBlank() || lines[end - 1].strip().matches(">+"))) end--;
            if (end > 0 && lines[end - 1].strip().endsWith(":")) {
                int back = 1;
                while (back <= 3 && back <= end && !lines[end - back].strip().startsWith("On ")) back++;
                if (back <= 3 && back <= end) end -= back;
            }
            break;
        }
        return String.join("\n", List.of(lines).subList(0, end)).strip();
    }

    /** Only words are kept from a page. They are shown as text, so nothing in it can run. */
    static String plain(String html) { return com.modulyard.platform.IncomingMail.plain(html); }

    static Mail parse(byte[] raw) {
        try {
            var message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
            var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
            for (var all = message.getAllHeaders(); all.hasMoreElements(); ) {
                var header = all.nextElement();
                headers.merge(header.getName(), MimeUtility.unfold(header.getValue()), (a, b) -> a + " " + b);
            }
            var texts = new String[2];
            var files = new ArrayList<String>();
            collect(message, texts, files, 0);
            var from = message.getFrom();
            var first = from != null && from.length > 0 && from[0] instanceof InternetAddress a ? a : null;
            return new Mail(first == null ? null : first.getAddress(), first == null ? null : first.getPersonal(), List.of(), message.getSubject(), texts[0], texts[1], headers, files);
        } catch (MessagingException | IOException | IllegalArgumentException e) {
            throw Problem.invalid("This is not an email that can be read.");
        }
    }

    private static void collect(Part part, String[] texts, List<String> files, int depth) throws MessagingException, IOException {
        if (depth > DEEPEST) return;
        if (part.getFileName() != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            var name = part.getFileName();
            files.add(name == null ? "a file without a name" : MimeUtility.decodeText(name).replaceAll("\\p{Cntrl}", ""));
        } else if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart parts) {
            for (int i = 0; i < parts.getCount(); i++) {
                BodyPart next = parts.getBodyPart(i);
                collect(next, texts, files, depth + 1);
            }
        } else if (part.isMimeType("text/plain") || part.isMimeType("text/html")) {
            int place = part.isMimeType("text/plain") ? 0 : 1;
            if (texts[place] == null && part.getContent() instanceof String text) texts[place] = text;
        }
    }
}
