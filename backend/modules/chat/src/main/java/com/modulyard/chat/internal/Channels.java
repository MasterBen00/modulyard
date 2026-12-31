package com.modulyard.chat.internal;

import com.modulyard.chat.internal.Signals.Kind;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.MemberChanged;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Chats and who is in them. The database shows only those the person may read, so a chat that is not found is one they may not know about. */
@Component
class Channels {

    static final int MOST_PEOPLE = 500;

    /** @param member whether the person is in it, not only able to read it; @param others the other people of a direct chat or a group */
    record Place(UUID id, String kind, String name, String topic, String recordType, UUID recordId, boolean archived, long lastSeq, long lastChange, UUID createdBy, boolean member, boolean manager, boolean guest) {
        boolean open() { return kind.equals("PUBLIC") || kind.equals("ANNOUNCEMENT"); }

        boolean mayManage() {
            if (kind.equals("DIRECT") || guest) return false;
            return member && (manager || kind.equals("GROUP")) || open() && Actor.current().can(ChatTypes.MANAGE);
        }

        /** In an announcement channel others may answer in the thread of a message, but not start one. */
        boolean mayWrite(boolean answer) { return !archived && member && (answer || !kind.equals("ANNOUNCEMENT") || mayManage()); }
    }

    record Row(UUID id, String kind, String name, String topic, List<String> with, UUID personId, int unread, int mentions, String alerts, OffsetDateTime mutedUntil, OffsetDateTime lastAt, boolean archived, boolean aboutRecord) {}
    record Home(List<Row> channels, int threads, Alerts.Quiet quiet, boolean mayStart, boolean mayAnnounce, boolean guest) {}
    record Found(UUID id, String kind, String name, String topic, int people, boolean archived) {}
    record Person(UUID id, String name) {}
    record Member(UUID id, String name, boolean manager, boolean here) {}
    record About(UUID id, String kind, String name, String topic, List<Member> people, boolean archived, boolean member, boolean mayManage, boolean mayWrite, boolean mayAnswer, long readSeq, String alerts, OffsetDateTime mutedUntil, boolean aboutRecord) {}
    record New(String kind, String name, String topic, List<UUID> people, String recordType, UUID recordId) {}
    record Change(String name, String topic) {}
    record Why(UUID id, String name, boolean manager, boolean now, String why) {}
    record Access(String summary, List<String> rules, List<Why> people, int more) {}

    private final DSLContext db;
    private final Records records;
    private final Signals signals;
    private final Alerts alerts;
    private final Company.Current companies;

    Channels(DSLContext db, Records records, Signals signals, Alerts alerts, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.signals = signals;
        this.alerts = alerts;
        this.companies = companies;
    }

    /** Somebody from outside the company, who only sees the chats they were added to. */
    boolean guest() { return db.fetchSingle("SELECT chat.is_guest(?::uuid)", me()).get(0, Boolean.class); }

    private static UUID me() { return Actor.current().userId(); }

    // Finding

    /** @param lock keeps others from writing in it or changing its people until the transaction ends */
    Place place(UUID id, boolean lock) {
        ChatTypes.person();
        var row = db.fetchOne("""
                SELECT c.id, c.kind, c.name, c.topic, c.record_type, c.record_id, c.archived_at IS NOT NULL, c.last_seq, c.last_change, c.created_by, m.user_id IS NOT NULL, coalesce(m.manager, false), chat.is_guest(?::uuid)
                  FROM chat.channel c LEFT JOIN chat.member m ON m.company_id = c.company_id AND m.channel_id = c.id AND m.user_id = ?::uuid AND m.left_at IS NULL
                 WHERE c.id = ?::uuid""" + (lock ? " FOR UPDATE OF c" : ""), me(), me(), id);
        if (row == null) throw Problem.notFound();
        // The lock may have been waited for, and meanwhile somebody may have taken this person out.
        if (lock && db.fetchOne("SELECT 1 WHERE chat.may_read(?::uuid, ?::uuid) LIMIT 1", id, me()) == null) throw Problem.notFound();
        var member = !lock ? null : db.fetchOne("SELECT manager FROM chat.member WHERE channel_id = ?::uuid AND user_id = ?::uuid AND left_at IS NULL", id, me());
        return new Place(id, row.get(1, String.class), row.get(2, String.class), row.get(3, String.class), row.get(4, String.class), row.get(5, UUID.class), row.get(6, Boolean.class), row.get(7, Long.class), row.get(8, Long.class),
                row.get(9, UUID.class), lock ? member != null : row.get(10, Boolean.class), lock ? member != null && member.get(0, Boolean.class) : row.get(11, Boolean.class), row.get(12, Boolean.class));
    }

