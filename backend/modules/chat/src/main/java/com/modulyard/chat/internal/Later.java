package com.modulyard.chat.internal;

import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Messages that go out at a time the person chose. They are written as that person, with the rights they have at that moment. */
@RestController
@RequestMapping("/api/chat")
class Later implements Jobs.Handler<Later.Send> {

    private static final int MOST = 50;

    record Send(UUID company, UUID message) {}
    record New(String text, OffsetDateTime at) {}
    record Waiting(UUID id, String text, OffsetDateTime at, String problem) {}

    private final DSLContext db;
    private final Jobs jobs;
    private final Channels channels;
    private final Writing writing;
    private final Notifications notifications;
    private final ActAs actAs;
    private final TransactionTemplate transaction;

    Later(DSLContext db, Jobs jobs, Channels channels, Writing writing, Notifications notifications, ActAs actAs, TransactionTemplate transaction) {
        this.db = db;
        this.jobs = jobs;
        this.channels = channels;
        this.writing = writing;
        this.notifications = notifications;
        this.actAs = actAs;
        this.transaction = transaction;
    }

    @GetMapping("/channels/{channel}/later")
    @Transactional(readOnly = true)
    public List<Waiting> waiting(@PathVariable UUID channel) {
        channels.place(channel, false);
        return db.fetch("SELECT id, text, send_at, problem FROM chat.later WHERE channel_id = ?::uuid AND user_id = ?::uuid ORDER BY send_at, id", channel, Actor.current().userId())
                .map(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, String.class)));
    }

    @PostMapping("/channels/{channel}/later")
    @Transactional
    public void add(@PathVariable UUID channel, @RequestBody New wish) {
        ChatTypes.person();
        var text = wish.text() == null ? "" : wish.text().strip();
        if (text.isEmpty()) throw Problem.invalidField("text", "Write a message first.");
        if (text.length() > 10_000) throw Problem.invalidField("text", "Use at most 10,000 characters.");
        if (wish.at() == null || !wish.at().isAfter(OffsetDateTime.now())) throw Problem.invalidField("at", "Choose a time that is still to come.");
        if (wish.at().isAfter(OffsetDateTime.now().plusYears(1))) throw Problem.invalidField("at", "Choose a time within a year.");
        if (!channels.place(channel, true).mayWrite(false)) throw Problem.notAllowed("You cannot write in this chat.");
        if (db.fetchSingle("SELECT count(*)::int FROM chat.later WHERE user_id = ?::uuid", Actor.current().userId()).get(0, Integer.class) >= MOST) throw Problem.conflict("You have " + MOST + " messages waiting already.");
        var id = db.fetchSingle("INSERT INTO chat.later (company_id, channel_id, user_id, text, send_at) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?::timestamptz) RETURNING id", channel, Actor.current().userId(), text, wish.at()).get(0, UUID.class);
        jobs.addAt(kind(), new Send(Actor.current().requireCompany(), id), wish.at());
    }

    @DeleteMapping("/later/{id}")
    @Transactional
    public void drop(@PathVariable UUID id) {
        if (db.execute("DELETE FROM chat.later WHERE id = ?::uuid AND user_id = ?::uuid", id, Actor.current().userId()) == 0) throw Problem.notFound();
    }

    @Override public String kind() { return "chat.later"; }
    @Override public Class<Send> payloadType() { return Send.class; }

    @Override
    public void run(Send send) {
        try (var ignored = Actor.enter(Actor.system(send.company()))) {
            var row = transaction.execute(s -> db.fetchOne("SELECT user_id, channel_id, text FROM chat.later WHERE id = ?::uuid AND problem IS NULL", send.message()));
            if (row == null) return;
            var person = row.get(0, UUID.class);
            var channel = row.get(1, UUID.class);
            try {
                // The id goes along, so a job that runs twice writes one message.
                actAs.member(person, () -> writing.send(channel, new Writing.New(send.message(), row.get(2, String.class), null, null, null, false, null)));
                transaction.executeWithoutResult(s -> db.execute("DELETE FROM chat.later WHERE id = ?::uuid", send.message()));
            } catch (Problem p) {
                transaction.executeWithoutResult(s -> {
                    db.execute("UPDATE chat.later SET problem = ? WHERE id = ?::uuid", p.getMessage(), send.message());
                    notifications.send(Notifications.Kind.ALERT, List.of(person), "A message you planned was not sent: " + p.getMessage(), ChatTypes.CHANNEL, channel);
                });
            }
        }
    }
}
