package com.modulyard.platform.internal.push;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Push;
import com.modulyard.platform.Trial;
import com.modulyard.platform.connections.Connector;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The phones and browsers of a person, and sending to them. */
@RestController
@RequestMapping("/api/push")
class PushDevices implements Jobs.Handler<Push.Message> {

    record Device(UUID id, String name, String endpoint, OffsetDateTime createdAt, OffsetDateTime lastAt) {}
    record Mine(String key, List<Device> devices) {}
    record Added(String endpoint, String publicKey, String auth) {}

    private static final int MOST = 10;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final WebPush push;
    private final JsonMapper json;
    private final Trial trial;

    PushDevices(DSLContext db, TransactionTemplate transaction, WebPush push, JsonMapper json, Trial trial) {
        this.db = db;
        this.transaction = transaction;
        this.push = push;
        this.json = json;
        this.trial = trial;
    }

    @GetMapping
    Mine mine() {
        var me = person();
        return new Mine(push.publicKey(), transaction.execute(s -> db.resultQuery("SELECT id, name, endpoint, created_at, last_at FROM platform.push_device WHERE user_id = ?::uuid ORDER BY id", me)
                .fetch(r -> new Device(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, OffsetDateTime.class)))));
    }

    @PostMapping
    void add(@RequestBody Added device, @RequestHeader(value = "User-Agent", defaultValue = "") String agent) {
        var me = person();
        if (device.endpoint() == null || device.publicKey() == null || device.auth() == null || device.endpoint().length() > 2_000 || !WebPush.readable(new WebPush.Target(device.endpoint(), device.publicKey(), device.auth())))
            throw Problem.invalid("This browser gave something we cannot use. Update it and try again.");
        transaction.executeWithoutResult(s -> {
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended('push ' || ?, 0))", me.toString());
            // On a shared computer the last person who switched it on gets the messages, never the one before.
            db.execute("DELETE FROM platform.push_device WHERE endpoint = ?", device.endpoint());
            if (db.fetchSingle("SELECT count(*)::int FROM platform.push_device WHERE user_id = ?::uuid", me).get(0, Integer.class) >= MOST) throw Problem.conflict("You have " + MOST + " devices already. Remove one first.");
            db.execute("INSERT INTO platform.push_device (company_id, user_id, name, endpoint, public_key, auth) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?)", Actor.current().requireCompany(), me, name(agent), device.endpoint(), device.publicKey(), device.auth());
        });
    }

    @DeleteMapping("/{id}")
    void remove(@PathVariable UUID id) {
        var me = person();
        transaction.executeWithoutResult(s -> db.execute("DELETE FROM platform.push_device WHERE id = ?::uuid AND user_id = ?::uuid", id, me));
    }

    /** Shows at once whether it works here. */
    @PostMapping("/{id}/test")
    void test(@PathVariable UUID id) {
        var me = person();
        if (transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.push_device WHERE id = ?::uuid AND user_id = ?::uuid LIMIT 1", id, me)) == null) throw Problem.notFound();
        boolean there;
        try {
            there = send(new Push.Message(id, "This is how a notification looks.", "/"));
        } catch (IOException | Connector.Refused e) {
            throw Problem.unavailable("The notification service of this browser does not answer. Try again later.");
        }
        if (!there) throw Problem.conflict("This browser does not take notifications any more. Switch them on again there.");
    }

    private static UUID person() {
        Actor.current().requireCompany();
        var me = Actor.current().userId();
        if (me == null) throw Problem.notAllowed("Only a person has devices.");
        return me;
    }

    static String name(String agent) {
        var where = agent.contains("iPhone") ? "iPhone" : agent.contains("iPad") ? "iPad" : agent.contains("Android") ? "Android" : agent.contains("Windows") ? "Windows" : agent.contains("Mac OS") ? "Mac" : agent.contains("Linux") ? "Linux" : "this device";
        var browser = agent.contains("Edg/") ? "Edge" : agent.contains("OPR/") ? "Opera" : agent.contains("Firefox/") ? "Firefox" : agent.contains("Chrome/") ? "Chrome" : agent.contains("Safari/") ? "Safari" : "Browser";
        return browser + " on " + where;
    }

    @Override public String kind() { return Push.KIND; }
    @Override public Class<Push.Message> payloadType() { return Push.Message.class; }
    @Override public void run(Push.Message message) throws IOException { send(message); }

    /** @return false when the device is gone */
    private boolean send(Push.Message message) throws IOException {
        if (trial.here()) return true;
        var target = transaction.execute(s -> db.resultQuery("SELECT endpoint, public_key, auth FROM platform.push_device WHERE id = ?::uuid", message.device()).fetchOne(r -> new WebPush.Target(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class))));
        if (target == null) return false;
        var company = transaction.execute(s -> db.fetchSingle("SELECT name FROM platform.company WHERE id = ?::uuid", Actor.current().requireCompany()).get(0, String.class));
        var result = push.send(target, json.writeValueAsString(Map.of("title", company, "text", message.text(), "path", message.path())));
        transaction.executeWithoutResult(s -> db.execute(result == WebPush.Result.GONE ? "DELETE FROM platform.push_device WHERE id = ?::uuid" : "UPDATE platform.push_device SET last_at = now() WHERE id = ?::uuid", message.device()));
        return result == WebPush.Result.SENT;
    }
}
