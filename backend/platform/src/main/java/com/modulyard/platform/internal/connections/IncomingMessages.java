package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.access.PlatformModule;
import com.modulyard.platform.internal.access.Secrets;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Takes messages from services. They are saved first and handled afterwards, so a slow module never makes the service wait. */
@Component
class IncomingMessages implements Jobs.Handler<IncomingMessages.Payload> {

    static final String KIND = "connection.message";

    record Payload(UUID messageId) {}
    record View(UUID id, String service, String operation, String outsideId, String status, JsonNode shown, String error, OffsetDateTime at) {}
    private record Content(Map<String, Object> data, String feed) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ConnectionService connections;
    private final Syncs syncs;
    private final List<Connections.Receiver> receivers;
    private final Secrets secrets;
    private final JsonMapper json;
    private final Jobs jobs;

    IncomingMessages(DSLContext db, TransactionTemplate transaction, ConnectionService connections, Syncs syncs, List<Connections.Receiver> receivers, Secrets secrets, JsonMapper json, Jobs jobs) {
        this.db = db;
        this.transaction = transaction;
        this.connections = connections;
        this.syncs = syncs;
        this.receivers = receivers;
        this.secrets = secrets;
        this.json = json;
        this.jobs = jobs;
    }

    String greeted(UUID company, UUID id, Map<String, String> query) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            ConnectionService.Connection connection;
            try {
                connection = transaction.execute(s -> connections.byId(id));
            } catch (Problem e) {
                throw notOurs();
            }
            var answer = connection.active() && connection.connector().listens() ? connection.connector().greeted(query, connection.settings()) : null;
            if (answer == null) throw notOurs();
            return answer;
        }
    }

    /** The answer is the same for a wrong address and a wrong signature, so nobody learns which connections exist. */
    void take(UUID company, UUID id, Map<String, String> headers, byte[] body) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            ConnectionService.Connection connection;
            try {
                connection = transaction.execute(s -> connections.byId(id));
            } catch (Problem e) {
                throw notOurs();
            }
            if (!connection.active() || !connection.connector().listens()) throw notOurs();
            Connector.Message message;
            try {
                message = connection.connector().read(new Connector.Incoming(headers, body, connection.settings(), connection.live()));
                if (message.id() == null || message.id().isBlank() || message.id().length() > 300) throw new Connector.Refused("The message has no number");
            } catch (RuntimeException e) {
                transaction.executeWithoutResult(s -> db.execute("UPDATE platform.connection SET last_rejected_at = now() WHERE id = ?::uuid", id));
                throw notOurs();
            }
            transaction.executeWithoutResult(s -> {
                var data = message.data() == null ? Map.<String, Object>of() : message.data();
                var row = db.fetchOne("""
                        INSERT INTO platform.connection_message (company_id, connection_id, outside_id, operation, shown, content) VALUES (?::uuid, ?::uuid, ?, ?, ?::jsonb, ?)
                        ON CONFLICT (company_id, connection_id, outside_id) DO NOTHING RETURNING id
                        """, company, id, message.id(), message.operation(), json.writeValueAsString(ConnectionService.hide(data)),
                        secrets.encrypt(json.writeValueAsString(new Content(data, message.feed())).getBytes(StandardCharsets.UTF_8)));
                if (row != null) jobs.add(KIND, new Payload(row.get(0, UUID.class)));
            });
        }
    }

    private static Problem notOurs() { return Problem.notAllowed("This message was not accepted."); }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        try {
            transaction.executeWithoutResult(s -> {
                var row = db.fetchSingle("SELECT connection_id, operation, outside_id, content, status FROM platform.connection_message WHERE id = ?::uuid FOR UPDATE", payload.messageId());
                if (row.get(4, String.class).equals("done")) return;
                var connection = connections.byId(row.get(0, UUID.class));
                Content content = json.readValue(secrets.decrypt(row.get(3, byte[].class)), new TypeReference<>() {});
                var arrived = new Connections.Arrived(payload.messageId(), connection.kind(), row.get(1, String.class), row.get(2, String.class), content.data());
                receivers.stream().filter(r -> r.kind() == connection.kind()).forEach(r -> r.arrived(arrived));
                if (content.feed() != null) syncs.changed(connection.id(), content.feed());
                db.execute("UPDATE platform.connection_message SET status = 'done', content = NULL, error = NULL, finished_at = now() WHERE id = ?::uuid", payload.messageId());
            });
        } catch (RuntimeException e) {
            var text = e instanceof Problem ? e.getMessage() : "Something went wrong here (" + e.getClass().getSimpleName() + ").";
            transaction.executeWithoutResult(s -> db.execute("UPDATE platform.connection_message SET status = 'failed', error = ? WHERE id = ?::uuid", text, payload.messageId()));
            throw e;
        }
    }

    List<View> list() {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> db.resultQuery("SELECT id, connection_id, operation, outside_id, status, shown::text, error, received_at FROM platform.connection_message ORDER BY id DESC LIMIT 100")
                .fetch(r -> new View(r.get(0, UUID.class), connections.name(r.get(1, UUID.class)), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class),
                        json.readTree(r.get(5, String.class)), r.get(6, String.class), r.get(7, OffsetDateTime.class))));
    }

    List<UUID> failed() {
        return transaction.execute(s -> db.fetch("SELECT id FROM platform.connection_message WHERE status = 'failed' ORDER BY id DESC LIMIT 1000").getValues(0, UUID.class));
    }
}
