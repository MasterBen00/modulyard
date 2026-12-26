package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Questions to vote on, and lists that a chat ticks off together. */
@RestController
@RequestMapping("/api/chat")
class Polls {

    private static final int MOST = 20;

    record New(UUID clientId, String kind, String question, List<String> options, boolean many, boolean secret) {}
    record Vote(UUID option, boolean on) {}
    record Close(boolean closed) {}

    private final DSLContext db;
    private final Writing writing;
    private final Reading reading;

    Polls(DSLContext db, Writing writing, Reading reading) {
        this.db = db;
        this.writing = writing;
        this.reading = reading;
    }

    @PostMapping("/channels/{channel}/polls")
    @Transactional
    public Reading.View ask(@PathVariable UUID channel, @RequestBody New wish) {
        boolean list = "LIST".equals(wish.kind());
        if (wish.question() == null || wish.question().isBlank()) throw Problem.invalidField("question", "Fill this in.");
        if (wish.question().length() > 500) throw Problem.invalidField("question", "Use at most 500 characters.");
        var options = wish.options() == null ? List.<String>of() : wish.options().stream().filter(o -> o != null && !o.isBlank()).map(String::strip).toList();
        if (options.size() < (list ? 1 : 2)) throw Problem.invalidField("options", list ? "Write at least one line." : "Write at least two answers.");
        if (options.size() > MOST) throw Problem.invalidField("options", "Use at most " + MOST + ".");
        if (options.stream().anyMatch(o -> o.length() > 200)) throw Problem.invalidField("options", "Use at most 200 characters for each.");
        if (options.stream().map(String::toLowerCase).distinct().count() < options.size()) throw Problem.invalidField("options", "Two of them are the same.");
        var message = writing.send(channel, new Writing.New(wish.clientId(), wish.question(), null, null, null, false, null)).id();
        // The same request sent twice finds the first one.
        if (db.execute("INSERT INTO chat.poll (message_id, company_id, channel_id, kind, many, secret) VALUES (?::uuid, platform.current_company(), ?::uuid, ?, ?, ?) ON CONFLICT DO NOTHING", message, channel, list ? "LIST" : "POLL", list || wish.many(), !list && wish.secret()) == 1)
            for (int i = 0; i < options.size(); i++) db.execute("INSERT INTO chat.poll_option (company_id, channel_id, message_id, position, text) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?)", channel, message, i, options.get(i));
        return reading.one(message);
    }

    @PutMapping("/messages/{id}/vote")
    @Transactional
    public Reading.View vote(@PathVariable UUID id, @RequestBody Vote vote) {
        // This locks the chat, so two votes of one person never both count.
        var row = writing.row(id);
        var me = Actor.current().userId();
        var poll = db.fetchOne("SELECT p.kind, p.many, p.closed_at IS NOT NULL FROM chat.poll p JOIN chat.poll_option o ON o.message_id = p.message_id WHERE p.message_id = ?::uuid AND o.id = ?::uuid", id, vote.option());
        if (poll == null) throw Problem.notFound();
        if (poll.get(2, Boolean.class)) throw Problem.conflict("This is closed.");
        boolean list = poll.get(0).equals("LIST");
        if (list || !poll.get(1, Boolean.class) && vote.on()) db.execute("DELETE FROM chat.poll_vote WHERE message_id = ?::uuid AND (? OR user_id = ?::uuid) AND (? OR option_id = ?::uuid)", id, list, me, !list, vote.option());
        if (vote.on()) db.execute("INSERT INTO chat.poll_vote (company_id, channel_id, message_id, option_id, user_id) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", row.channel(), id, vote.option(), me);
        else db.execute("DELETE FROM chat.poll_vote WHERE option_id = ?::uuid AND user_id = ?::uuid", vote.option(), me);
        writing.changed(row);
        return reading.one(id);
    }

    @PutMapping("/messages/{id}/closed")
    @Transactional
    public Reading.View close(@PathVariable UUID id, @RequestBody Close wish) {
        var row = writing.mine(id);
        if (db.execute("UPDATE chat.poll SET closed_at = CASE WHEN ? THEN now() END WHERE message_id = ?::uuid", wish.closed(), id) == 0) throw Problem.notFound();
        writing.changed(row);
        return reading.one(id);
    }
}
