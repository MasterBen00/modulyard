package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Shows messages. The database leaves out those of chats the person may not read, whatever is asked here. */
@Component
class Reading {

    static final int PAGE = 50;
    private static final int MOST_CHANGES = 200;
    private static final int MOST_ANSWERS = 500;
    private static final int MOST_FOUND = 60;

    record Reaction(String emoji, int count, boolean mine, List<String> people) {}
    record File(UUID id, String name, String look, long size, Integer seconds) {}
    record Person(UUID id, String name) {}
    /** @param people who chose it, empty when the votes are secret */
    record Option(UUID id, String text, int votes, boolean mine, List<String> people) {}
    /** @param voters how many people voted */
    record Poll(String kind, boolean many, boolean secret, boolean closed, int voters, List<Option> options) {}

    /** @param clientId only for the person's own messages; @param links how many records are shown with it */
    record View(UUID id, UUID channelId, long seq, UUID personId, String person, String text, OffsetDateTime at, boolean edited, boolean deleted, UUID replyTo, int replies, OffsetDateTime lastReplyAt,
            boolean pinned, boolean saved, UUID clientId, List<Reaction> reactions, List<File> files, List<Person> mentions, int links, Poll poll, boolean bot) {}

    /** @param change what the browser has now. It asks for everything after this number next time */
    record Page(List<View> messages, long change, boolean older, boolean newer) {}
    /** @param reset too much changed: load the chat again */
    record Changes(List<View> messages, long change, boolean reset) {}
    record Thread(View root, List<View> replies, boolean following, long readSeq) {}
    record Place(View message, String chat, String kind) {}
    record Search(String text, UUID channel, UUID person) {}
    record Hit(UUID id, UUID channelId, String chat, String kind, UUID replyTo, String person, OffsetDateTime at, String snippet, String file) {}
    record Shared(UUID id, UUID channelId, UUID messageId, String name, String look, long size, Integer seconds, String person, OffsetDateTime at) {}

    private static final String SELECT = """
            SELECT m.id, m.channel_id, m.seq, coalesce(m.bot_id, m.user_id), coalesce(b.name, u.name), m.text, m.created_at, m.edited_at IS NOT NULL, m.deleted_at IS NOT NULL, m.reply_to, m.reply_count, m.last_reply_at, m.pinned_at IS NOT NULL, m.client_id, m.change, m.bot_id IS NOT NULL
              FROM chat.message m JOIN platform.app_user u ON u.id = m.user_id LEFT JOIN chat.bot b ON b.id = m.bot_id WHERE\s""";

    private final DSLContext db;
    private final Channels channels;

    Reading(DSLContext db, Channels channels) {
        this.db = db;
        this.channels = channels;
    }

    private static UUID me() { return Actor.current().userId(); }

    private List<View> views(String where, Object... values) { return views(db.fetch(SELECT + where, values)); }

