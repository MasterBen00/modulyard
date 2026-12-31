package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.IncomingMail;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What customers write on WhatsApp becomes a ticket, or an answer on the one they have. */
@Component
class WhatsAppTickets implements Connections.Receiver, Connections.Listener {

    private static final String FILE = "helpdesk file ";
    private static final Map<String, String> ENDINGS = Map.ofEntries(Map.entry("image/jpeg", "jpg"), Map.entry("image/png", "png"), Map.entry("image/webp", "webp"), Map.entry("application/pdf", "pdf"), Map.entry("text/plain", "txt"));
    private static final Map<String, String> SENT = Map.of("image", "a picture", "document", "a document", "audio", "a voice message", "video", "a video", "sticker", "a sticker", "contacts", "a contact");

    private final DSLContext db;
    private final Tickets tickets;
    private final Keeping keeping;
    private final ObjectProvider<Connections> connections;

    WhatsAppTickets(DSLContext db, Tickets tickets, Keeping keeping, ObjectProvider<Connections> connections) {
        this.db = db;
        this.tickets = tickets;
        this.keeping = keeping;
        this.connections = connections;
    }

    @Override public Connector.Kind kind() { return Connector.Kind.WHATSAPP; }

    @Override
    public void arrived(Connections.Arrived message) {
        if (!message.operation().equals("messages")) return;
        for (var one : (List<?>) message.data().get("messages")) take((Map<?, ?>) one);
        for (var one : (List<?>) message.data().get("failed")) {
            var failed = (Map<?, ?>) one;
            notSent(String.valueOf(failed.get("reference")), String.valueOf(failed.get("error")));
        }
    }

    private void take(Map<?, ?> m) {
        var id = "whatsapp " + m.get("id");
        var phone = String.valueOf(m.get("from"));
        // Two messages of one person can arrive at the same moment, and must not become two tickets.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('helpdesk whatsapp ' || ? || ' ' || ?, 0))", Actor.current().requireCompany().toString(), phone);
        if (db.fetchOne("SELECT 1 FROM helpdesk.message WHERE external_id = ? LIMIT 1", id) != null) return;
        var name = String.valueOf(m.get("name")).replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        var kind = String.valueOf(m.get("kind"));
        var text = String.valueOf(m.get("text")).replace("\0", "").strip();
        if (SENT.containsKey(kind)) text = ("(sent " + SENT.get(kind) + ") " + text).strip();
        if (text.isEmpty()) text = "(sent something that cannot be shown here)";
        var writer = new Tickets.Writer(name.isEmpty() ? phone : name.substring(0, Math.min(name.length(), 200)), null, id, false, phone);
        // The same talk goes on for three days after it was solved. After that it is a new question.
        var open = db.fetchOne("""
                SELECT id FROM helpdesk.ticket WHERE source = 'WHATSAPP' AND requester_phone = ? AND archived_at IS NULL
                   AND (state IN ('NEW', 'OPEN', 'WAITING') OR state IN ('SOLVED', 'CLOSED') AND updated_at > now() - interval '3 days') ORDER BY id DESC LIMIT 1""", phone);
        UUID ticket;
        if (open == null) {
            var line = text.replaceAll("\\s+", " ");
            ticket = tickets.open("WHATSAPP", line.length() > 80 ? line.substring(0, 80) + "…" : line, text, null, contact(phone), writer);
            tickets.confirm(ticket);
        } else {
            ticket = open.get(0, UUID.class);
            tickets.said(ticket, text, writer);
        }
        if (m.get("file") != null) connections.getObject().queue(Connector.Kind.WHATSAPP, "file", Map.of("id", String.valueOf(m.get("file"))), FILE + ticket + " " + name(m));
    }

    private static String name(Map<?, ?> m) {
        var given = String.valueOf(m.get("fileName")).replaceAll("[\\p{Cntrl}]", "").strip();
        if (!given.isEmpty()) return given.substring(Math.max(0, given.length() - 120));
        var type = String.valueOf(m.get("fileType")).replaceAll(";.*", "").strip();
        return m.get("kind") + " " + String.valueOf(m.get("file")).replaceAll("[^0-9A-Za-z]", "") + "." + ENDINGS.getOrDefault(type, type.replaceAll(".*/", "").replaceAll("[^a-z0-9]", ""));
    }

    /** Only when exactly one customer has this number, however it was written. */
    private UUID contact(String phone) {
        var digits = phone.replaceAll("\\D", "");
        var end = digits.substring(Math.max(0, digits.length() - 10));
        var found = db.fetch("""
                SELECT c.id FROM contacts.contact c WHERE c.archived_at IS NULL AND (right(regexp_replace(c.phone, '\\D', '', 'g'), 10) = ?
                    OR EXISTS (SELECT 1 FROM contacts.channel h WHERE h.parent_id = c.id AND h.kind = 'PHONE' AND right(regexp_replace(h.value, '\\D', '', 'g'), 10) = ?)) LIMIT 2""", end, end);
        return found.size() == 1 ? found.getFirst().get(0, UUID.class) : null;
    }

    @Override
    public void finished(Connections.Result result) {
        if (result.operation().equals("send") && result.error() != null) notSent(result.reference(), result.error());
        if (!result.operation().equals("file") || !result.reference().startsWith(FILE)) return;
        var ticket = UUID.fromString(result.reference().substring(FILE.length(), FILE.length() + 36));
        var name = result.reference().substring(FILE.length() + 37);
        if (result.error() != null) tickets.systemNote(ticket, "The file " + name + " could not be fetched from WhatsApp. " + result.error());
        else Actor.withModuleRights(() -> {
            keeping.keep(ticket, List.of(new IncomingMail.File(name, Base64.getDecoder().decode(String.valueOf(result.answer().get("content"))))));
            return null;
        });
    }

    private void notSent(String reference, String why) {
        if (!reference.matches(Outgoing.ANSWER + "[0-9a-f-]{36}")) return;
        var row = db.fetchOne("SELECT ticket_id FROM helpdesk.message WHERE id = ?::uuid", reference.substring(Outgoing.ANSWER.length()));
        if (row != null) tickets.systemNote(row.get(0, UUID.class), "The last answer did not reach the customer on WhatsApp. " + why);
    }
}
