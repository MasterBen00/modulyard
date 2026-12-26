package com.modulyard.chat.internal;

import com.modulyard.chat.internal.Signals.Kind;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends and changes messages. Each one gets the next number of its chat while the chat is locked, and the lock is held until it is saved. So nobody can
 * see number 8 before number 7 is there, and everybody has the same order.
 */
@Component
class Writing {

    private static final int LONGEST = 10_000;
    private static final int MOST_FILES = 10;
    private static final int MOST_LINKS = 5;
    private static final int MOST_REACTIONS = 20;

    record Link(String type, UUID id) {}
    /** @param clientId made by the browser for this message, and the same when it tries again; @param everyone tell all people of the chat */
    record New(UUID clientId, String text, UUID replyTo, List<UUID> files, List<UUID> mentions, boolean everyone, List<Link> links) {}
    record Change(String text, List<UUID> mentions, boolean everyone) {}
    record Row(UUID id, UUID channel, long seq, UUID person, UUID root) {}

    private final DSLContext db;
    private final Channels channels;
    private final Reading reading;
    private final ChatFiles files;
    private final Alerts alerts;
    private final Signals signals;
    private final Records records;
    private final Throttle throttle;

    Writing(DSLContext db, Channels channels, Reading reading, ChatFiles files, Alerts alerts, Signals signals, Records records, Throttle throttle) {
        this.db = db;
        this.channels = channels;
        this.reading = reading;
        this.files = files;
        this.alerts = alerts;
        this.signals = signals;
        this.records = records;
        this.throttle = throttle;
    }

    private static UUID me() { return Actor.current().userId(); }

    private static <T> List<T> list(Collection<T> given) { return given == null ? List.of() : given.stream().filter(x -> x != null).distinct().toList(); }

    @Transactional
    public Reading.View send(UUID channel, New wish) {
        throttle.use("chat message", ChatTypes.person().userId().toString(), 1000);
        if (wish.clientId() == null) throw Problem.invalid("This message has no number of its own. Reload the page and try again.");
        var text = wish.text() == null ? "" : wish.text().strip();
        var attached = list(wish.files());
        var links = list(wish.links());
        if (text.isEmpty() && attached.isEmpty() && links.isEmpty()) throw Problem.invalidField("text", "Write a message first.");
        if (text.length() > LONGEST) throw Problem.invalidField("text", "Use at most 10,000 characters.");
        if (attached.size() > MOST_FILES) throw Problem.invalidField("files", "Send at most " + MOST_FILES + " files at once.");
        if (links.size() > MOST_LINKS) throw Problem.invalidField("links", "Share at most " + MOST_LINKS + " records at once.");
        var place = channels.place(channel, true);
        // Looked for behind the lock, so the same message sent twice at one moment is also found.
        var sent = db.fetchOne("SELECT id FROM chat.message WHERE user_id = ?::uuid AND client_id = ?::uuid AND channel_id = ?::uuid", me(), wish.clientId(), channel);
        if (sent != null) return reading.one(sent.get(0, UUID.class));
        if (!place.mayWrite(wish.replyTo() != null)) throw Problem.notAllowed(refusal(place));
        var root = wish.replyTo() == null ? null : db.fetchOne("SELECT id, reply_to, deleted_at FROM chat.message WHERE id = ?::uuid AND channel_id = ?::uuid", wish.replyTo(), channel);
        if (wish.replyTo() != null && (root == null || root.get(1) != null)) throw Problem.invalid("The message you answer is not here any more.");
        // Sharing needs the right to see the record. Seeing the card later needs it again, from each reader.
        for (var link : links) records.get(link.type(), link.id());

        var next = db.fetchSingle("UPDATE chat.channel SET last_seq = last_seq + 1, last_change = last_change + 1, last_at = now() WHERE id = ?::uuid RETURNING last_seq, last_change", channel);
        long seq = next.get(0, Long.class), change = next.get(1, Long.class);
        var id = db.fetchSingle("INSERT INTO chat.message (company_id, channel_id, seq, change, user_id, client_id, text, reply_to) VALUES (platform.current_company(), ?::uuid, ?, ?, ?::uuid, ?::uuid, ?, ?::uuid) RETURNING id",
                channel, seq, change, me(), wish.clientId(), text, wish.replyTo()).get(0, UUID.class);
        files.attach(channel, id, attached);
        for (var link : links) link(channel, id, link, null);
        var row = new Row(id, channel, seq, me(), wish.replyTo());
        if (row.root() == null) db.execute("UPDATE chat.member SET read_seq = ? WHERE channel_id = ?::uuid AND user_id = ?::uuid", seq, channel, me());
        else {
            db.execute("UPDATE chat.message SET reply_count = reply_count + 1, last_reply_seq = ?, last_reply_at = now(), change = ? WHERE id = ?::uuid", seq, change, row.root());
            // Whoever wrote the first message hears about answers, unless they stopped following.
            db.execute("INSERT INTO chat.thread_reader (company_id, channel_id, root_id, user_id) SELECT company_id, channel_id, id, user_id FROM chat.message WHERE id = ?::uuid AND bot_id IS NULL ON CONFLICT DO NOTHING", row.root());
            follow(row, me(), seq);
        }
        mention(row, list(wish.mentions()), wish.everyone());
        alerts.plan(channel, id, row.root(), seq, false);
        signals.channel(Kind.MESSAGES, channel);
        return reading.one(id);
    }

