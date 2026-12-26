package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Rooms for auditors: a secret address with chosen requirements and their proof, until a chosen day. We see what they opened. */
@Configuration
class Rooms {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int CODE = 32;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final String webUrl;

    Rooms(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Jobs jobs, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.webUrl = webUrl;
    }

    @Bean static PersonalData roomPersonalData() { return new PersonalData(PersonalData.Place.of("Rooms for auditors", "risk.room").where("lower(t.email) = who.email").erase("auditor = 'Erased person', email = 'erased@example.invalid', state = 'CLOSED', token_hash = NULL")); }

    @Bean
    RecordType auditorRoom() {
        return new RecordType(ROOM, "Room for an auditor", "Rooms for auditors", "risk.room", "name", Field.text("name", "What it is for").asRequired().searchable(), Field.text("auditor", "Who comes in").asRequired().searchable(), Field.of("email", "Their email", Kind.EMAIL).asRequired(),
                Field.of("endsOn", "Open until", Kind.DATE).asRequired(), Field.choice("state", "State", "CLOSED", "Closed", "OPEN", "Open").asReadOnly(),
                Field.lines("requirements", "What they see, with all proof", "risk.room_requirement", Field.link("requirementId", "Requirement", REQUIREMENT).asRequired()), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-endsOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "OPEN") ? Optional.of("Close the room to change it.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "OPEN")) throw Problem.conflict("Close the room first."); })
                .action(new Action("open", "Open and send the address", ROOM + ".edit", true, r -> r.is("state", "CLOSED"), this::open))
                .action(new Action("close", "Close", ROOM + ".edit", true, r -> r.is("state", "OPEN"), r -> {
                    db.execute("UPDATE risk.room SET token_hash = NULL, state = 'CLOSED' WHERE id = ?::uuid", r.id());
                    records.getObject().set(ROOM, r.id(), Map.of("state", "CLOSED"), "closed");
                }));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "CLOSED");
        if (d.date("endsOn") != null && d.date("endsOn").isAfter(companies.get().today().plusYears(1))) d.problem("endsOn", "Use at most one year.");
        if (d.lines("requirements").stream().map(l -> l.get("requirementId")).distinct().count() < d.lines("requirements").size()) d.problem("requirements", "Each requirement is needed once.");
    }

    private void open(Rec r) {
        if (r.date("endsOn").isBefore(companies.get().today())) throw Problem.conflict("Choose a day that is still to come first.");
        if (r.lines("requirements").isEmpty()) throw Problem.conflict("Choose what they may see first.");
        // Whoever opens it shows these requirements, so they must be allowed to see each one.
        for (var line : r.lines("requirements")) records.getObject().get(REQUIREMENT, (UUID) line.get("requirementId"));
        var company = Actor.current().requireCompany();
        var code = new byte[CODE];
        RANDOM.nextBytes(code);
        // The company comes first, so the row can be looked up inside that company like any other.
        var token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(16 + CODE).putLong(company.getMostSignificantBits()).putLong(company.getLeastSignificantBits()).put(code).array());
        db.execute("UPDATE risk.room SET token_hash = ?, state = 'OPEN' WHERE id = ?::uuid", hash(token), r.id());
        records.getObject().set(ROOM, r.id(), Map.of("state", "OPEN"), "opened, address sent to " + r.text("email"));
        jobs.add(Email.KIND, new Email(r.text("email"), r.text("name").replaceAll("\\s+", " "), "Hello " + r.text("auditor") + ",\n\nhere you find what you asked for. The page is open until " + companies.get().date(r.date("endsOn")) + ". Do not pass this address on.\n\n" + webUrl + "/auditor/" + token + "\n\n" + companies.get().name()));
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    record File(UUID id, String name, String about, LocalDate on, LocalDate until) {}
    record Shown(String name, String source, String state, String note, LocalDate reviewOn, List<File> files) {}
    record Room(String company, String name, String auditor, LocalDate until, List<Shown> requirements) {}
    record Visit(OffsetDateTime at, String file) {}

    @RestController
    static class Web {

        private static final int LOOKS = 300;

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Records records;
        private final Company.Current companies;
        private final FileContents contents;
        private final Throttle throttle;

        Web(DSLContext db, TransactionTemplate transaction, Records records, Company.Current companies, FileContents contents, Throttle throttle) {
            this.db = db;
            this.transaction = transaction;
            this.records = records;
            this.companies = companies;
            this.contents = contents;
            this.throttle = throttle;
        }