    /** Everything around the messages is read with one question each, however many messages there are. */
    private List<View> views(List<Record> rows) {
        if (rows.isEmpty()) return List.of();
        var ids = rows.stream().map(r -> r.get(0, UUID.class)).toArray(UUID[]::new);
        var reactions = by("""
                SELECT r.message_id, r.emoji, count(*)::int, bool_or(r.user_id = ?::uuid), (array_agg(u.name ORDER BY r.created_at))[1 : 20] FROM chat.reaction r JOIN platform.app_user u ON u.id = r.user_id
                 WHERE r.message_id = ANY(?::uuid[]) GROUP BY 1, 2 ORDER BY min(r.created_at)""", r -> new Reaction(r.get(1, String.class), r.get(2, Integer.class), r.get(3, Boolean.class), List.of(r.get(4, String[].class))), me(), ids);
        var files = by("SELECT message_id, id, name, look, size, seconds FROM chat.file WHERE message_id = ANY(?::uuid[]) ORDER BY created_at, id",
                r -> new File(r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Long.class), r.get(5, Integer.class)), (Object) ids);
        var mentions = by("SELECT t.message_id, u.id, u.name FROM chat.mention t JOIN platform.app_user u ON u.id = t.user_id WHERE t.message_id = ANY(?::uuid[]) ORDER BY u.name", r -> new Person(r.get(1, UUID.class), r.get(2, String.class)), (Object) ids);
        var links = by("SELECT message_id, count(*)::int FROM chat.record_link WHERE message_id = ANY(?::uuid[]) GROUP BY 1", r -> r.get(1, Integer.class), (Object) ids);
        var options = by("""
                SELECT o.message_id, o.id, o.text, count(v.user_id)::int, coalesce(bool_or(v.user_id = ?::uuid), false), CASE WHEN p.secret THEN '{}' ELSE coalesce((array_agg(u.name ORDER BY v.voted_at) FILTER (WHERE u.name IS NOT NULL))[1 : 20], '{}') END
                  FROM chat.poll_option o JOIN chat.poll p ON p.message_id = o.message_id LEFT JOIN chat.poll_vote v ON v.option_id = o.id LEFT JOIN platform.app_user u ON u.id = v.user_id
                 WHERE o.message_id = ANY(?::uuid[]) GROUP BY o.id, p.secret ORDER BY o.position""", r -> new Option(r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Boolean.class), List.of(r.get(5, String[].class))), me(), ids);
        var polls = by("SELECT p.message_id, p.kind, p.many, p.secret, p.closed_at IS NOT NULL, (SELECT count(DISTINCT v.user_id)::int FROM chat.poll_vote v WHERE v.message_id = p.message_id) FROM chat.poll p WHERE p.message_id = ANY(?::uuid[])",
                r -> new Poll(r.get(1, String.class), r.get(2, Boolean.class), r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, Integer.class), options.getOrDefault(r.get(0, UUID.class), List.of())), (Object) ids);
        var saved = db.fetch("SELECT message_id FROM chat.saved WHERE message_id = ANY(?::uuid[])", (Object) ids).intoSet(0, UUID.class);
        return rows.stream().map(r -> {
            var id = r.get(0, UUID.class);
            var person = r.get(3, UUID.class);
            return new View(id, r.get(1, UUID.class), r.get(2, Long.class), person, r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class), r.get(7, Boolean.class), r.get(8, Boolean.class), r.get(9, UUID.class),
                    r.get(10, Integer.class), r.get(11, OffsetDateTime.class), r.get(12, Boolean.class), saved.contains(id), person.equals(me()) ? r.get(13, UUID.class) : null,
                    reactions.getOrDefault(id, List.of()), files.getOrDefault(id, List.of()), mentions.getOrDefault(id, List.of()), links.getOrDefault(id, List.of(0)).getFirst(), polls.containsKey(id) ? polls.get(id).getFirst() : null, r.get(15, Boolean.class));
        }).toList();
    }

    private <T> Map<UUID, List<T>> by(String sql, Function<Record, T> read, Object... values) {
        var found = new HashMap<UUID, List<T>>();
        db.fetch(sql, values).forEach(r -> found.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(read.apply(r)));
        return found;
    }

    View one(UUID message) {
        var found = views("m.id = ?::uuid", message);
        if (found.isEmpty()) throw Problem.notFound();
        return found.getFirst();
    }

    /** The newest messages, or those before or around a number. Answers in threads are left out. */
    @Transactional(readOnly = true)
    public Page page(UUID channel, Long before, Long around) {
        // Read first: a change that is saved meanwhile is then asked for again, never missed.
        long change = channels.place(channel, false).lastChange();
        var main = "m.channel_id = ?::uuid AND m.reply_to IS NULL AND ";
        if (around != null) {
            var older = new ArrayList<>(views(main + "m.seq <= ? ORDER BY m.seq DESC LIMIT " + (PAGE / 2 + 1), channel, around));
            var newer = views(main + "m.seq > ? ORDER BY m.seq LIMIT " + (PAGE / 2 + 1), channel, around);
            boolean more = older.size() > PAGE / 2, after = newer.size() > PAGE / 2;
            var all = new ArrayList<>((more ? older.subList(0, PAGE / 2) : older).reversed());
            all.addAll(after ? newer.subList(0, PAGE / 2) : newer);
            return new Page(all, change, more, after);
        }
        var found = views(main + "m.seq < ? ORDER BY m.seq DESC LIMIT " + (PAGE + 1), channel, before == null ? Long.MAX_VALUE : before);
        boolean more = found.size() > PAGE;
        return new Page((more ? found.subList(0, PAGE) : found).reversed(), change, more, false);
    }

    /** For a page that shows an older part of the chat and scrolls down. */
    @Transactional(readOnly = true)
    public Page after(UUID channel, long seq) {
        long change = channels.place(channel, false).lastChange();
        var found = views("m.channel_id = ?::uuid AND m.reply_to IS NULL AND m.seq > ? ORDER BY m.seq LIMIT " + (PAGE + 1), channel, seq);
        boolean more = found.size() > PAGE;
        return new Page(more ? found.subList(0, PAGE) : found, change, false, more);
    }

    /** New, changed and deleted messages, answers included, in the order they happened. This is how a browser catches up after any break. */
    @Transactional(readOnly = true)
    public Changes changes(UUID channel, long after) {
        long change = channels.place(channel, false).lastChange();
        if (after >= change) return new Changes(List.of(), change, false);
        var rows = db.fetch(SELECT + "m.channel_id = ?::uuid AND m.change > ? ORDER BY m.change, m.seq LIMIT " + (MOST_CHANGES + 1), channel, after);
        if (rows.size() > MOST_CHANGES) return new Changes(List.of(), change, true);
        // One may have been saved after the number of the chat was read, a moment ago.
        return new Changes(views(rows), rows.isEmpty() ? change : Math.max(change, rows.getLast().get(14, Long.class)), false);
    }

    @Transactional(readOnly = true)
    public Thread thread(UUID message) {
        ChatTypes.person();
        var root = one(message);
        if (root.replyTo() != null) root = one(root.replyTo());
        var replies = views("m.reply_to = ?::uuid ORDER BY m.seq DESC LIMIT " + MOST_ANSWERS, root.id()).reversed();
        var mine = db.fetchOne("SELECT following, read_seq FROM chat.thread_reader WHERE root_id = ?::uuid AND user_id = ?::uuid", root.id(), me());
        return new Thread(root, replies, mine != null && mine.get(0, Boolean.class), mine == null ? 0 : mine.get(1, Long.class));
    }

    /** The first message of each thread the person follows. Those with unread answers come first. */
    @Transactional(readOnly = true)
    public List<Place> threads() {
        ChatTypes.person();
        return places("""
                m.id IN (SELECT t.root_id FROM chat.thread_reader t WHERE t.user_id = ?::uuid AND t.following) AND m.reply_count > 0
                 ORDER BY m.last_reply_seq > chat.read_to(m.channel_id, m.id, ?::uuid) DESC, m.last_reply_at DESC LIMIT\s""" + PAGE, me(), me());
    }

    /** @param why what makes it worth reading first */
    record Point(View message, String why) {}
    /** @param upTo the last message counted here, so marking as read never hides one that came later */
    record Missed(UUID id, String chat, String kind, int unread, long upTo, List<String> people, List<Point> points) {}
    record CatchUp(List<Missed> chats, List<Place> threads) {}

    /** What somebody missed: for each chat the messages that most likely matter to them. It is worked out from what people did, nothing is guessed or rewritten. */
    @Transactional(readOnly = true)
    public CatchUp catchUp() {
        ChatTypes.person();
        var chats = db.fetch("""
                SELECT c.id, count(*)::int, max(x.seq), (array_agg(DISTINCT coalesce(b.name, u.name)))[1 : 6]
                  FROM chat.member m JOIN chat.channel c ON c.id = m.channel_id JOIN chat.message x ON x.channel_id = c.id AND x.seq > m.read_seq AND x.reply_to IS NULL AND x.deleted_at IS NULL AND (x.user_id <> m.user_id OR x.bot_id IS NOT NULL)
                  JOIN platform.app_user u ON u.id = x.user_id LEFT JOIN chat.bot b ON b.id = x.bot_id
                 WHERE m.user_id = ?::uuid AND m.left_at IS NULL AND m.notify <> 'NOTHING' AND (m.muted_until IS NULL OR m.muted_until <= now()) AND c.archived_at IS NULL
                 GROUP BY c.id, c.kind ORDER BY c.kind NOT IN ('DIRECT', 'GROUP'), max(x.created_at) DESC LIMIT 30""", me());
        var picked = db.fetch("""
                SELECT id, why FROM (
                  SELECT q.*, row_number() OVER (PARTITION BY q.channel_id ORDER BY q.strength DESC, q.seq DESC) AS place FROM (
                    SELECT x.id, x.channel_id, x.seq,
                           CASE WHEN t.me THEN 9 WHEN x.reply_count >= 2 THEN 6 WHEN r.many >= 2 THEN 5 WHEN p.message_id IS NOT NULL THEN 4 WHEN x.text LIKE '%?%' AND x.bot_id IS NULL THEN 3 WHEN f.any THEN 2 ELSE 0 END AS strength,
                           CASE WHEN t.me THEN 'Mentions you' WHEN x.reply_count >= 2 THEN x.reply_count || ' answers' WHEN r.many >= 2 THEN r.many || ' reactions' WHEN p.message_id IS NOT NULL THEN CASE p.kind WHEN 'LIST' THEN 'List' ELSE 'Vote' END
                                WHEN x.text LIKE '%?%' AND x.bot_id IS NULL THEN 'Question' WHEN f.any THEN 'With a file' ELSE 'Latest' END AS why
                      FROM chat.member m JOIN chat.message x ON x.channel_id = m.channel_id AND x.seq > m.read_seq AND x.reply_to IS NULL AND x.deleted_at IS NULL AND (x.user_id <> m.user_id OR x.bot_id IS NOT NULL)
                      LEFT JOIN chat.poll p ON p.message_id = x.id
                     CROSS JOIN LATERAL (SELECT EXISTS (SELECT 1 FROM chat.mention t WHERE t.message_id = x.id AND t.user_id = m.user_id) AS me) t
                     CROSS JOIN LATERAL (SELECT count(*)::int AS many FROM chat.reaction r WHERE r.message_id = x.id) r
                     CROSS JOIN LATERAL (SELECT EXISTS (SELECT 1 FROM chat.file f WHERE f.message_id = x.id) AS any) f
                     WHERE m.user_id = ?::uuid AND m.left_at IS NULL AND m.channel_id = ANY(?::uuid[])) q) z
                 WHERE place = 1 OR place <= 4 AND strength > 0""", me(), chats.getValues(0, UUID.class).toArray(UUID[]::new)).stream().collect(Collectors.toMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class)));
        var points = picked.isEmpty() ? Map.<UUID, List<View>>of() : views("m.id = ANY(?::uuid[]) ORDER BY m.seq", (Object) picked.keySet().toArray(UUID[]::new)).stream().collect(Collectors.groupingBy(View::channelId));
        var titles = titles(chats.getValues(0, UUID.class));
        var threads = places("""
                m.id IN (SELECT t.root_id FROM chat.thread_reader t WHERE t.user_id = ?::uuid AND t.following AND m.last_reply_seq > t.read_seq) ORDER BY m.last_reply_at DESC LIMIT 30""", me());
        return new CatchUp(chats.stream().map(r -> {
            var id = r.get(0, UUID.class);
            return new Missed(id, titles.get(id).name(), titles.get(id).kind(), r.get(1, Integer.class), r.get(2, Long.class), List.of(r.get(3, String[].class)),
                    points.getOrDefault(id, List.of()).stream().map(v -> new Point(v, picked.get(v.id()))).toList());
        }).toList(), threads);
    }

    @Transactional(readOnly = true)
    public List<Place> saved() {
        ChatTypes.person();
        return places("m.id IN (SELECT s.message_id FROM chat.saved s) ORDER BY (SELECT s.saved_at FROM chat.saved s WHERE s.message_id = m.id) DESC LIMIT 200");
    }

    @Transactional(readOnly = true)
    public List<Place> pinned(UUID channel) {
        channels.place(channel, false);
        return places("m.channel_id = ?::uuid AND m.pinned_at IS NOT NULL ORDER BY m.pinned_at DESC LIMIT 200", channel);
    }

    /** Messages in which a record was shared, as far as this person may read them. */
    List<Place> about(String type, UUID record) {
        return places("m.id IN (SELECT l.message_id FROM chat.record_link l WHERE l.record_type = ? AND l.record_id = ?::uuid) ORDER BY m.created_at DESC LIMIT 5", type, record);
    }

    private List<Place> places(String where, Object... values) {
        var found = views(where, values);
        var titles = titles(found.stream().map(View::channelId).toList());
        return found.stream().map(v -> new Place(v, titles.get(v.channelId()).name(), titles.get(v.channelId()).kind())).toList();
    }

    private record Title(String name, String kind) {}

    private Map<UUID, Title> titles(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var names = channels.titles(ids);
        return db.fetch("SELECT id, kind FROM chat.channel WHERE id = ANY(?::uuid[])", (Object) ids.toArray(UUID[]::new)).stream().collect(Collectors.toMap(r -> r.get(0, UUID.class), r -> new Title(names.get(r.get(0, UUID.class)), r.get(1, String.class))));
    }

    @Transactional(readOnly = true)
    public List<Shared> files(UUID channel) {
        channels.place(channel, false);
        return db.resultQuery("SELECT f.id, f.channel_id, f.message_id, f.name, f.look, f.size, f.seconds, u.name, f.created_at FROM chat.file f JOIN platform.app_user u ON u.id = f.user_id WHERE f.channel_id = ?::uuid AND f.message_id IS NOT NULL ORDER BY f.created_at DESC LIMIT 200", channel)
                .fetch(r -> new Shared(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Long.class), r.get(6, Integer.class), r.get(7, String.class), r.get(8, OffsetDateTime.class)));
    }

    /** By the text of messages and the names of files, newest first. */
    @Transactional(readOnly = true)
    public List<Hit> search(Search wish) {
        ChatTypes.person();
        var text = wish.text() == null ? "" : wish.text().strip();
        if (text.length() < 2) throw Problem.invalidField("text", "Type at least 2 letters.");
        if (text.length() > 200) throw Problem.invalidField("text", "Use at most 200 letters.");
        var pattern = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var ids = db.fetch("SELECT chat.messages_saying(?, ?::uuid, ?::uuid, ?)", pattern, wish.channel(), wish.person(), MOST_FOUND).getValues(0, UUID.class);
        if (ids.isEmpty()) return List.of();
        var rows = db.fetch("""
                SELECT m.id, m.channel_id, m.reply_to, coalesce((SELECT b.name FROM chat.bot b WHERE b.id = m.bot_id), u.name), m.created_at, m.text, (SELECT f.name FROM chat.file f WHERE f.message_id = m.id AND f.name ILIKE ? LIMIT 1)
                  FROM chat.message m JOIN platform.app_user u ON u.id = m.user_id WHERE m.id = ANY(?::uuid[]) AND m.deleted_at IS NULL ORDER BY m.created_at DESC LIMIT\s""" + MOST_FOUND, pattern, ids.toArray(UUID[]::new));
        var titles = titles(rows.stream().map(r -> r.get(1, UUID.class)).toList());
        return rows.stream().map(r -> {
            var title = titles.get(r.get(1, UUID.class));
            return new Hit(r.get(0, UUID.class), r.get(1, UUID.class), title.name(), title.kind(), r.get(2, UUID.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), snippet(r.get(5, String.class), text), r.get(6, String.class));
        }).toList();
    }

    /** The words around what was found. */
    private static String snippet(String text, String wanted) {
        var line = text.replaceAll("\\s+", " ").strip();
        int at = line.toLowerCase(java.util.Locale.ROOT).indexOf(wanted.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " "));
        int from = Math.max(at - 60, 0), to = Math.min(Math.max(at, 0) + wanted.length() + 120, line.length());
        return (from > 0 ? "…" : "") + line.substring(from, to) + (to < line.length() ? "…" : "");
    }
}
