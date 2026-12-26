package com.modulyard.chat.internal;

import com.modulyard.chat.internal.Signals.Kind;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Other programs that write in a channel through a secret address. They can read nothing. */
@Component
class Bots {

    private static final int MOST = 20, LONGEST = 4000;

    record Bot(UUID id, String name, String by, OffsetDateTime at, OffsetDateTime usedAt) {}
    record Made(UUID id, String address) {}
    record Name(String name) {}
    record Said(String text) {}
    record Id(UUID id) {}

    private final DSLContext db;
    private final Channels channels;
    private final Alerts alerts;
    private final Signals signals;
    private final TransactionTemplate transaction;
    private final String address;

    Bots(DSLContext db, Channels channels, Alerts alerts, Signals signals, TransactionTemplate transaction, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.channels = channels;
        this.alerts = alerts;
        this.signals = signals;
        this.transaction = transaction;
        this.address = webUrl + "/api/open/chat/";
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public List<Bot> of(UUID channel) {
        channels.place(channel, false);
        return db.fetch("SELECT b.id, b.name, u.name, b.added_at, b.used_at FROM chat.bot b JOIN platform.app_user u ON u.id = b.added_by WHERE b.channel_id = ?::uuid AND b.stopped_at IS NULL ORDER BY lower(b.name), b.id", channel)
                .map(r -> new Bot(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, OffsetDateTime.class)));
    }

    /** The address is shown this one time: only its fingerprint is kept. */
    @Transactional
    public Made add(UUID channel, String wanted) {
        manage(channel);
        var name = wanted == null ? "" : wanted.strip();
        if (name.isEmpty()) throw Problem.invalidField("name", "Enter a name, such as the name of the program.");
        if (name.length() > 60) throw Problem.invalidField("name", "Use at most 60 characters.");
        if (of(channel).size() >= MOST) throw Problem.invalid("A chat can have at most " + MOST + " bots. Remove one first.");
        var random = new byte[24];
        new SecureRandom().nextBytes(random);
        var token = Actor.current().requireCompany() + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var id = db.fetchSingle("INSERT INTO chat.bot (company_id, channel_id, name, token_hash, added_by) VALUES (platform.current_company(), ?::uuid, ?, ?, ?::uuid) RETURNING id", channel, name, hash(token), Actor.current().userId()).get(0, UUID.class);
        return new Made(id, address + token);
    }

    @Transactional
    public void stop(UUID channel, UUID bot) {
        manage(channel);
        if (db.execute("UPDATE chat.bot SET stopped_at = now() WHERE id = ?::uuid AND channel_id = ?::uuid AND stopped_at IS NULL", bot, channel) == 0) throw Problem.notFound();
    }

    private void manage(UUID channel) {
        var place = channels.place(channel, true);
        if (place.kind().equals("DIRECT")) throw Problem.invalid("A direct chat stays between two people, so no bot can write in it.");
        if (!place.mayManage()) throw Problem.notAllowed("Only a manager of this channel can add or remove bots.");
    }

    /** What a program sent. */
    public UUID say(String token, String said) {
        UUID company;
        try {
            company = UUID.fromString(token.substring(0, Math.max(token.indexOf('.'), 0)));
        } catch (IllegalArgumentException e) {
            throw Problem.notFound();
        }
        var text = said == null ? "" : said.strip();
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                var bot = db.fetchOne("SELECT id, channel_id, added_by FROM chat.bot WHERE token_hash = ? AND stopped_at IS NULL", hash(token));
                if (bot == null) throw Problem.notFound();
                if (text.isEmpty()) throw Problem.invalidField("text", "Send a text.");
                if (text.length() > LONGEST) throw Problem.invalidField("text", "Send at most " + LONGEST + " characters.");
                var channel = bot.get(1, UUID.class);
                var next = db.fetchOne("UPDATE chat.channel SET last_seq = last_seq + 1, last_change = last_change + 1, last_at = now() WHERE id = ?::uuid AND archived_at IS NULL RETURNING last_seq, last_change", channel);
                if (next == null) throw Problem.conflict("This chat is archived, so nobody can write in it.");
                long seq = next.get(0, Long.class);
                var id = db.fetchSingle("INSERT INTO chat.message (company_id, channel_id, seq, change, user_id, bot_id, client_id, text) VALUES (platform.current_company(), ?::uuid, ?, ?, ?::uuid, ?::uuid, uuidv7(), ?) RETURNING id",
                        channel, seq, next.get(1, Long.class), bot.get(2), bot.get(0), text).get(0, UUID.class);
                db.execute("UPDATE chat.bot SET used_at = now() WHERE id = ?::uuid", bot.get(0));
                alerts.plan(channel, id, null, seq, false);
                signals.channel(Kind.MESSAGES, channel);
                return id;
            });
        }
    }

    @RestController
    static class Web {

        private final Bots bots;
        private final Throttle throttle;

        Web(Bots bots, Throttle throttle) {
            this.bots = bots;
            this.throttle = throttle;
        }

        @GetMapping("/api/chat/channels/{id}/bots") List<Bot> of(@PathVariable UUID id) { return bots.of(id); }
        @PostMapping("/api/chat/channels/{id}/bots") Made add(@PathVariable UUID id, @RequestBody Name name) { return bots.add(id, name.name()); }
        @DeleteMapping("/api/chat/channels/{id}/bots/{bot}") void stop(@PathVariable UUID id, @PathVariable UUID bot) { bots.stop(id, bot); }

        @PostMapping("/api/open/chat/{token}")
        Id say(@PathVariable String token, @RequestBody Said said) {
            throttle.use("chat bot", token, 300);
            return new Id(bots.say(token, said.text()));
        }
    }
}