        @GetMapping("/api/risk/rooms/{id}/visits")
        List<Visit> visits(@PathVariable UUID id) {
            return transaction.execute(t -> {
                records.get(ROOM, id);
                return db.fetch("SELECT at, file FROM risk.room_visit WHERE room_id = ?::uuid ORDER BY at DESC, id DESC LIMIT 200", id).map(r -> new Visit(r.get(0, OffsetDateTime.class), r.get(1, String.class)));
            });
        }

        private <R> R inside(String token, HttpServletRequest request, java.util.function.Function<Rec, R> work) {
            throttle.use("auditor room", request.getRemoteAddr(), LOOKS);
            UUID company;
            try {
                var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(token));
                if (bytes.remaining() != 16 + CODE) throw Problem.notFound();
                company = new UUID(bytes.getLong(), bytes.getLong());
            } catch (IllegalArgumentException e) {
                throw Problem.notFound();
            }
            try (var ignored = Actor.enter(Actor.system(company))) {
                return transaction.execute(t -> {
                    var row = db.fetchOne("SELECT id FROM risk.room WHERE token_hash = ? AND state = 'OPEN' AND archived_at IS NULL AND EXISTS (SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'risk' = ANY(modules_off))", hash(token));
                    if (row == null) throw Problem.notFound();
                    var room = records.get(ROOM, row.get(0, UUID.class));
                    if (room.date("endsOn").isBefore(companies.get().today())) throw Problem.notFound();
                    return work.apply(room);
                });
            }
        }

        /** Proof of the requirement itself and of work that was done for it, and papers that show it is met. */
        private static final String FILES = """
                WITH seen AS (SELECT requirement_id AS id FROM risk.room_requirement WHERE parent_id = ?::uuid)
                SELECT s.id AS requirement, p.id, p.name, 'Proof' AS about, p.taken_at::date AS made, NULL::date AS until, p.type FROM seen s JOIN risk.proof p ON p.record_type = 'risk.requirement' AND p.record_id = s.id
                UNION ALL SELECT s.id, p.id, p.name, t.name, t.done_at::date, NULL, p.type FROM seen s JOIN risk.duty d ON d.requirement_id = s.id JOIN risk.task t ON t.duty_id = d.id AND t.state = 'DONE' JOIN risk.proof p ON p.record_type = 'risk.task' AND p.record_id = t.id
                UNION ALL SELECT s.id, f.id, f.name, a.name, f.created_at::date, a.valid_until, 'application/octet-stream' FROM seen s JOIN risk.paper_requirement q ON q.requirement_id = s.id JOIN risk.paper a ON a.id = q.parent_id AND a.archived_at IS NULL JOIN platform.stored_file f ON f.record_type = 'risk.paper' AND f.record_id = a.id
                """;

        @GetMapping("/api/open/auditor/{token}")
        ResponseEntity<Room> look(@PathVariable String token, HttpServletRequest request) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").body(inside(token, request, room -> {
                var files = new java.util.HashMap<UUID, List<File>>();
                for (var f : db.fetch("SELECT * FROM (" + FILES + ") x ORDER BY made DESC, id", room.id())) files.computeIfAbsent(f.get(0, UUID.class), k -> new ArrayList<>()).add(new File(f.get(1, UUID.class), f.get(2, String.class), f.get(3, String.class), f.get(4, LocalDate.class), f.get(5, LocalDate.class)));
                var shown = db.fetch("SELECT r.id, r.name, r.source, r.state, r.state_note, r.review_on FROM risk.room_requirement q JOIN risk.requirement r ON r.id = q.requirement_id WHERE q.parent_id = ?::uuid ORDER BY q.position", room.id())
                        .map(r -> new Shown(r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), files.getOrDefault(r.get(0, UUID.class), List.of())));
                visited(room, null);
                return new Room(companies.get().name(), room.text("name"), room.text("auditor"), room.date("endsOn"), shown);
            }));
        }

        private void visited(Rec room, String file) { db.execute("INSERT INTO risk.room_visit (company_id, room_id, file) VALUES (?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), room.id(), file); }

        @GetMapping("/api/open/auditor/{token}/files/{id}")
        ResponseEntity<InputStreamResource> file(@PathVariable String token, @PathVariable UUID id, HttpServletRequest request) {
            return inside(token, request, room -> {
                var f = db.fetchOne("SELECT name FROM (" + FILES + ") x WHERE id = ?::uuid LIMIT 1", room.id(), id);
                if (f == null) throw Problem.notFound();
                visited(room, f.get(0, String.class));
                // Always saved, never opened in the page, whatever kind of file it is.
                return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.get(0, String.class), StandardCharsets.UTF_8).build().toString()).body(new InputStreamResource(contents.open(Actor.current().requireCompany(), id)));
            });
        }
    }
}
