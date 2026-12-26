package com.modulyard.chat.internal;

import com.modulyard.chat.internal.Signals.Kind;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Voice and video calls in a chat. Sound and pictures go straight from browser to browser, encrypted by them; nothing of it passes here or is
 * kept. Each one sends to all others, so a call is for a handful of people.
 */
@RestController
@RequestMapping("/api/chat")
class Calls {

    static final int MOST = 6;
    private static final String HERE = "p.seen_at > now() - interval '40 seconds'";

    record Someone(UUID place, UUID personId, String person) {}
    /** @param rings it began a moment ago in a chat of a few people, and somebody else began it */
    record Call(UUID id, UUID channelId, UUID startedBy, String starter, OffsetDateTime startedAt, boolean rings, List<Someone> people) {}
    /** How browsers find a way to each other through home routers and company networks. */
    record Server(List<String> urls, String username, String credential) {}
    record Joined(Call call, List<Server> servers) {}
    record Note(UUID from, JsonNode body) {}
    record Beat(Call call, List<Note> notes) {}
    record Window(UUID place) {}
    record Send(UUID place, UUID to, JsonNode body) {}

    private final DSLContext db;
    private final Channels channels;
    private final Writing writing;
    private final Signals signals;
    private final Throttle throttle;
    private final JsonMapper json;
    private final List<String> finders;
    private final List<String> relays;
    private final String relaySecret;

    Calls(DSLContext db, Channels channels, Writing writing, Signals signals, Throttle throttle, JsonMapper json, @Value("${modulyard.calls.finders:}") String finders,
            @Value("${modulyard.calls.relays:}") String relays, @Value("${modulyard.calls.relay-secret:}") String relaySecret) {
        this.db = db;
        this.channels = channels;
        this.writing = writing;
        this.signals = signals;
        this.throttle = throttle;
        this.json = json;
        this.finders = list(finders);
        this.relays = list(relays);
        this.relaySecret = relaySecret;
    }

    private static List<String> list(String text) { return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList(); }

