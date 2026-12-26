package com.modulyard.chat.internal;

import com.modulyard.chat.Chat;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Together;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Records next to messages. Each reader sees a record with their own rights, asked anew every time. */
@Component
class Cards {

    /** Helpdesk may not be there, so this module knows only the name. */
    private static final String TICKET = "helpdesk.ticket";
    private static final int MOST_LINES = 3;

    record Line(String title, String value) {}
    /** @param open false when this person may not see the record; then nothing else is told, not even its kind; @param made TASK, TICKET, NOTE or null; @param approval what this person was asked to approve about it */
    record Card(boolean open, String type, String typeTitle, UUID id, String name, boolean archived, String made, List<Line> lines, UUID approval) {}
    record About(List<Channels.Found> chats, List<Reading.Place> messages) {}
    record Make(String kind, String title, String text, String recordType, UUID recordId, UUID assignee, LocalDate dueOn) {}
    private record Link(String type, UUID id, String made) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final ObjectProvider<RecordType> types;
    private final Channels channels;
    private final Reading reading;
    private final Writing writing;
    private final Together together;
    private final Company.Current companies;
    private final com.modulyard.platform.Approvals approvals;

    Cards(DSLContext db, TransactionTemplate transaction, Records records, ObjectProvider<RecordType> types, Channels channels, Reading reading, Writing writing, Together together, Company.Current companies, com.modulyard.platform.Approvals approvals) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.types = types;
        this.channels = channels;
        this.reading = reading;
        this.writing = writing;
        this.together = together;
        this.companies = companies;
        this.approvals = approvals;
    }

    List<Card> ofMessage(UUID message) {
        ChatTypes.person();
        var links = transaction.execute(s -> {
            reading.one(message);
            return db.resultQuery("SELECT record_type, record_id, made FROM chat.record_link WHERE message_id = ?::uuid ORDER BY created_at, id", message).fetch(r -> new Link(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class)));
        });
        return links.stream().map(this::card).toList();
    }

    /** What a chat is about. */
    Card ofChannel(UUID channel) {
        var place = transaction.execute(s -> channels.place(channel, false));
        if (place.recordId() == null) throw Problem.notFound();
        return card(new Link(place.recordType(), place.recordId(), null));
    }

    private Card card(Link link) {
        try {
            var type = types.stream().filter(t -> t.key().equals(link.type())).findFirst().orElseThrow(Problem::notFound);
            var record = records.get(link.type(), link.id());
            var lines = new ArrayList<Line>();
            for (var field : records.fields(link.type())) {
                if (lines.size() == MOST_LINES) break;
                if (!field.inList() || field.name().equals(type.nameField()) || record.get(field.name()) == null) continue;
                var value = switch (field.kind()) {
                    case CHOICE -> field.choices().stream().filter(c -> c.value().equals(record.get(field.name()))).map(Field.Choice::title).findFirst().orElse(null);
                    case DATE -> companies.get().date(record.date(field.name()));
                    case LINK -> record.labels().get(field.name());
                    default -> null;
                };
                if (value != null) lines.add(new Line(field.title(), value));
            }
            return new Card(true, link.type(), type.title(), link.id(), String.valueOf(record.get(type.nameField())), record.archived(), link.made(), lines, approvals.mine(link.type(), link.id()).orElse(null));
        } catch (Problem hidden) {
            return new Card(false, null, null, null, null, false, null, List.of(), null);
        }
    }

    /** Chats and messages about a record, for its own page. */
    @Transactional(readOnly = true)
    public About about(String type, UUID id) {
        ChatTypes.person();
        records.get(type, id);
        return new About(channels.about(type, id), reading.about(type, id));
    }

    boolean ticketsExist() {
        return types.stream().anyMatch(t -> t.key().equals(TICKET)) && Actor.current().can(TICKET + ".create");
    }

    /**
     * Copies what somebody chose from a message to a place where others can work with it. From then on the rights of that place decide who reads the copy.
     */
    @Transactional
    public void make(UUID message, Make wish) {
        ChatTypes.person();
        reading.one(message);
        var title = wish.title() == null ? "" : wish.title().strip();
        if (title.isEmpty() || title.length() > 200) throw Problem.invalidField("title", "Enter a title of up to 200 characters.");
        var text = wish.text() == null ? "" : wish.text().strip();
        if (text.length() > 9_000) throw Problem.invalidField("text", "Use at most 9,000 characters.");
        boolean onRecord = wish.recordId() != null && wish.recordType() != null;
        var kind = wish.kind() == null ? "" : wish.kind();
        writing.made(message, kind, switch (kind) {
            case "TICKET" -> {
                if (!ticketsExist()) throw Problem.notAllowed("You cannot make tickets.");
                yield new Writing.Link(TICKET, records.create(TICKET, new HashMap<>(Map.of("subject", title, "description", text))));
            }
            case "NOTE" -> {
                if (!onRecord) yield new Writing.Link(Chat.NOTE, note(title, text, Actor.current().userId()));
                together.comment(wish.recordType(), wish.recordId(), text.isEmpty() ? title : title + "\n\n" + text, List.of());
                yield new Writing.Link(wish.recordType(), wish.recordId());
            }
            case "TASK" -> {
                if (onRecord) {
                    together.task(wish.recordType(), wish.recordId(), title, wish.assignee(), wish.dueOn());
                    yield new Writing.Link(wish.recordType(), wish.recordId());
                }
                // A task always belongs to a record. The note is owned by whoever does the task, so they can open it.
                var note = note(title, text, wish.assignee() == null ? Actor.current().userId() : wish.assignee());
                Actor.withModuleRights(() -> {
                    together.task(Chat.NOTE, note, title, wish.assignee(), wish.dueOn());
                    return null;
                });
                yield new Writing.Link(Chat.NOTE, note);
            }
            default -> throw Problem.invalidField("kind", "Choose what to make of it.");
        });
    }

    private UUID note(String title, String text, UUID owner) {
        var values = new HashMap<String, Object>(Map.of("name", title, "ownerId", owner));
        if (!text.isEmpty()) values.put("text", text);
        return Actor.withModuleRights(() -> records.make(Chat.NOTE, values));
    }
}
