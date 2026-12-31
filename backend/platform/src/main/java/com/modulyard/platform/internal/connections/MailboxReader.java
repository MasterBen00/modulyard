package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.IncomingMail;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.MailReceiver;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.PersonMail;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Trial;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.internal.access.PlatformModule;
import com.modulyard.platform.internal.access.Secrets;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.UIDFolder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Looks into mailboxes for new mail every few minutes. It only reads: nothing in the mailbox is marked, moved or deleted. */
@Component
class MailboxReader implements Jobs.Handler<MailboxReader.Payload>, Daily {

    static final String KIND = "long.mailbox";
    private static final int EVERY_MINUTES = 5, AT_ONCE = 25, TRIES = 3, LARGEST = 40 * 1024 * 1024;

    record Payload(UUID mailbox, int turn) {}
    /** @param password empty keeps the one that is there */
    record Wish(String receiver, String address, String host, Integer port, String username, String password, String sent) {}
    record Own(String address, String host, int port, String username, String sent, String error, OffsetDateTime checkedAt) {}
    record Use(String key, String title) {}
    record View(UUID id, String receiver, String use, String address, String host, int port, String username, String error, OffsetDateTime checkedAt, OffsetDateTime nextAt) {}
    record Mail(String sender, String subject, String outcome, OffsetDateTime at) {}
    record All(List<Use> uses, List<View> mailboxes) {}
    private record Box(UUID id, String receiver, String host, int port, String username, String password, long validity, long last, UUID by, UUID person, String sent, long sentValidity, long sentLast) {}
    private record Place(long validity, long last) {}
    private record Places(Place inbox, String sent, Place sentPlace) {}
    /** The names that mail services give the folder of sent mail. */
    private static final List<String> SENT = List.of("Sent", "Sent Items", "Sent Messages", "Sent Mail", "[Gmail]/Sent Mail", "[Google Mail]/Sent Mail", "INBOX.Sent", "INBOX/Sent");

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final Jobs jobs;
    private final Notifications notifications;
    private final Trial trial;
    private final List<MailReceiver> receivers;
    private final List<PersonMail> own;
    private final boolean localToo;

    MailboxReader(DSLContext db, TransactionTemplate transaction, Secrets secrets, @Lazy Jobs jobs, Notifications notifications, Trial trial, ObjectProvider<MailReceiver> receivers, ObjectProvider<PersonMail> own, @Value("${modulyard.local-addresses:false}") boolean localToo) {
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.jobs = jobs;
        this.notifications = notifications;
        this.trial = trial;
        this.receivers = receivers.stream().toList();
        this.own = own.stream().toList();
        this.localToo = localToo;
    }

    // Settings

    private List<MailReceiver> inUse() {
        var off = List.of(db.fetchSingle("SELECT modules_off FROM platform.company WHERE id = platform.current_company()").get(0, String[].class));
        return receivers.stream().filter(r -> !off.contains(r.module())).toList();
    }

