package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.internal.access.PlatformModule;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.access.Secrets;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.internal.transfer.Tables;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Lists of ours that go out: another system reads them at a secret address, or we put them on the file server. Another Modulyard can follow one with "List at a web address". */
@RestController
class ListsOut implements Jobs.Handler<ListsOut.Payload>, Daily {

    static final String KIND = "connection.list-out";
    private static final int MOST_ROWS = 20_000;

    record Payload(UUID id, OffsetDateTime planned) {}
    /** @param place address or files; the rest of the last three is only for files */
    record Setup(String title, String recordType, List<String> fields, Records.Query query, String format, String place, String fileName, Integer everyMinutes) {}
    record View(UUID id, String title, String recordType, List<String> fields, String format, String place, String address, String fileName, Integer everyMinutes, OffsetDateTime nextAt,
                OffsetDateTime lastAt, Integer lastRows, String lastError) {}
    private record Out(UUID id, String title, String type, List<String> fields, Records.Query query, String format, String fileName, Integer every, OffsetDateTime nextAt) {}
    private record Made(byte[] content, int rows) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final RecordFields fields;
    private final Connections connections;
    private final Secrets secrets;
    private final com.modulyard.platform.Throttle limit;
    private final JsonMapper json;
    private final com.modulyard.platform.History history;
    private final String webUrl;

    ListsOut(DSLContext db, TransactionTemplate transaction, Records records, RecordFields fields, Connections connections, Secrets secrets, com.modulyard.platform.Throttle limit, JsonMapper json, com.modulyard.platform.History history,
             @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.fields = fields;
        this.connections = connections;
        this.secrets = secrets;
        this.limit = limit;
        this.json = json;
        this.history = history;
        this.webUrl = webUrl.replaceAll("/+$", "");
    }

