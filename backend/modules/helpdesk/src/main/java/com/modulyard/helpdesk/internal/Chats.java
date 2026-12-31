package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.TICKET;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Who sits at the chat, on both sides. The messages themselves are those of the ticket. */
@Component
class Chats {

    private final DSLContext db;

    Chats(DSLContext db) { this.db = db; }

    /** Somebody has the page with the live chats open. */
    boolean attended() { return db.fetchOne("SELECT 1 FROM helpdesk.chat_seat WHERE seen_at > now() - interval '45 seconds' LIMIT 1") != null; }

    /** The customer looks at the chat window at this moment, so an email would only repeat what they read. */
    boolean here(UUID ticket) { return db.fetchOne("SELECT 1 FROM helpdesk.chat WHERE ticket_id = ?::uuid AND seen_at > now() - interval '30 seconds' LIMIT 1", ticket) != null; }

    void seen(UUID ticket, boolean writing, String page) {
        db.execute("INSERT INTO helpdesk.chat (company_id, ticket_id, writing, page) VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, ticket_id) DO UPDATE SET writing = excluded.writing, seen_at = now()", Actor.current().requireCompany(), ticket, writing, page);
    }

    /** The first name of a colleague who is typing an answer, or null. */
    String typing(UUID ticket) {
        var row = db.fetchOne("SELECT u.name FROM helpdesk.presence p JOIN platform.app_user u ON u.id = p.user_id WHERE p.ticket_id = ?::uuid AND p.writing AND p.seen_at > now() - interval '25 seconds' ORDER BY p.seen_at DESC LIMIT 1", ticket);
        return row == null ? null : row.get(0, String.class).strip().split("\\s+")[0];
    }

    @RestController
    @RequestMapping("/api/m/helpdesk/chats")
    static class Web {

        /** @param here the customer still looks at the window; @param last what was said last, and by whom */
        record Chat(UUID id, String number, String name, String state, String person, boolean here, boolean writing, String page, String last, boolean waits, OffsetDateTime at) {}

        private final DSLContext db;
        private final Records records;

        Web(DSLContext db, Records records) {
            this.db = db;
            this.records = records;
        }

        /** Sent every few seconds by the page with the chats. It also says that this person takes chats. */
        @PostMapping
        @Transactional
        public List<Chat> all() {
            Actor.current().require(HelpdeskTypes.ANSWER);
            db.execute("INSERT INTO helpdesk.chat_seat (company_id, user_id) VALUES (?::uuid, ?::uuid) ON CONFLICT (company_id, user_id) DO UPDATE SET seen_at = now()", Actor.current().requireCompany(), Actor.current().userId());
            var mine = records.find(TICKET, new Records.Query(null, List.of(new Records.Filter("source", "is", "CHAT")), "-number", false, 0, 100)).rows().stream().filter(r -> !Set.of("SOLVED", "CLOSED", "MERGED").contains(r.text("state"))).collect(Collectors.toMap(r -> r.id(), r -> r));
            return db.resultQuery("""
                    SELECT t.id, t.number, coalesce(t.requester_name, t.requester_email), t.state, u.name, coalesce(c.seen_at > now() - interval '30 seconds', false), coalesce(c.writing AND c.seen_at > now() - interval '15 seconds', false), c.page, m.text, m.kind = 'CUSTOMER', m.created_at
                      FROM helpdesk.ticket t LEFT JOIN helpdesk.chat c ON c.ticket_id = t.id LEFT JOIN platform.app_user u ON u.id = t.assignee_id
                      JOIN LATERAL (SELECT text, kind, created_at FROM helpdesk.message m WHERE m.ticket_id = t.id AND m.kind <> 'NOTE' ORDER BY m.created_at DESC, m.id DESC LIMIT 1) m ON true
                     WHERE t.id = ANY(?::uuid[]) ORDER BY m.kind = 'CUSTOMER' DESC, m.created_at DESC""", (Object) mine.keySet().toArray(UUID[]::new))
                    .fetch(r -> new Chat(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, String.class), r.get(8, String.class), r.get(9, Boolean.class), r.get(10, OffsetDateTime.class)));
        }

        /** Leaves the chat at once instead of after a while. */
        @DeleteMapping
        @Transactional
        public void leave() { db.execute("DELETE FROM helpdesk.chat_seat WHERE user_id = ?::uuid", Actor.current().userId()); }
    }
}