    private static final String OTHERS = """
            (SELECT array_agg(u.name ORDER BY u.name) FROM chat.member o JOIN platform.app_user u ON u.id = o.user_id
              WHERE o.company_id = c.company_id AND o.channel_id = c.id AND o.left_at IS NULL AND o.user_id <> ?::uuid)""";

    @Transactional
    public Home home() {
        var me = ChatTypes.person().userId();
        joinAnnouncements(me);
        // Counting stops at 100, as more is shown as 99+.
        var rows = db.resultQuery("""
                SELECT c.id, c.kind, c.name, c.topic, CASE WHEN c.kind IN ('DIRECT', 'GROUP') THEN\s""" + OTHERS + """
                 END, (SELECT o.user_id FROM chat.member o WHERE c.kind = 'DIRECT' AND o.company_id = c.company_id AND o.channel_id = c.id AND o.user_id <> m.user_id LIMIT 1),
                       (SELECT count(*)::int FROM (SELECT 1 FROM chat.message x WHERE x.company_id = c.company_id AND x.channel_id = c.id AND x.reply_to IS NULL AND x.seq > m.read_seq AND (x.user_id <> m.user_id OR x.bot_id IS NOT NULL) AND x.deleted_at IS NULL LIMIT 100) n),
                       (SELECT count(*)::int FROM (SELECT 1 FROM chat.mention x WHERE x.company_id = c.company_id AND x.user_id = m.user_id AND x.channel_id = c.id AND x.seq > m.read_seq AND NOT x.in_thread LIMIT 100) n),
                       m.notify, CASE WHEN m.muted_until > now() THEN m.muted_until END, c.last_at, c.archived_at IS NOT NULL, c.record_id IS NOT NULL
                  FROM chat.member m JOIN chat.channel c ON c.company_id = m.company_id AND c.id = m.channel_id
                 WHERE m.company_id = platform.current_company() AND m.user_id = ?::uuid AND m.left_at IS NULL AND (c.kind <> 'DIRECT' OR c.last_seq > 0 OR c.created_by = m.user_id)
                 ORDER BY lower(c.name), c.last_at DESC, c.id""", me, me).fetch(r -> new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), names(r.get(4, String[].class)), r.get(5, UUID.class),
                        r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, OffsetDateTime.class), r.get(10, OffsetDateTime.class), r.get(11, Boolean.class), r.get(12, Boolean.class)));
        var threads = db.fetchSingle("""
                SELECT count(*)::int FROM chat.thread_reader t JOIN chat.message m ON m.company_id = t.company_id AND m.id = t.root_id
                 WHERE t.company_id = platform.current_company() AND t.user_id = ?::uuid AND t.following AND m.last_reply_seq > t.read_seq""", me).get(0, Integer.class);
        return new Home(rows, threads, alerts.quiet(), Actor.current().can(ChatTypes.START), Actor.current().can(ChatTypes.MANAGE), guest());
    }

    private static List<String> names(String[] all) { return all == null ? List.of() : List.of(all); }

    /** Announcements are for everybody, also for those who came after the channel was made. Whoever left one stays out. */
    private void joinAnnouncements(UUID me) {
        var missing = db.fetch("SELECT c.id, c.last_seq FROM chat.channel c WHERE c.kind = 'ANNOUNCEMENT' AND c.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM chat.member m WHERE m.company_id = c.company_id AND m.channel_id = c.id AND m.user_id = ?::uuid)", me);
        for (var c : missing) db.execute("INSERT INTO chat.member (company_id, channel_id, user_id, how, notify, read_seq) VALUES (platform.current_company(), ?::uuid, ?::uuid, 'EVERYONE', 'ALL', ?) ON CONFLICT DO NOTHING", c.get(0), me, c.get(1));
    }

    @Transactional(readOnly = true)
    public List<Found> browse(String search) {
        var me = ChatTypes.person().userId();
        return db.resultQuery("""
                SELECT c.id, c.kind, c.name, c.topic, (SELECT count(*)::int FROM chat.member o WHERE o.company_id = c.company_id AND o.channel_id = c.id AND o.left_at IS NULL), c.archived_at IS NOT NULL
                  FROM chat.channel c WHERE c.kind IN ('PUBLIC', 'ANNOUNCEMENT') AND position(lower(?) IN lower(c.name || ' ' || coalesce(c.topic, ''))) > 0
                   AND NOT EXISTS (SELECT 1 FROM chat.member m WHERE m.company_id = c.company_id AND m.channel_id = c.id AND m.user_id = ?::uuid AND m.left_at IS NULL)
                 ORDER BY c.archived_at IS NOT NULL, lower(c.name) LIMIT 200""", search.strip(), me).fetch(r -> new Found(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Boolean.class)));
    }

    /** People to write to. @param channel only those who can read this chat, for mentioning them there */
    @Transactional(readOnly = true)
    public List<Person> people(String search, UUID channel) {
        ChatTypes.person();
        if (channel != null) place(channel, false);
        else if (guest()) return List.of();
        return db.resultQuery("""
                SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id
                 WHERE m.company_id = platform.current_company() AND m.active AND position(lower(?) IN lower(u.name)) > 0 AND CASE WHEN ?::uuid IS NULL THEN chat.may_use(u.id) ELSE chat.may_read(?::uuid, u.id) END
                 ORDER BY lower(u.name), u.id LIMIT 30""", search.strip(), channel, channel).fetch(r -> new Person(r.get(0, UUID.class), r.get(1, String.class)));
    }

    @Transactional(readOnly = true)
    public About about(UUID id) {
        var p = place(id, false);
        var people = db.resultQuery("SELECT u.id, u.name, m.manager, chat.may_read(m.channel_id, u.id) FROM chat.member m JOIN platform.app_user u ON u.id = m.user_id WHERE m.channel_id = ?::uuid AND m.left_at IS NULL ORDER BY m.user_id = ?::uuid DESC, lower(u.name), u.id LIMIT " + MOST_PEOPLE, id, me())
                .fetch(r -> new Member(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, Boolean.class)));
        var mine = db.fetchOne("SELECT read_seq, notify, CASE WHEN muted_until > now() THEN muted_until END FROM chat.member WHERE channel_id = ?::uuid AND user_id = ?::uuid AND left_at IS NULL", id, me());
        return new About(id, p.kind(), p.name(), p.topic(), people, p.archived(), p.member(), p.mayManage(), p.mayWrite(false), p.mayWrite(true), mine == null ? p.lastSeq() : mine.get(0, Long.class),
                mine == null ? null : mine.get(1, String.class), mine == null ? null : mine.get(2, OffsetDateTime.class), p.recordId() != null);
    }

    // Starting

    @Transactional
    public UUID start(New wish) {
        var kind = wish.kind();
        if (kind == null || !List.of("PUBLIC", "ANNOUNCEMENT", "PRIVATE").contains(kind)) throw Problem.invalidField("kind", "Choose what kind of channel it is.");
        ChatTypes.person().require(kind.equals("ANNOUNCEMENT") ? ChatTypes.MANAGE : ChatTypes.START);
        var name = name(wish.name());
        boolean open = !kind.equals("PRIVATE");
        if (open) nameIsFree(name, null);
        if (wish.recordId() != null) records.get(wish.recordType(), wish.recordId());
        var id = insert(kind, name, topic(wish.topic()), null, wish.recordId() == null ? null : wish.recordType(), wish.recordId());
        if (kind.equals("ANNOUNCEMENT")) {
            db.execute("INSERT INTO chat.member (company_id, channel_id, user_id, how, notify) SELECT platform.current_company(), ?::uuid, m.user_id, 'EVERYONE', 'ALL' FROM platform.membership m WHERE m.company_id = platform.current_company() AND m.active AND chat.may_use(m.user_id) AND NOT chat.is_guest(m.user_id) ON CONFLICT DO NOTHING", id);
            signals.channel(Kind.CHANNEL, id);
        } else add(id, wish.people(), "MENTIONS");
        return id;
    }

    /** One other person gives the direct chat with them, made only once. More give a new group. Nobody gives a place for notes to oneself. */
    @Transactional
    public UUID direct(List<UUID> chosen) {
        var me = ChatTypes.person().userId();
        var others = new LinkedHashSet<>(chosen == null ? List.<UUID>of() : chosen);
        others.remove(me);
        if (!others.isEmpty() && guest()) throw Problem.notAllowed("Guests write in the chats they were invited to. Ask a colleague to start a new one.");
        if (others.size() > 1) {
            var id = insert("GROUP", null, null, null, null, null);
            add(id, others, "ALL");
            return id;
        }
        if (!others.isEmpty() && db.fetchOne("SELECT 1 WHERE chat.may_use(?::uuid) LIMIT 1", others.getFirst()) == null) throw Problem.invalidField("people", "This person cannot use team chat.");
        var key = others.isEmpty() ? me.toString() : java.util.stream.Stream.of(me, others.getFirst()).map(UUID::toString).sorted().collect(Collectors.joining(" "));
        var id = insert("DIRECT", null, null, key, null, null);
        if (id == null) return db.fetchSingle("SELECT id FROM chat.channel WHERE direct_key = ?", key).get(0, UUID.class);
        if (!others.isEmpty()) db.execute("INSERT INTO chat.member (company_id, channel_id, user_id, how, added_by, notify) VALUES (platform.current_company(), ?::uuid, ?::uuid, 'ADDED', ?::uuid, 'ALL')", id, others.getFirst(), me);
        return id;
    }

    /** Null when these two already have a direct chat, also when it is being made at this moment. */
    private UUID insert(String kind, String name, String topic, String key, String recordType, UUID recordId) {
        var id = UUID.randomUUID();
        if (db.execute("INSERT INTO chat.channel (id, company_id, kind, name, topic, direct_key, record_type, record_id, created_by) VALUES (?::uuid, platform.current_company(), ?, ?, ?, ?, ?, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", id, kind, name, topic, key, recordType, recordId, me()) == 0) {
            if (key == null) throw Problem.invalidField("name", "Another channel already has this name.");
            return null;
        }
        db.execute("INSERT INTO chat.member (company_id, channel_id, user_id, manager, how, notify) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, 'STARTED', 'ALL')", id, me(), !kind.equals("DIRECT") && !kind.equals("GROUP"));
        return id;
    }

    private static String name(String name) {
        var clean = name == null ? "" : name.strip().replaceAll("\\s+", " ").replaceAll("^#+", "");
        if (clean.isBlank() || clean.length() > 80) throw Problem.invalidField("name", "Enter a name of up to 80 characters.");
        return clean;
    }

    private static String topic(String topic) {
        if (topic == null || topic.isBlank()) return null;
        if (topic.length() > 500) throw Problem.invalidField("topic", "Use at most 500 characters.");
        return topic.strip();
    }

    private void nameIsFree(String name, UUID except) {
        if (db.fetchOne("SELECT 1 FROM chat.channel WHERE lower(name) = lower(?) AND kind IN ('PUBLIC', 'ANNOUNCEMENT') AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", name, except) != null) throw Problem.invalidField("name", "Another channel already has this name.");
    }

    // Its people

    private void add(UUID channel, Collection<UUID> people, String notify) {
        if (people == null) people = List.of();
        var ids = people.stream().filter(Objects::nonNull).filter(p -> !p.equals(me())).distinct().toArray(UUID[]::new);
        if (ids.length > MOST_PEOPLE) throw Problem.invalidField("people", "Add at most " + MOST_PEOPLE + " people at once.");
        if (db.fetchSingle("SELECT count(*)::int FROM unnest(?::uuid[]) p WHERE chat.may_use(p)", (Object) ids).get(0, Integer.class) != ids.length) throw Problem.invalidField("people", "Choose people from the list. Somebody here cannot use team chat.");
        for (var person : ids) {
            db.execute("""
                    INSERT INTO chat.member (company_id, channel_id, user_id, how, added_by, notify) VALUES (platform.current_company(), ?::uuid, ?::uuid, 'ADDED', ?::uuid, ?)
                    ON CONFLICT (company_id, channel_id, user_id) DO UPDATE SET how = 'ADDED', added_by = excluded.added_by, joined_at = now(), left_at = NULL, manager = false WHERE member.left_at IS NOT NULL
                    """, channel, person, me(), notify);
        }
        signals.channel(Kind.CHANNEL, channel);
    }

    @Transactional
    public void addPeople(UUID id, List<UUID> people) {
        var p = place(id, true);
        // Everybody in an open channel may bring somebody along: that person could come in by themselves.
        if (p.kind().equals("DIRECT")) throw Problem.invalid("A direct chat stays between two people. Start a group instead.");
        if (!p.mayManage() && !(p.open() && p.member())) throw Problem.notAllowed("Only a manager of this channel can add people.");
        add(id, people, p.kind().equals("GROUP") || p.kind().equals("ANNOUNCEMENT") ? "ALL" : "MENTIONS");
    }

    @Transactional
    public void join(UUID id) {
        var p = place(id, true);
        if (p.member()) return;
        if (!p.open()) throw Problem.notFound();
        db.execute("""
                INSERT INTO chat.member (company_id, channel_id, user_id, how, notify, read_seq) VALUES (platform.current_company(), ?::uuid, ?::uuid, 'JOINED', ?, ?)
                ON CONFLICT (company_id, channel_id, user_id) DO UPDATE SET how = 'JOINED', added_by = NULL, joined_at = now(), left_at = NULL, manager = false, read_seq = excluded.read_seq
                """, id, me(), p.kind().equals("ANNOUNCEMENT") ? "ALL" : "MENTIONS", p.lastSeq());
        signals.channel(Kind.CHANNEL, id);
    }

    @Transactional
    public void leave(UUID id) {
        var p = place(id, true);
        if (p.kind().equals("DIRECT")) throw Problem.invalid("A direct chat cannot be left. Mute it instead.");
        if (p.member()) goes(id, me());
    }

    @Transactional
    public void remove(UUID id, UUID person) {
        var p = place(id, true);
        if (person.equals(me())) throw Problem.invalid("Use Leave to go yourself.");
        // In a group everybody is equal, so nobody can put somebody else out.
        if (p.kind().equals("GROUP") || !p.mayManage()) throw Problem.notAllowed("Only a manager of this channel can remove people.");
        if (db.fetchOne("SELECT 1 FROM chat.member WHERE channel_id = ?::uuid AND user_id = ?::uuid AND left_at IS NULL LIMIT 1", id, person) == null) throw Problem.notFound();
        goes(id, person);
    }

    private void goes(UUID channel, UUID person) {
        // The signals first: after this the person may not see the channel any more, and neither may this transaction when it is me.
        signals.channel(Kind.CHANNEL, channel);
        signals.person(Kind.LIST, person);
        db.execute("DELETE FROM chat.alert WHERE channel_id = ?::uuid AND user_id = ?::uuid", channel, person);
        db.execute("UPDATE chat.member SET left_at = now(), manager = false WHERE channel_id = ?::uuid AND user_id = ?::uuid", channel, person);
        db.execute("SELECT chat.keep_manager(?::uuid)", channel);
    }

    @Transactional
    public void manager(UUID id, UUID person, boolean on) {
        var p = place(id, true);
        if (p.kind().equals("GROUP") || !p.mayManage()) throw Problem.notAllowed("Only a manager of this channel can do this.");
        if (db.execute("UPDATE chat.member SET manager = ? WHERE channel_id = ?::uuid AND user_id = ?::uuid AND left_at IS NULL", on, id, person) == 0) throw Problem.notFound();
        if (db.fetchOne("SELECT 1 FROM chat.member WHERE channel_id = ?::uuid AND manager AND left_at IS NULL LIMIT 1", id) == null) throw Problem.invalid("A channel needs at least one manager. Choose another one first.");
        signals.channel(Kind.CHANNEL, id);
    }

    /** Runs in the transaction that changes the person's access. Their open connections end as soon as it is saved. */
    @EventListener
    public void accessChanged(MemberChanged change) {
        var into = db.fetchSingle("SELECT chat.let_in(?::uuid)", change.userId()).get(0, UUID.class);
        if (into != null) signals.channel(Kind.CHANNEL, into);
        db.fetch("SELECT chat.forget(?::uuid)", change.userId()).getValues(0, UUID.class).forEach(channel -> signals.channel(Kind.CHANNEL, channel));
        signals.person(Kind.ACCESS, change.userId());
    }

    // Its settings

    @Transactional
    public void change(UUID id, Change next) {
        var p = place(id, true);
        if (!p.mayManage()) throw Problem.notAllowed("Only a manager of this channel can change it.");
        var name = p.kind().equals("GROUP") && (next.name() == null || next.name().isBlank()) ? null : name(next.name());
        if (p.open()) nameIsFree(name, id);
        db.execute("UPDATE chat.channel SET name = ?, topic = ? WHERE id = ?::uuid", name, topic(next.topic()), id);
        signals.channel(Kind.CHANNEL, id);
    }

    @Transactional
    public void archive(UUID id, boolean archived) {
        var p = place(id, true);
        if (!p.mayManage()) throw Problem.notAllowed("Only a manager of this channel can do this.");
        if (!archived && p.open()) nameIsFree(p.name(), id);
        db.execute("UPDATE chat.channel SET archived_at = CASE WHEN ? THEN now() END WHERE id = ?::uuid", archived, id);
        signals.channel(Kind.CHANNEL, id);
    }

    @Transactional
    public void notify(UUID id, String notify, OffsetDateTime mutedUntil) {
        place(id, false);
        if (notify == null || !List.of("ALL", "MENTIONS", "NOTHING").contains(notify)) throw Problem.invalidField("notify", "Choose which alerts you want.");
        if (db.execute("UPDATE chat.member SET notify = ?, muted_until = ?::timestamptz WHERE channel_id = ?::uuid AND user_id = ?::uuid AND left_at IS NULL", notify, mutedUntil, id, me()) == 0) throw Problem.invalid("Join this channel first.");
        signals.person(Kind.LIST, me());
    }

    // Explaining

    /** Who can read a chat, and why. Everybody who can read it may ask. */
    @Transactional(readOnly = true)
    public Access access(UUID id) {
        var p = place(id, false);
        var company = companies.get();
        var people = db.resultQuery("""
                SELECT u.id, u.name, coalesce(m.manager, false), chat.may_read(?::uuid, u.id), m.how, a.name, m.joined_at, (SELECT g.until FROM chat.guest g WHERE g.user_id = u.id)
                  FROM platform.app_user u LEFT JOIN chat.member m ON m.user_id = u.id AND m.channel_id = ?::uuid AND m.left_at IS NULL LEFT JOIN platform.app_user a ON a.id = m.added_by
                 WHERE m.user_id IS NOT NULL OR (? AND u.id IN (SELECT o.user_id FROM platform.membership o WHERE o.company_id = platform.current_company()) AND chat.may_read(?::uuid, u.id))
                 ORDER BY m.user_id IS NULL, m.joined_at, m.how <> 'STARTED', lower(u.name), u.id""", id, id, p.open(), id).fetch(r -> {
                    boolean now = r.get(3, Boolean.class);
                    var on = r.get(6) == null ? null : company.date(r.get(6, OffsetDateTime.class).atZoneSameInstant(company.timeZone()).toLocalDate());
                    var why = r.get(4) == null ? "May use team chat, so can open every public channel" : switch (r.get(4, String.class)) {
                        case "STARTED" -> "Started this chat on " + on;
                        case "ADDED" -> (r.get(5) == null ? "Added" : "Added by " + r.get(5)) + " on " + on;
                        case "JOINED" -> "Joined on " + on;
                        default -> "Announcements are for everyone";
                    };
                    var until = r.get(7, OffsetDateTime.class);
                    if (until != null) why = "Guest from outside, until " + company.date(until.minusSeconds(1).atZoneSameInstant(company.timeZone()).toLocalDate()) + ". " + why;
                    return new Why(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), now, now ? why : why + ". Cannot open it now: suspended, not in the company any more, or without the right to use team chat");
                });
        var summary = switch (p.kind()) {
            case "PUBLIC" -> "Everyone in " + company.name() + " who may use team chat can read this channel, also without joining.";
            case "ANNOUNCEMENT" -> "Everyone in " + company.name() + " who may use team chat can read this channel. Only its managers start messages here, others can answer in threads.";
            case "PRIVATE" -> "Only the people listed here can read this channel.";
            case "GROUP" -> "Only the people listed here can read this group.";
            default -> people.size() == 1 ? "Only you can read this." : "Only the two of you can read this chat.";
        };
        var rules = new ArrayList<String>();
        if (!p.open()) rules.add("Owners and administrators of the company cannot open it unless they are listed here. They do not see that it exists.");
        rules.add("The company can download old messages only for a stated reason, after a second person agreed. Each time is written down.");
        var days = db.fetchSingle("SELECT min(days) FROM chat.keep_rule WHERE archived_at IS NULL AND chats IN ('ALL', ?)", p.kind()).get(0, Integer.class);
        if (days != null) rules.add("Messages are deleted after " + days + " days.");
        if (p.kind().equals("PRIVATE")) rules.add("Managers of the channel add and remove people. The name and the messages are hidden from everyone else.");
        if (p.kind().equals("GROUP")) rules.add("Anyone in the group can add people.");
        if (!p.kind().equals("DIRECT")) rules.add("Somebody who is added can also read the earlier messages.");
        if (db.fetchOne("SELECT 1 FROM chat.bot WHERE channel_id = ?::uuid AND stopped_at IS NULL LIMIT 1", id) != null) rules.add("Bots here can only write. They read nothing.");
        rules.add("A record shared here opens only for people who may see that record. The chat gives nobody access to it.");
        rules.add("Messages are not hidden from whoever runs the server and its database.");
        return new Access(summary, rules, people.stream().limit(MOST_PEOPLE).toList(), Math.max(people.size() - MOST_PEOPLE, 0));
    }

    /** What to call chats in search results and lists, for this person. */
    Map<UUID, String> titles(Collection<UUID> ids) {
        return db.fetch("SELECT c.id, coalesce(c.name, array_to_string(" + OTHERS + ", ', '), 'You') FROM chat.channel c WHERE c.id = ANY(?::uuid[])", me(), ids.toArray(UUID[]::new)).stream()
                .collect(Collectors.toMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class)));
    }

    /** Chats about a record that this person may read. That there are others is not said. */
    List<Found> about(String type, UUID record) {
        return db.resultQuery("SELECT c.id, c.kind, coalesce(c.name, ''), c.topic, (SELECT count(*)::int FROM chat.member o WHERE o.company_id = c.company_id AND o.channel_id = c.id AND o.left_at IS NULL), c.archived_at IS NOT NULL FROM chat.channel c WHERE c.record_type = ? AND c.record_id = ?::uuid ORDER BY c.last_at DESC LIMIT 50", type, record)
                .fetch(r -> new Found(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Boolean.class)));
    }
}