    private static String refusal(Channels.Place place) {
        return place.archived() ? "This chat is archived, so nobody can write in it." : !place.member() ? "Join this channel to write in it." : "Only managers start messages in an announcement channel. You can answer in a thread.";
    }

    void link(UUID channel, UUID message, Link link, String made) {
        db.execute("INSERT INTO chat.record_link (company_id, channel_id, message_id, record_type, record_id, made, user_id) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?::uuid, ?, ?::uuid)", channel, message, link.type(), link.id(), made, me());
    }

    private void follow(Row message, UUID person, long readTo) {
        db.execute("INSERT INTO chat.thread_reader (company_id, channel_id, root_id, user_id, read_seq) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT (company_id, root_id, user_id) DO UPDATE SET following = true, read_seq = greatest(thread_reader.read_seq, excluded.read_seq)",
                message.channel(), message.root(), person, readTo);
    }

    /** Only people who can read the message can be mentioned in it. Others are left out without a word, as nothing would reach them. */
    private void mention(Row message, List<UUID> people, boolean everyone) {
        if (people.isEmpty() && !everyone) return;
        var told = db.fetch("""
                INSERT INTO chat.mention (company_id, channel_id, message_id, user_id, seq, in_thread)
                SELECT platform.current_company(), ?::uuid, ?::uuid, p.id, ?, ? FROM (SELECT unnest(?::uuid[]) AS id UNION SELECT m.user_id FROM chat.member m WHERE ? AND m.channel_id = ?::uuid AND m.left_at IS NULL) p
                 WHERE p.id <> ?::uuid AND chat.may_read(?::uuid, p.id) ON CONFLICT DO NOTHING RETURNING user_id""",
                message.channel(), message.id(), message.seq(), message.root() != null, people.toArray(UUID[]::new), everyone, message.channel(), me(), message.channel()).getValues(0, UUID.class);
        if (message.root() != null) told.forEach(p -> follow(message, p, 0));
    }

    // Changing

    /** The message and its locked chat. */
    Row mine(UUID message) {
        var row = row(message);
        if (!me().equals(row.person())) throw Problem.notAllowed("You can only change your own messages.");
        return row;
    }