    List<Server> servers() {
        var all = new ArrayList<Server>();
        if (!finders.isEmpty()) all.add(new Server(finders, null, null));
        if (!relays.isEmpty() && !relaySecret.isBlank()) {
            // The way coturn and other TURN servers know: a name that ends by itself, signed with the shared secret.
            var name = Instant.now().plusSeconds(12 * 3600).getEpochSecond() + ":" + Actor.current().userId();
            try {
                var mac = Mac.getInstance("HmacSHA1");
                mac.init(new SecretKeySpec(relaySecret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
                all.add(new Server(relays, name, Base64.getEncoder().encodeToString(mac.doFinal(name.getBytes(StandardCharsets.UTF_8)))));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
        return all;
    }

    private Call open(UUID channel, String kind) {
        var row = db.fetchOne("SELECT c.id, c.started_by, u.name, c.started_at, c.started_at > now() - interval '45 seconds' FROM chat.call c JOIN platform.app_user u ON u.id = c.started_by WHERE c.channel_id = ?::uuid AND c.ended_at IS NULL", channel);
        if (row == null) return null;
        var people = db.fetch("SELECT p.id, p.user_id, u.name FROM chat.call_place p JOIN platform.app_user u ON u.id = p.user_id WHERE p.call_id = ?::uuid AND " + HERE + " ORDER BY p.id", row.get(0, UUID.class))
                .map(p -> new Someone(p.get(0, UUID.class), p.get(1, UUID.class), p.get(2, String.class)));
        if (people.isEmpty()) return null;
        var by = row.get(1, UUID.class);
        var me = Actor.current().userId();
        boolean rings = row.get(4, Boolean.class) && (kind.equals("DIRECT") || kind.equals("GROUP")) && !by.equals(me) && people.stream().noneMatch(p -> p.personId().equals(me));
        return new Call(row.get(0, UUID.class), channel, by, row.get(2, String.class), row.get(3, OffsetDateTime.class), rings, people);
    }

    @GetMapping("/channels/{id}/call")
    @Transactional(readOnly = true)
    public Call now(@PathVariable UUID id) { return open(id, channels.place(id, false).kind()); }

    @PostMapping("/channels/{id}/call")
    @Transactional
    public Joined join(@PathVariable UUID id, @RequestBody Window window) {
        if (window.place() == null) throw Problem.invalid("Try again.");
        var me = ChatTypes.person().userId();
        throttle.use("chat calls", me.toString(), 100);
        var place = channels.place(id, true);
        if (!place.mayWrite(false)) throw Problem.notAllowed("You can only read here, so you cannot call.");
        var call = open(id, place.kind());
        if (call == null) {
            db.execute("UPDATE chat.call SET ended_at = now() WHERE channel_id = ?::uuid AND ended_at IS NULL", id);
            db.execute("INSERT INTO chat.call (company_id, channel_id, started_by) VALUES (platform.current_company(), ?::uuid, ?::uuid)", id, me);
            writing.send(id, new Writing.New(UUID.randomUUID(), "📞 Started a call", null, List.of(), List.of(), false, List.of()));
        } else if (call.people().size() >= MOST && call.people().stream().noneMatch(p -> p.place().equals(window.place()))) throw Problem.conflict("This call is full. Up to " + MOST + " people can be in it.");
        var open = db.fetchSingle("SELECT id FROM chat.call WHERE channel_id = ?::uuid AND ended_at IS NULL", id).get(0, UUID.class);
        db.execute("DELETE FROM chat.call_place p WHERE call_id = ?::uuid AND NOT (" + HERE + ")", open);
        if (db.execute("INSERT INTO chat.call_place (id, company_id, call_id, user_id) VALUES (?::uuid, platform.current_company(), ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", window.place(), open, me) == 0) throw Problem.conflict("Try again.");
        signals.channel(Kind.CALL, id);
        return new Joined(open(id, place.kind()), servers());
    }

    /** @return the channel, when this window of this person is in the call and may still be in the chat */
    private UUID mine(UUID call, UUID place) {
        var row = db.fetchOne("SELECT c.channel_id FROM chat.call c JOIN chat.call_place p ON p.call_id = c.id WHERE c.id = ?::uuid AND p.id = ?::uuid AND p.user_id = ?::uuid AND c.ended_at IS NULL", call, place, ChatTypes.person().userId());
        if (row == null) throw Problem.notFound();
        return row.get(0, UUID.class);
    }

    /** Sent every few seconds, and when a note waits. */
    @PostMapping("/calls/{id}/beat")
    @Transactional
    public Beat beat(@PathVariable UUID id, @RequestBody Window window) {
        var channel = mine(id, window.place());
        var kind = channels.place(channel, false).kind();
        db.execute("UPDATE chat.call_place SET seen_at = now() WHERE id = ?::uuid", window.place());
        if (db.execute("DELETE FROM chat.call_place p WHERE call_id = ?::uuid AND NOT (" + HERE + ")", id) > 0) signals.channel(Kind.CALL, channel);
        var notes = db.fetch("WITH picked AS (DELETE FROM chat.call_note WHERE to_place = ?::uuid RETURNING id, from_place, body) SELECT from_place, body::text FROM picked ORDER BY id", window.place())
                .map(r -> new Note(r.get(0, UUID.class), json.readTree(r.get(1, String.class))));
        return new Beat(open(channel, kind), notes);
    }

    @PostMapping("/calls/{id}/notes")
    @Transactional
    public void note(@PathVariable UUID id, @RequestBody Send send) {
        mine(id, send.place());
        throttle.use("chat call notes", ChatTypes.person().userId().toString(), 5_000);
        var body = send.body() == null ? "" : send.body().toString();
        if (body.isEmpty() || body.length() > 60_000) throw Problem.invalid("This cannot be passed on.");
        var to = db.fetchOne("SELECT user_id FROM chat.call_place WHERE id = ?::uuid AND call_id = ?::uuid", send.to(), id);
        // Whoever just left needs nothing more.
        if (to == null) return;
        db.execute("INSERT INTO chat.call_note (company_id, from_place, to_place, body) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::jsonb)", send.place(), send.to(), body);
        signals.person(Kind.NOTE, to.get(0, UUID.class));
    }

    @PostMapping("/calls/{id}/leave")
    @Transactional
    public void leave(@PathVariable UUID id, @RequestBody Window window) {
        var channel = mine(id, window.place());
        db.execute("DELETE FROM chat.call_place WHERE id = ?::uuid", window.place());
        db.execute("UPDATE chat.call c SET ended_at = now() WHERE id = ?::uuid AND NOT EXISTS (SELECT 1 FROM chat.call_place p WHERE p.call_id = c.id AND " + HERE + ")", id);
        signals.channel(Kind.CALL, channel);
    }
}
