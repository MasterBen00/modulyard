package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetHeaders;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What the mail provider tells us afterwards: mail that came back, was marked as spam, or was answered. */
@Component
class Results {

    /**
     * @param id the provider's own id for this event, so handing it in twice is harmless
     * @param messageId the Message-ID of our mail; without it the newest mail to the address is meant
     * @param kind BOUNCE, COMPLAINT or REPLY; @param permanent for a bounce: the address will never work
     */
    record One(String id, String messageId, String email, String kind, Boolean permanent, String detail) {}
    /** @param result "taken", "known" or "ignored" */
    record Outcome(String result, String reason) {}

    private static final int DEEPEST = 10, MOST_TEXT = 200_000;

    private final DSLContext db;
    private final Addresses addresses;
    private final Consents consents;
    private final Campaigns campaigns;

    Results(DSLContext db, Addresses addresses, Consents consents, Campaigns campaigns) {
        this.db = db;
        this.addresses = addresses;
        this.consents = consents;
        this.campaigns = campaigns;
    }

    Outcome take(One one) {
        if (one.kind() == null || !one.kind().matches("BOUNCE|COMPLAINT|REPLY")) throw Problem.invalidField("kind", "Use BOUNCE, COMPLAINT or REPLY.");
        var id = Texts.line(one.id());
        if (id == null) throw Problem.invalidField("id", "Send the id of this event, so it is never counted twice.");
        if (id.length() > 500) id = hash(id.getBytes(StandardCharsets.UTF_8));
        var email = Texts.email(one.email());
        UUID message = one.messageId() == null ? null : addresses.messageIn(one.messageId()).orElse(null);
        if (message == null && email == null) throw Problem.invalidField("email", "Send the address, or the Message-ID of our mail.");
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.result ' || ? || ' ' || ?, 0))", Actor.current().requireCompany().toString(), id);
        if (db.fetchOne("SELECT 1 FROM marketing.delivery_result WHERE external_id = ? LIMIT 1", id) != null) return new Outcome("known", "This was handed in before.");
        var sent = message != null ? db.fetchOne("SELECT id, email, campaign_id FROM marketing.message WHERE id = ?::uuid", message)
                : db.fetchOne("SELECT id, email, campaign_id FROM marketing.message WHERE email = ? AND claimed_at IS NOT NULL ORDER BY claimed_at DESC LIMIT 1", email);
        if (sent == null && (email == null || consents.of(List.of(email)).isEmpty())) return new Outcome("ignored", "No mail from here went to this address.");
        if (sent != null) {
            message = sent.get(0, UUID.class);
            email = sent.get(1, String.class);
        }
        boolean permanent = !Boolean.FALSE.equals(one.permanent());
        var detail = Texts.line(one.detail());
        db.execute("INSERT INTO marketing.delivery_result (company_id, message_id, email, kind, permanent, detail, external_id) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), message, email, one.kind(), one.kind().equals("BOUNCE") && permanent, detail == null ? null : detail.substring(0, Math.min(detail.length(), 500)), id);
        // The permission comes first everywhere, so two of these never wait for each other.
        switch (one.kind()) {
            case "BOUNCE" -> consents.bounced(email, permanent, message);
            case "COMPLAINT" -> consents.complained(email, message);
            default -> { }
        }
        if (message != null && !(one.kind().equals("BOUNCE") && !permanent)) {
            var column = switch (one.kind()) { case "BOUNCE" -> "bounced_at"; case "COMPLAINT" -> "complained_at"; default -> "replied_at"; };
            db.execute("UPDATE marketing.message SET " + column + " = coalesce(" + column + ", now()) WHERE id = ?::uuid", message);
        }
        if (one.kind().equals("BOUNCE") && permanent && sent != null) campaigns.watchBounces(sent.get(2, UUID.class));
        return new Outcome("taken", null);
    }

    // A mail exactly as it arrived in the mailbox for answers and reports

    /** Everybody can write to that mailbox, so only a mail that names one of ours with the right signature counts, and only for the address we sent that one to. */
    Outcome read(byte[] raw) {
        MimeMessage mail;
        var parts = new TreeMap<String, String>();
        var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        try {
            mail = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
            for (var all = mail.getAllHeaders(); all.hasMoreElements(); ) {
                var header = all.nextElement();
                headers.merge(header.getName(), MimeUtility.unfold(header.getValue()), (a, b) -> a + " " + b);
            }
            collect(mail, parts, 0);
        } catch (MessagingException | IOException | IllegalArgumentException e) {
            throw Problem.invalid("This is not an email that can be read.");
        }
        var id = headers.containsKey("Message-ID") ? headers.get("Message-ID") : hash(raw);
        var type = headers.getOrDefault("Content-Type", "").toLowerCase(Locale.ROOT);
        var spam = parts.get("message/feedback-report");
        var status = parts.get("message/delivery-status");
        if (type.startsWith("multipart/report") && (spam != null || status != null)) {
            var ours = addresses.messageIn(String.join("\n", parts.values()));
            if (ours.isEmpty()) return new Outcome("ignored", "This report names no mail from here.");
            var about = addresses.messageId(ours.get());
            if (spam != null) {
                var feedback = field(spam, "Feedback-Type");
                return feedback != null && !feedback.equalsIgnoreCase("abuse") && !feedback.equalsIgnoreCase("fraud") ? new Outcome("ignored", "This report is no complaint.") : take(new One(id, about, null, "COMPLAINT", null, null));
            }
            var action = field(status, "Action");
            if (action == null || !action.strip().equalsIgnoreCase("failed")) return new Outcome("ignored", "The mail server is still trying, or it arrived.");
            var code = field(status, "Status");
            var reason = field(status, "Diagnostic-Code");
            // 5.2.2 is a full mailbox, which may be empty again tomorrow. 5.7 is about our mail and not about the address.
            boolean permanent = code != null && code.strip().startsWith("5.") && !code.strip().matches("5\\.(2\\.2|7\\.\\d+)(\\D.*)?");
            return take(new One(id, about, null, "BOUNCE", permanent, reason == null ? code : reason));
        }
        var ours = addresses.messageIn(headers.getOrDefault("In-Reply-To", "") + " " + headers.getOrDefault("References", ""));
        if (ours.isEmpty()) return new Outcome("ignored", "This mail does not belong to a campaign.");
        if (automatic(headers)) return new Outcome("ignored", "A program wrote this, such as an out-of-office answer.");
        return take(new One(id, addresses.messageId(ours.get()), null, "REPLY", null, null));
    }

    /** By the signs of RFC 3834 and common mail programs. */
    private static boolean automatic(Map<String, String> headers) {
        return !headers.getOrDefault("Auto-Submitted", "no").toLowerCase(Locale.ROOT).startsWith("no") || headers.getOrDefault("Precedence", "").toLowerCase(Locale.ROOT).matches("bulk|list|junk|auto_reply")
                || headers.containsKey("X-Autoreply") || headers.containsKey("X-Autorespond") || headers.getOrDefault("Return-Path", "").replace(" ", "").equals("<>")
                || headers.getOrDefault("From", "").toLowerCase(Locale.ROOT).matches("(?s).*\\b(mailer-daemon|postmaster)@.*");
    }

    /** Keeps the text of each part by its type. */
    private static void collect(Part part, Map<String, String> found, int depth) throws MessagingException, IOException {
        if (depth > DEEPEST) return;
        if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart parts) {
            for (int i = 0; i < Math.min(parts.getCount(), 50); i++) collect(parts.getBodyPart(i), found, depth + 1);
            return;
        }
        var type = part.getContentType().split("[;\\s]")[0].toLowerCase(Locale.ROOT);
        found.merge(type, new String(part.getInputStream().readNBytes(MOST_TEXT), StandardCharsets.ISO_8859_1), (a, b) -> a + "\n" + b);
    }

    /** The first field with this name. A report has several groups of them, with an empty line in between. */
    private static String field(String text, String name) {
        for (var group : text.replace("\r\n", "\n").split("\n\n+")) {
            try {
                var value = new InternetHeaders(new ByteArrayInputStream((group.strip() + "\n\n").getBytes(StandardCharsets.ISO_8859_1))).getHeader(name, null);
                if (value != null) return MimeUtility.unfold(value).strip();
            } catch (MessagingException e) { /* Not a group of fields. */ }
        }
        return null;
    }

    private static String hash(byte[] content) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