    Row row(UUID message) {
        ChatTypes.person();
        var channel = db.fetchOne("SELECT channel_id FROM chat.message WHERE id = ?::uuid", message);
        if (channel == null) throw Problem.notFound();
        var place = channels.place(channel.get(0, UUID.class), true);
        if (place.archived()) throw Problem.invalid("This chat is archived, so nothing in it can be changed.");
        if (!place.member()) throw Problem.notAllowed("Join this channel first.");
        var row = db.resultQuery("SELECT id, channel_id, seq, CASE WHEN bot_id IS NULL THEN user_id END, reply_to FROM chat.message WHERE id = ?::uuid AND deleted_at IS NULL", message)
                .fetchOne(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, Long.class), r.get(3, UUID.class), r.get(4, UUID.class)));
        if (row == null) throw Problem.conflict("This message was deleted.");
        return row;
    }

    /** Gives the message a new change number, so every browser asks for it again. */
    void changed(Row message) {
        db.execute("WITH n AS (UPDATE chat.channel SET last_change = last_change + 1 WHERE id = ?::uuid RETURNING last_change) UPDATE chat.message SET change = n.last_change FROM n WHERE id = ?::uuid", message.channel(), message.id());
        signals.channel(Kind.MESSAGES, message.channel());
    }

    @Transactional
    public Reading.View change(UUID id, Change next) {
        var message = mine(id);
        var text = next.text() == null ? "" : next.text().strip();
        if (text.length() > LONGEST) throw Problem.invalidField("text", "Use at most 10,000 characters.");
        if (text.isEmpty() && db.fetchOne("SELECT 1 FROM chat.file WHERE message_id = ?::uuid UNION ALL SELECT 1 FROM chat.record_link WHERE message_id = ?::uuid LIMIT 1", id, id) == null) throw Problem.invalidField("text", "Write something, or delete the message.");
        if (db.execute("UPDATE chat.message SET text = ?, edited_at = now() WHERE id = ?::uuid AND text <> ?", text, id, text) == 0) return reading.one(id);
        mention(message, list(next.mentions()), next.everyone());
        alerts.plan(message.channel(), id, message.root(), message.seq(), true);
        changed(message);
        return reading.one(id);
    }

    /** The place stays, so an answer to it still makes sense. What it said is really gone. */
    @Transactional
    public void delete(UUID id) {
        var message = mine(id);
        files.removeOf(id);
        for (var table : List.of("reaction", "mention", "record_link", "poll")) db.execute("DELETE FROM chat." + table + " WHERE message_id = ?::uuid", id);
        db.execute("UPDATE chat.message SET text = '', deleted_at = now(), pinned_at = NULL, pinned_by = NULL WHERE id = ?::uuid", id);
        changed(message);
    }

    @Transactional
    public void react(UUID id, String emoji, boolean on) {
        var message = row(id);
        if (emoji == null || emoji.length() > 16 || emoji.codePoints().noneMatch(Character::isExtendedPictographic) || emoji.codePoints().anyMatch(c -> Character.isLetterOrDigit(c) || Character.isWhitespace(c))) throw Problem.invalid("Choose a reaction from the list.");
        if (!on) {
            if (db.execute("DELETE FROM chat.reaction WHERE message_id = ?::uuid AND emoji = ? AND user_id = ?::uuid", id, emoji, me()) == 0) return;
        } else {
            if (db.fetchSingle("SELECT count(DISTINCT emoji)::int FROM chat.reaction WHERE message_id = ?::uuid AND emoji <> ?", id, emoji).get(0, Integer.class) >= MOST_REACTIONS) throw Problem.invalid("This message has enough different reactions.");
            if (db.execute("INSERT INTO chat.reaction (company_id, channel_id, message_id, user_id, emoji) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", message.channel(), id, me(), emoji) == 0) return;
        }
        changed(message);
    }

    @Transactional
    public void pin(UUID id, boolean on) {
        var message = row(id);
        var place = channels.place(message.channel(), false);
        if (place.kind().equals("ANNOUNCEMENT") && !place.mayManage()) throw Problem.notAllowed("Only managers pin messages in an announcement channel.");
        if (db.execute("UPDATE chat.message SET pinned_at = CASE WHEN ? THEN now() END, pinned_by = CASE WHEN ? THEN ?::uuid END WHERE id = ?::uuid AND (pinned_at IS NOT NULL) <> ?", on, on, me(), id, on) > 0) changed(message);
    }

    /** Only the person themselves sees what they saved, so nobody else is told. */
    @Transactional
    public void save(UUID id, boolean on) {
        ChatTypes.person();
        if (on) {
            if (db.execute("INSERT INTO chat.saved (company_id, user_id, channel_id, message_id) SELECT company_id, ?::uuid, channel_id, id FROM chat.message WHERE id = ?::uuid AND deleted_at IS NULL ON CONFLICT DO NOTHING", me(), id) == 0) reading.one(id);
        } else db.execute("DELETE FROM chat.saved WHERE message_id = ?::uuid", id);
        signals.person(Kind.LIST, me());
    }

    /** Remembers that a record was made from a message. Whether a reader can open it is up to their own rights. */
    void made(UUID id, String what, Link link) {
        var message = row(id);
        link(message.channel(), id, link, what);
        changed(message);
    }

    // Reading marks

    /** @param back also to an earlier message, to mark the rest as unread */
    @Transactional
    public void read(UUID channel, long seq, boolean back) {
        var place = channels.place(channel, false);
        if (db.execute("UPDATE chat.member SET read_seq = ? WHERE channel_id = ?::uuid AND user_id = ?::uuid AND left_at IS NULL AND (read_seq < ? OR (? AND read_seq <> ?))",
                Math.clamp(seq, 0, place.lastSeq()), channel, me(), Math.min(seq, place.lastSeq()), back, seq) > 0) signals.person(Kind.LIST, me());
    }

    @Transactional
    public void readThread(UUID root, long seq) {
        ChatTypes.person();
        if (db.execute("UPDATE chat.thread_reader SET read_seq = ? WHERE root_id = ?::uuid AND user_id = ?::uuid AND read_seq < ?", seq, root, me(), seq) > 0) signals.person(Kind.LIST, me());
    }

    @Transactional
    public void followThread(UUID root, boolean on) {
        ChatTypes.person();
        var message = db.fetchOne("SELECT channel_id, coalesce(last_reply_seq, 0) FROM chat.message WHERE id = ?::uuid AND reply_to IS NULL", root);
        if (message == null) throw Problem.notFound();
        db.execute("INSERT INTO chat.thread_reader (company_id, channel_id, root_id, user_id, read_seq, following) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, root_id, user_id) DO UPDATE SET following = excluded.following",
                message.get(0), root, me(), message.get(1), on);
        signals.person(Kind.LIST, me());
    }

    /** Passed on to those who are looking, and kept nowhere. */
    @Transactional
    public void typing(UUID channel, UUID thread) {
        throttle.use("chat typing", ChatTypes.person().userId().toString(), 1000);
        if (channels.place(channel, false).mayWrite(thread != null)) signals.typing(channel, thread);
    }
}