    All all() {
        return transaction.execute(s -> new All(inUse().stream().map(r -> new Use(r.module(), r.title())).toList(),
                db.fetch("SELECT id, receiver, address, host, port, username, error, checked_at, next_at FROM platform.mailbox WHERE user_id IS NULL ORDER BY id").map(r -> new View(r.get(0, UUID.class), r.get(1, String.class),
                        receivers.stream().filter(x -> x.module().equals(r.get(1, String.class))).map(MailReceiver::title).findFirst().orElse("Not used any more"), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class),
                        r.get(5, String.class), r.get(6, String.class), r.get(7, OffsetDateTime.class), r.get(8, OffsetDateTime.class)))));
    }

    /** Tries the mailbox first. Only mail that comes from now on is read. */
    UUID save(UUID id, Wish wish) { return save(id, wish, null); }

    private PersonMail own(String module) {
        var off = List.of(transaction.execute(s -> db.fetchSingle("SELECT modules_off FROM platform.company WHERE id = platform.current_company()").get(0, String[].class)));
        var reader = own.stream().filter(o -> o.module().equals(module) && !off.contains(module)).findFirst().orElseThrow(Problem::notFound);
        Actor.current().require(reader.permission());
        return reader;
    }

    private UUID ownBox(String module) {
        own(module);
        var row = transaction.execute(s -> db.fetchOne("SELECT id FROM platform.mailbox WHERE receiver = ? AND user_id = ?::uuid", module, Actor.current().userId()));
        return row == null ? null : row.get(0, UUID.class);
    }

    private UUID ownBoxThere(String module) {
        var id = ownBox(module);
        if (id == null) throw Problem.notFound();
        return id;
    }

    private Own ownView(String module) {
        var id = ownBox(module);
        return id == null ? null : transaction.execute(s -> db.fetchSingle("SELECT address, host, port, username, sent_folder, error, checked_at FROM platform.mailbox WHERE id = ?::uuid", id)
                .map(r -> new Own(r.get(0, String.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class))));
    }

    private UUID save(UUID id, Wish wish, UUID person) {
        if (trial.here()) throw Problem.conflict("This is a copy to try things in. It reads no mail.");
        var address = given("address", wish.address(), 200).toLowerCase(Locale.ROOT);
        if (!address.matches("[^\\s@+]+@[^\\s@]+\\.[^\\s@]+")) throw Problem.invalidField("address", "Enter the address of the mailbox, without a plus sign.");
        var host = given("host", wish.host(), 200);
        int port = wish.port() == null ? 993 : wish.port();
        if (!localToo && port != 993) throw Problem.invalidField("port", "Only port 993 can be used, which is always encrypted.");
        var username = given("username", wish.username(), 200);
        var before = id == null ? null : transaction.execute(s -> box(id));
        // A new server must never be given the old password.
        if ((wish.password() == null || wish.password().isEmpty()) && (before == null || !before.host().equalsIgnoreCase(host) || before.port() != port)) throw Problem.invalidField("password", "Enter the password.");
        var password = wish.password() == null || wish.password().isEmpty() ? before.password() : wish.password();
        var receiver = wish.receiver();
        if (person == null && transaction.execute(s -> inUse()).stream().noneMatch(r -> r.module().equals(receiver))) throw Problem.invalidField("receiver", "Choose what to do with the mail.");
        Places places;
        try {
            places = store(new Box(null, receiver, host, port, username, password, 0, 0, null, null, null, 0, 0), store -> places(store, person != null, wish.sent()));
        } catch (MessagingException | IOException e) {
            throw Problem.invalidField(e instanceof AuthenticationFailedException ? "password" : "host", said(e));
        }
        var now = places.inbox();
        var out = places.sentPlace();
        boolean same = before != null && before.host().equalsIgnoreCase(host) && before.username().equals(username) && before.validity() == now.validity();
        return transaction.execute(s -> {
            if (db.fetchOne("SELECT 1 FROM platform.mailbox WHERE receiver = ? AND id IS DISTINCT FROM ?::uuid AND user_id IS NOT DISTINCT FROM ?::uuid LIMIT 1", receiver, id, person) != null) throw Problem.invalidField("receiver", "Another mailbox does this already.");
            var sealed = secrets.encrypt(password.getBytes(StandardCharsets.UTF_8));
            UUID saved;
            if (id == null) saved = db.fetchSingle("INSERT INTO platform.mailbox (company_id, receiver, address, host, port, username, sealed, uid_validity, last_uid, created_by, user_id) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid, ?::uuid) RETURNING id",
                    Actor.current().requireCompany(), receiver, address, host, port, username, sealed, now.validity(), now.last(), Actor.current().userId(), person).get(0, UUID.class);
            else {
                db.execute("UPDATE platform.mailbox SET receiver = ?, address = ?, host = ?, port = ?, username = ?, sealed = ?, uid_validity = ?, last_uid = ?, error = NULL, failures = 0 WHERE id = ?::uuid",
                        receiver, address, host, port, username, sealed, now.validity(), same ? before.last() : now.last(), id);
                saved = id;
            }
            boolean sameSent = same && out != null && places.sent().equals(before.sent()) && before.sentValidity() == out.validity();
            db.execute("UPDATE platform.mailbox SET sent_folder = ?, sent_validity = ?, sent_uid = ? WHERE id = ?::uuid", places.sent(), out == null ? null : out.validity(), out == null ? null : sameSent ? before.sentLast() : out.last(), saved);
            plan(saved, 0);
            return saved;
        });
    }

    private static String given(String field, String value, int most) {
        if (value == null || value.isBlank()) throw Problem.invalidField(field, "Fill this in.");
        if (value.length() > most) throw Problem.invalidField(field, "Use at most " + most + " characters.");
        return value.strip();
    }

    void remove(UUID id) {
        transaction.executeWithoutResult(s -> { if (db.execute("DELETE FROM platform.mailbox WHERE id = ?::uuid", id) == 0) throw Problem.notFound(); });
    }

    void checkNow(UUID id) { transaction.executeWithoutResult(s -> { box(id); plan(id, 0); }); }

    List<Mail> mails(UUID id) {
        return transaction.execute(s -> {
            box(id);
            return db.fetch("SELECT sender, subject, coalesce(outcome, 'Trying again soon'), at FROM platform.mailbox_mail WHERE mailbox_id = ?::uuid ORDER BY id DESC LIMIT 50", id)
                    .map(r -> new Mail(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class)));
        });
    }

    private Box box(UUID id) {
        var r = db.fetchOne("SELECT receiver, host, port, username, sealed, uid_validity, last_uid, created_by, user_id, sent_folder, coalesce(sent_validity, 0), coalesce(sent_uid, 0) FROM platform.mailbox WHERE id = ?::uuid", id);
        if (r == null) throw Problem.notFound();
        return new Box(id, r.get(0, String.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, String.class), new String(secrets.decrypt(r.get(4, byte[].class)), StandardCharsets.UTF_8), r.get(5, Long.class), r.get(6, Long.class), r.get(7, UUID.class), r.get(8, UUID.class), r.get(9, String.class), r.get(10, Long.class), r.get(11, Long.class));
    }

    /** The next check. Checks planned earlier do nothing any more. */
    private void plan(UUID id, int minutes) {
        var at = OffsetDateTime.now().plusMinutes(minutes);
        int turn = db.fetchSingle("UPDATE platform.mailbox SET turn = turn + 1, next_at = ?::timestamptz WHERE id = ?::uuid RETURNING turn", at, id).get(0, Integer.class);
        if (minutes == 0) jobs.add(KIND, new Payload(id, turn));
        else jobs.addAt(KIND, new Payload(id, turn), at);
    }

    // Reading

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    /** Starts checks again that got lost, and forgets the list of old mail. */
    @Override
    public void run(LocalDate today) {
        db.execute("DELETE FROM platform.mailbox_mail m WHERE at < now() - interval '30 days'");
        db.fetch("SELECT id FROM platform.mailbox WHERE next_at IS NULL OR next_at < now() - interval '1 hour'").forEach(r -> plan(r.get(0, UUID.class), 0));
    }

    @Override
    public void run(Payload payload) {
        var box = transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.mailbox WHERE id = ?::uuid AND turn = ? LIMIT 1", payload.mailbox(), payload.turn()) == null ? null : box(payload.mailbox()));
        if (box == null) return;
        if (box.person() != null && transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", box.person()) == null)) {
            // Who left the company takes their mail along.
            remove(box.id());
            return;
        }
        var reader = own.stream().filter(o -> box.person() != null && o.module().equals(box.receiver())).findFirst().orElse(null);
        var receiver = box.person() != null ? null : transaction.execute(s -> inUse()).stream().filter(r -> r.module().equals(box.receiver())).findFirst().orElse(null);
        String problem = null;
        boolean more = false;
        try {
            if (receiver != null) more = open(box, "INBOX", numbers -> read(box, numbers, false, receiver::received));
            if (reader != null) more = store(box, store -> {
                boolean rest = folder(store, "INBOX", numbers -> read(box, numbers, false, mail -> { reader.read(box.person(), false, mail); return "Read"; }));
                return box.sent() != null && folder(store, box.sent(), numbers -> read(box, numbers, true, mail -> { reader.read(box.person(), true, mail); return "Read"; })) || rest;
            });
        } catch (MessagingException | IOException | RuntimeException e) {
            LoggerFactory.getLogger(MailboxReader.class).info("Mailbox {} was not read: {}", box.id(), e.toString());
            problem = said(e);
        }
        var error = problem;
        // At once again only while mail is waiting and it works.
        int wait = more && error == null ? 0 : EVERY_MINUTES;
        transaction.executeWithoutResult(s -> {
            var row = db.fetchOne("UPDATE platform.mailbox SET checked_at = now(), error = ?, failures = CASE WHEN ?::text IS NULL THEN 0 ELSE failures + 1 END WHERE id = ?::uuid AND turn = ? RETURNING failures, address", error, error, box.id(), payload.turn());
            if (row == null) return;
            if (row.get(0, Integer.class) == 3 && box.by() != null) notifications.send(Notifications.Kind.ALERT, List.of(box.by()), "The mailbox " + row.get(1) + " cannot be read: " + error, null, null);
            plan(box.id(), wait);
        });
    }

    /** @return whether there is more */
    private boolean read(Box box, UIDFolder inbox, boolean sent, java.util.function.Function<IncomingMail, String> what) throws MessagingException, IOException {
        long validity = inbox.getUIDValidity();
        long last = sent ? box.sentLast() : box.last();
        if (validity != (sent ? box.sentValidity() : box.validity())) {
            // The server counts anew, so the old number says nothing. Reading everything again would do the work of years twice.
            long newest = newest(inbox);
            transaction.executeWithoutResult(s -> db.execute("UPDATE platform.mailbox SET " + (sent ? "sent_validity = ?, sent_uid = ?" : "uid_validity = ?, last_uid = ?") + " WHERE id = ?::uuid", validity, newest, box.id()));
            return false;
        }
        int done = 0;
        for (var message : inbox.getMessagesByUID(last + 1, UIDFolder.LASTUID)) {
            long uid = inbox.getUID(message);
            // A server answers with the last mail when there is nothing newer.
            if (uid <= last) continue;
            if (done++ == AT_ONCE) return true;
            String sender = null, subject = null, outcome;
            if (message.getSize() > LARGEST) outcome = "Too large to be read here";
            else {
                var raw = new ByteArrayOutputStream();
                message.writeTo(raw);
                try {
                    var mail = IncomingMail.parse(raw.toByteArray());
                    // What is in a person's own mailbox is written down nowhere, not even who wrote.
                    if (box.person() == null) {
                        sender = mail.from();
                        subject = mail.subject();
                    }
                    outcome = what.apply(mail);
                } catch (Problem refused) {
                    outcome = refused.getMessage();
                } catch (RuntimeException broken) {
                    LoggerFactory.getLogger(MailboxReader.class).warn("Mail {} of mailbox {} was not handled", uid, box.id(), broken);
                    outcome = null;
                }
            }
            if (!note(box, sent, uid, sender, subject, outcome)) throw new IOException("A mail could not be handled");
        }
        return false;
    }

    /** @return false when this mail is to be tried again, so nothing after it is read yet */
    private boolean note(Box box, boolean sent, long uid, String sender, String subject, String outcome) {
        return transaction.execute(s -> {
            int tries = db.fetchSingle("""
                    INSERT INTO platform.mailbox_mail (company_id, mailbox_id, sent, uid, sender, subject, outcome) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?)
                    ON CONFLICT (company_id, mailbox_id, sent, uid) DO UPDATE SET tries = mailbox_mail.tries + 1, outcome = excluded.outcome, at = now() RETURNING tries""",
                    Actor.current().requireCompany(), box.id(), sent, uid, sender, subject, outcome).get(0, Integer.class);
            if (outcome == null && tries < TRIES) return false;
            if (outcome == null) db.execute("UPDATE platform.mailbox_mail SET outcome = 'Left out after an error' WHERE mailbox_id = ?::uuid AND sent = ? AND uid = ?", box.id(), sent, uid);
            db.execute("UPDATE platform.mailbox SET " + (sent ? "sent_uid" : "last_uid") + " = ? WHERE id = ?::uuid", uid, box.id());
            return true;
        });
    }

    private static long newest(UIDFolder inbox) throws MessagingException {
        long next = inbox.getUIDNext();
        if (next > 0) return next - 1;
        var last = inbox.getMessageByUID(UIDFolder.LASTUID);
        return last == null ? 0 : inbox.getUID(last);
    }

    private static Places places(jakarta.mail.Store store, boolean withSent, String wished) throws MessagingException, IOException {
        var inbox = folder(store, "INBOX", n -> new Place(n.getUIDValidity(), newest(n)));
        if (!withSent) return new Places(inbox, null, null);
        boolean asked = wished != null && !wished.isBlank();
        for (var name : asked ? List.of(wished.strip()) : SENT) {
            boolean there;
            try (var folder = new Closing(store.getFolder(name))) { there = folder.folder().exists() && (folder.folder().getType() & Folder.HOLDS_MESSAGES) != 0; }
            if (there) return new Places(inbox, name, folder(store, name, n -> new Place(n.getUIDValidity(), newest(n))));
        }
        if (asked) throw Problem.invalidField("sent", "The mailbox has no folder with this name.");
        return new Places(inbox, null, null);
    }

    /** A folder that was never opened cannot be closed. */
    private record Closing(Folder folder) implements AutoCloseable {
        @Override public void close() throws MessagingException { if (folder.isOpen()) folder.close(false); }
    }

    private static <T> T folder(jakarta.mail.Store store, String name, Work<T> work) throws MessagingException, IOException {
        try (var folder = new Closing(store.getFolder(name))) {
            folder.folder().open(Folder.READ_ONLY);
            return work.with((UIDFolder) folder.folder());
        }
    }

    private <T> T open(Box box, String folder, Work<T> work) throws MessagingException, IOException { return store(box, store -> folder(store, folder, work)); }

    private <T> T store(Box box, Inside<T> work) throws MessagingException, IOException {
        for (var address : InetAddress.getAllByName(box.host())) if (!localToo && !OutsideWeb.outside(address)) throw new UnknownHostException("inside our own network");
        // Without encryption only on this computer, for tests.
        var protocol = localToo && box.port() != 993 ? "imap" : "imaps";
        var settings = new Properties();
        for (var p : new String[][] {{"connectiontimeout", "10000"}, {"timeout", "20000"}, {"writetimeout", "20000"}, {"ssl.checkserveridentity", "true"}, {"fetchsize", "1048576"}, {"peek", "true"}}) settings.put("mail." + protocol + "." + p[0], p[1]);
        try (var store = Session.getInstance(settings).getStore(protocol)) {
            store.connect(box.host(), box.port(), box.username(), box.password());
            return work.with(store);
        }
    }

    private interface Work<T> { T with(UIDFolder numbers) throws MessagingException, IOException; }
    private interface Inside<T> { T with(jakarta.mail.Store store) throws MessagingException, IOException; }

    private static String said(Exception e) {
        if (e instanceof AuthenticationFailedException) return "The mailbox did not accept the user name or the password. Some services want a password made just for apps.";
        if (e instanceof IOException && e.getMessage() != null && e.getMessage().startsWith("A mail")) return e.getMessage() + ". It is tried again.";
        return "The mail server could not be reached safely. Check its name.";
    }

    @RestController
    @RequestMapping("/api/mailboxes")
    static class Web {

        private final MailboxReader reader;

        Web(MailboxReader reader) { this.reader = reader; }

        private static void allowed() { Actor.current().require(PlatformModule.MANAGE_CONNECTIONS); }

        /** Those who look after connections do not reach into the mailbox of a person. */
        private void allowed(UUID id) {
            allowed();
            reader.shared(id);
        }

        @GetMapping All all() { allowed(); return reader.all(); }
        @PostMapping java.util.Map<String, UUID> add(@RequestBody Wish wish) { allowed(); return java.util.Map.of("id", reader.save(null, wish)); }
        @PutMapping("/{id}") void change(@PathVariable UUID id, @RequestBody Wish wish) { allowed(id); reader.save(id, wish); }
        @DeleteMapping("/{id}") void remove(@PathVariable UUID id) { allowed(id); reader.remove(id); }
        @PostMapping("/{id}/check") void check(@PathVariable UUID id) { allowed(id); reader.checkNow(id); }
        @GetMapping("/{id}/mails") List<Mail> mails(@PathVariable UUID id) { allowed(id); return reader.mails(id); }
    }

    private void shared(UUID id) { if (transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.mailbox WHERE id = ?::uuid AND user_id IS NULL LIMIT 1", id)) == null) throw Problem.notFound(); }

    /** Each person's own mailbox. Nobody else sees even that there is one. */
    @RestController
    @RequestMapping("/api/own-mailboxes/{module}")
    static class OwnWeb {

        record Box(Own mailbox) {}

        private final MailboxReader reader;

        OwnWeb(MailboxReader reader) { this.reader = reader; }

        @GetMapping Box get(@PathVariable String module) { return new Box(reader.ownView(module)); }

        @PutMapping
        Box save(@PathVariable String module, @RequestBody Wish w) {
            // A key of a program is no person with a mailbox.
            if (Actor.current().keyRole() != null) throw Problem.notAllowed("Only a person can connect their mailbox.");
            reader.save(reader.ownBox(module), new Wish(module, w.address(), w.host(), w.port(), w.username(), w.password(), w.sent()), Actor.current().userId());
            return get(module);
        }

        @DeleteMapping void remove(@PathVariable String module) { reader.remove(reader.ownBoxThere(module)); }
        @PostMapping("/check") void check(@PathVariable String module) { reader.checkNow(reader.ownBoxThere(module)); }
    }
}