    @GetMapping("/api/connections/lists-out")
    List<View> list() {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> db.fetch("""
                SELECT id, title, record_type, fields, format, place, token, file_name, every_minutes, next_at, last_at, last_rows, last_error FROM platform.list_out WHERE active ORDER BY id
                """).map(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), List.of(r.get(3, String[].class)), r.get(4, String.class), r.get(5, String.class),
                        r.get(6) == null ? null : address(new String(secrets.decrypt(r.get(6, byte[].class)), StandardCharsets.UTF_8)), r.get(7, String.class), r.get(8, Integer.class), r.get(9, OffsetDateTime.class),
                        r.get(10, OffsetDateTime.class), r.get(11, Integer.class), r.get(12, String.class))));
    }

    private String address(String token) { return webUrl + "/api/open/lists/" + token; }

    @PostMapping("/api/connections/lists-out")
    Map<String, UUID> add(@RequestBody Setup setup) {
        var actor = Actor.current();
        actor.require(PlatformModule.MANAGE_CONNECTIONS);
        // Later it works without a person, so whoever makes it must be allowed to take all of these records out now.
        if (setup.recordType() == null || actor.require(setup.recordType() + ".export") != Scope.ALL || actor.require(setup.recordType() + ".view") != Scope.ALL)
            throw Problem.notAllowed("You need the right to export all of these records.");
        if (setup.title() == null || setup.title().isBlank() || setup.title().length() > 120) throw Problem.invalidField("title", "Give it a name of at most 120 letters.");
        boolean table = "csv".equals(setup.format());
        if (!table && !"json".equals(setup.format())) throw Problem.invalidField("format", "Choose CSV or JSON.");
        boolean files = "files".equals(setup.place());
        if (!files && !"address".equals(setup.place())) throw Problem.invalidField("place", "Choose where it goes.");
        if (files) {
            if (setup.fileName() == null || !setup.fileName().matches("[\\p{L}\\p{N} ._-]{1,100}") || setup.fileName().startsWith(".")) throw Problem.invalidField("fileName", "Give a file name without folders, such as prices.csv.");
            if (setup.everyMinutes() == null || setup.everyMinutes() < 60 || setup.everyMinutes() > 10_080) throw Problem.invalidField("everyMinutes", "Choose between an hour and a week.");
        }
        return transaction.execute(s -> {
            if (files && !connections.ready(Connector.Kind.FILES)) throw Problem.invalidField("place", "Connect a file server first.");
            var visible = fields.visible(setup.recordType());
            var names = setup.fields() == null ? List.<String>of() : setup.fields().stream().distinct().toList();
            if (names.isEmpty()) throw Problem.invalidField("fields", "Choose at least one field.");
            for (var name : names) if (visible.stream().noneMatch(f -> f.name().equals(name) && !(table && f.kind() == Field.Kind.LINES))) throw Problem.invalidField("fields", "This list has no field called " + name + ".");
            var query = setup.query() == null ? Records.Query.all() : setup.query();
            var kept = new Records.Query(query.search(), query.filters() == null ? List.of() : query.filters(), query.sort(), query.archived(), 0, 500);
            if (records.find(setup.recordType(), kept).total() > MOST_ROWS) throw Problem.invalid("A list can have at most 20,000 rows. Add a filter first.");
            var token = files ? null : token();
            var id = db.fetchSingle("""
                    INSERT INTO platform.list_out (company_id, title, record_type, fields, query, format, place, token_hash, token, file_name, every_minutes, made_by)
                    VALUES (?::uuid, ?, ?, ?::text[], ?::jsonb, ?, ?, ?, ?, ?, ?, ?::uuid) RETURNING id
                    """, actor.companyId(), setup.title().strip(), setup.recordType(), names.toArray(String[]::new), json.writeValueAsString(kept), setup.format(), setup.place(), token == null ? null : Secrets.hash(token),
                    token == null ? null : secrets.encrypt(token.getBytes(StandardCharsets.UTF_8)), files ? setup.fileName() : null, files ? setup.everyMinutes() : null, actor.userId()).get(0, UUID.class);
            if (files) plan(id, OffsetDateTime.now());
            history.add("connection.list-out", id, "created");
            return Map.of("id", id);
        });
    }

    private String token() {
        var company = Actor.current().requireCompany();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(48).putLong(company.getMostSignificantBits()).putLong(company.getLeastSignificantBits()).put(secrets.bytes(32)).array());
    }

    /** The old address stops at once. */
    @PostMapping("/api/connections/lists-out/{id}/address")
    void another(@PathVariable UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        transaction.executeWithoutResult(s -> {
            var token = token();
            if (db.execute("UPDATE platform.list_out SET token_hash = ?, token = ? WHERE id = ?::uuid AND active AND place = 'address'", Secrets.hash(token), secrets.encrypt(token.getBytes(StandardCharsets.UTF_8)), id) == 0) throw Problem.notFound();
            history.add("connection.list-out", id, "changed");
        });
    }

    @PostMapping("/api/connections/lists-out/{id}/now")
    void now(@PathVariable UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        transaction.executeWithoutResult(s -> {
            if (db.fetchOne("SELECT 1 FROM platform.list_out WHERE id = ?::uuid AND active AND place = 'files' FOR UPDATE", id) == null) throw Problem.notFound();
            plan(id, OffsetDateTime.now());
        });
    }

    @DeleteMapping("/api/connections/lists-out/{id}")
    void stop(@PathVariable UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        transaction.executeWithoutResult(s -> {
            if (db.execute("UPDATE platform.list_out SET active = false, next_at = NULL WHERE id = ?::uuid AND active", id) == 0) throw Problem.notFound();
            history.add("connection.list-out", id, "stopped");
        });
    }

    @GetMapping("/api/open/lists/{token}")
    ResponseEntity<byte[]> read(@PathVariable String token, HttpServletRequest request) {
        limit.use("open list", request.getRemoteAddr());
        UUID company;
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(token));
            if (bytes.remaining() != 48) throw Problem.notFound();
            company = new UUID(bytes.getLong(), bytes.getLong());
        } catch (IllegalArgumentException e) {
            throw Problem.notFound();
        }
        try (var ignored = Actor.enter(Actor.system(company))) {
            var out = transaction.execute(s -> one("token_hash = ? AND active", Secrets.hash(token)));
            var made = make(out);
            boolean table = out.format().equals("csv");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(table ? new MediaType("text", "csv", StandardCharsets.UTF_8) : MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(out.type().replace('.', '-') + "." + out.format()).build().toString()).body(made.content());
        }
    }

    private Out one(String where, Object value) {
        var out = db.resultQuery("SELECT id, title, record_type, fields, query::text, format, file_name, every_minutes, next_at FROM platform.list_out WHERE " + where, value)
                .fetchOne(r -> new Out(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), List.of(r.get(3, String[].class)), json.readValue(r.get(4, String.class), Records.Query.class), r.get(5, String.class),
                        r.get(6, String.class), r.get(7, Integer.class), r.get(8, OffsetDateTime.class)));
        if (out == null) throw Problem.notFound();
        return out;
    }

    /** What went wrong is kept with the list, so its owner sees it. */
    private Made make(Out out) {
        try {
            var made = transaction.execute(s -> write(out));
            transaction.executeWithoutResult(s -> db.execute("UPDATE platform.list_out SET last_at = now(), last_rows = ?, last_error = NULL WHERE id = ?::uuid", made.rows(), out.id()));
            return made;
        } catch (Problem e) {
            failed(out.id(), e.getMessage());
            throw e;
        }
    }

    private void failed(UUID id, String why) {
        transaction.executeWithoutResult(s -> db.execute("UPDATE platform.list_out SET last_at = now(), last_error = ? WHERE id = ?::uuid", why, id));
    }

    private Made write(Out out) {
        // A field that was removed since then is left out.
        var all = fields.visible(out.type());
        var chosen = out.fields().stream().flatMap(name -> all.stream().filter(f -> f.name().equals(name))).toList();
        var rows = new ArrayList<Rec>();
        for (int page = 0; ; page++) {
            var q = out.query();
            var found = records.find(out.type(), new Records.Query(q.search(), q.filters(), q.sort(), q.archived(), page, 500));
            if (found.total() > MOST_ROWS) throw Problem.invalid("The list has more than 20,000 rows. Make one with a filter.");
            rows.addAll(found.rows());
            if (found.rows().size() < 500) break;
        }
        var stream = new ByteArrayOutputStream();
        if (out.format().equals("json")) {
            boolean lines = chosen.stream().anyMatch(f -> f.kind() == Field.Kind.LINES);
            stream.writeBytes(json.writeValueAsBytes(Map.of("list", out.title(), "data", rows.stream().map(row -> item(chosen, lines ? records.get(out.type(), row.id()) : row)).toList())));
        } else {
            var titles = new ArrayList<>(List.of("Id"));
            chosen.forEach(f -> titles.add(f.title()));
            var waiting = new java.util.concurrent.atomic.AtomicReference<>(rows.stream().map(row -> {
                var cells = new ArrayList<Object>(List.of(row.id()));
                for (var f : chosen) {
                    var value = f.kind() == Field.Kind.LINK ? row.labels().get(f.name()) : row.get(f.name());
                    cells.add(value instanceof Boolean yes ? yes ? "Yes" : "No" : value instanceof String[] tags ? String.join(", ", tags) : value);
                }
                return (List<Object>) cells;
            }).toList());
            try {
                Tables.write(false, titles, () -> waiting.getAndSet(List.of()), stream);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        return new Made(stream.toByteArray(), rows.size());
    }

    private Map<String, Object> item(List<Field> chosen, Rec row) {
        var item = new LinkedHashMap<String, Object>();
        item.put("id", row.id());
        for (var f : chosen) switch (f.kind()) {
            case LINK -> item.put(f.name(), link(row.get(f.name()), row.labels().get(f.name())));
            case LINES -> item.put(f.name(), row.lines(f.name()).stream().map(line -> {
                var one = new LinkedHashMap<String, Object>();
                for (var l : f.lines()) one.put(l.name(), l.kind() == Field.Kind.LINK ? link(line.get(l.name()), (String) line.get(l.name() + "Label")) : line.get(l.name()));
                return one;
            }).toList());
            default -> item.put(f.name(), row.get(f.name()));
        }
        return item;
    }

    private static Map<String, Object> link(Object id, String name) {
        if (id == null) return null;
        var link = new LinkedHashMap<String, Object>();
        link.put("id", id);
        link.put("name", name);
        return link;
    }

    // To the file server

    private void plan(UUID id, OffsetDateTime when) {
        var at = when.truncatedTo(ChronoUnit.MILLIS);
        db.execute("UPDATE platform.list_out SET next_at = ?::timestamptz WHERE id = ?::uuid", at, id);
        db.execute("INSERT INTO platform.job (company_id, kind, payload, run_at) VALUES (?::uuid, ?, ?::jsonb, ?::timestamptz)", Actor.current().requireCompany(), KIND, json.writeValueAsString(new Payload(id, at)), at);
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        var out = transaction.execute(s -> {
            var one = db.fetchOne("SELECT next_at FROM platform.list_out WHERE id = ?::uuid AND active FOR UPDATE", payload.id());
            // Only the newest plan counts. An older one was replaced.
            if (one == null || one.get(0) == null || !one.get(0, OffsetDateTime.class).isEqual(payload.planned())) return null;
            var found = one("id = ?::uuid", payload.id());
            plan(found.id(), OffsetDateTime.now().plusMinutes(found.every()));
            return found;
        });
        if (out == null) return;
        try {
            var made = make(out);
            connections.ask(Connector.Kind.FILES, "put", Map.of("name", out.fileName(), "content", Base64.getEncoder().encodeToString(made.content())));
        } catch (Problem e) {
            failed(out.id(), e.getMessage());
        }
    }

    /** Puts back a plan that was lost, for example when a job failed for good. */
    @Override
    public void run(LocalDate today) {
        for (var out : db.fetch("SELECT id FROM platform.list_out WHERE active AND place = 'files' AND next_at < now() - interval '1 hour' FOR UPDATE")) plan(out.get(0, UUID.class), OffsetDateTime.now());
    }
}
