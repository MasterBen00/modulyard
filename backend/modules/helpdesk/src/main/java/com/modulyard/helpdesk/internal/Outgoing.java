package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import java.util.HashMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The only place that writes to customers. It takes the text of a reply, and never reads messages itself, so a private note has no way out. */
@Component
class Outgoing {

    static final String CUT = "Please write your answer above this line.";
    private static final int AUTOMATIC_A_DAY = 3;

    /** @param phone the number on WhatsApp this customer wrote from, or null */
    private record Ticket(String number, String subject, String email, String phone) {
        String to() { return phone == null ? email : phone; }
    }

    private final DSLContext db;
    private final Jobs jobs;
    private final Settings settings;
    private final Addresses addresses;
    private final Company.Current companies;

    /** An answer in a live chat, for when the customer left before reading it. */
    record Missed(UUID ticket, UUID message) {}
    static final String MISSED = "helpdesk.chat_missed";
    private final Chats chats;
    private final Connections connections;

    Outgoing(Chats chats, Connections connections, DSLContext db, Jobs jobs, Settings settings, Addresses addresses, Company.Current companies) {
        this.chats = chats;
        this.connections = connections;
        this.db = db;
        this.jobs = jobs;
        this.settings = settings;
        this.addresses = addresses;
        this.companies = companies;
    }

    private Ticket ticket(UUID id) {
        return db.fetchSingle("SELECT number, subject, requester_email, CASE WHEN source = 'WHATSAPP' THEN requester_phone END FROM helpdesk.ticket WHERE id = ?::uuid", id).into(Ticket.class);
    }

    /** Saves the reply and sends it. @return the address it went to, or null when the ticket has none */
    String reply(UUID id, String text) {
        var ticket = ticket(id);
        if (chats.here(id)) {
            jobs.addAt(MISSED, new Missed(id, add(id, text, null, false)), java.time.OffsetDateTime.now().plusMinutes(2));
            return null;
        }
        var message = add(id, text, ticket.to(), false);
        if (ticket.to() != null) send(id, ticket, message, text, false);
        return ticket.to();
    }

    /**
     * Sends something nobody typed, unless this address already got a few today. Two programs that answer each other stop there.
     * @return whether it was sent
     */
    boolean automatic(UUID id, String text) {
        var ticket = ticket(id);
        if (ticket.to() == null) return false;
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('helpdesk automatic ' || ? || ' ' || lower(?), 0))", Actor.current().requireCompany().toString(), ticket.to());
        int sent = db.fetchSingle("SELECT count(*) FROM helpdesk.message WHERE automatic AND lower(sent_to) = lower(?) AND created_at > now() - interval '24 hours'", ticket.to()).get(0, Integer.class);
        if (sent >= AUTOMATIC_A_DAY) return false;
        send(id, ticket, add(id, text, ticket.to(), true), text, true);
        return true;
    }

    void missed(Missed m) {
        var row = db.fetchOne("SELECT m.text FROM helpdesk.message m LEFT JOIN helpdesk.chat c ON c.ticket_id = m.ticket_id WHERE m.id = ?::uuid AND m.sent_to IS NULL AND coalesce(c.seen_at < m.created_at, true)", m.message());
        var ticket = ticket(m.ticket());
        if (row == null || ticket.email() == null) return;
        db.execute("UPDATE helpdesk.message SET sent_to = ? WHERE id = ?::uuid", ticket.email(), m.message());
        send(m.ticket(), ticket, m.message(), row.get(0, String.class), false);
    }

    @Component
    static class MissedJob implements com.modulyard.platform.Jobs.Handler<Missed> {
        private final Outgoing outgoing;
        private final org.springframework.transaction.support.TransactionTemplate transaction;
        MissedJob(Outgoing outgoing, org.springframework.transaction.support.TransactionTemplate transaction) { this.outgoing = outgoing; this.transaction = transaction; }
        @Override public String kind() { return MISSED; }
        @Override public Class<Missed> payloadType() { return Missed.class; }
        @Override public void run(Missed m) { transaction.executeWithoutResult(s -> outgoing.missed(m)); }
    }

    private UUID add(UUID ticket, String text, String to, boolean automatic) {
        var user = automatic ? null : Actor.current().userId();
        return db.fetchSingle("""
                INSERT INTO helpdesk.message (company_id, ticket_id, kind, automatic, author_id, author_name, text, sent_to)
                VALUES (?::uuid, ?::uuid, 'REPLY', ?, ?::uuid, (SELECT name FROM platform.app_user WHERE id = ?::uuid), ?, ?) RETURNING id
                """, Actor.current().requireCompany(), ticket, automatic, user, user, text, to).get(0, UUID.class);
    }

    /** The name of an answer on WhatsApp at the outside service, with our own number of the message. */
    static final String ANSWER = "helpdesk answer ";

    private void send(UUID id, Ticket ticket, UUID message, String text, boolean automatic) {
        if (ticket.phone() != null) {
            if (connections.ready(Connector.Kind.WHATSAPP)) connections.queue(Connector.Kind.WHATSAPP, "send", java.util.Map.of("to", ticket.phone(), "text", text), ANSWER + message);
            else db.execute("INSERT INTO helpdesk.message (company_id, ticket_id, kind, automatic, text) VALUES (?::uuid, ?::uuid, 'NOTE', true, 'This answer was not sent, as WhatsApp is not connected. Connect it under Settings, Connections, or reach the customer by phone.')", Actor.current().requireCompany(), id);
            return;
        }
        var address = settings.get().address();
        var token = addresses.mailToken(id);
        var domain = address == null ? "help.invalid" : address.substring(address.indexOf('@') + 1);
        var headers = new HashMap<String, String>();
        // Mail programs repeat the Message-ID in their answer, so the ticket is found even when the reply address was changed.
        headers.put("Message-ID", "<" + message + "." + token + "@" + domain + ">");
        if (address != null) headers.put("Reply-To", address.replace("@", "+" + token + "@"));
        if (automatic) headers.put("Auto-Submitted", "auto-replied");
        var last = db.fetchOne("SELECT external_id FROM helpdesk.message WHERE ticket_id = ?::uuid AND kind = 'CUSTOMER' AND external_id LIKE '<%>' ORDER BY created_at DESC LIMIT 1", id);
        if (last != null && last.get(0, String.class).matches("<[!-~]{3,300}>")) {
            headers.put("In-Reply-To", last.get(0, String.class));
            headers.put("References", last.get(0, String.class));
        }
        var subject = ("Re: " + ticket.subject() + " [" + ticket.number() + "]").replaceAll("[\\s\\p{Cntrl}]+", " ");
        jobs.add(Email.KIND, new Email(ticket.email(), subject, (address == null ? "" : CUT + "\n\n") + text + "\n\n" + (address == null ? "Answer here: " : "See everything we wrote: ") + addresses.web(id) + "\n\n" + companies.get().name(), headers));
    }
}
