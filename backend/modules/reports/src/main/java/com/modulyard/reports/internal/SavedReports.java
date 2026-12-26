package com.modulyard.reports.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.reports.ReportFiles;
import com.modulyard.reports.internal.Builder.Definition;
import com.modulyard.reports.internal.Builder.Made;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Reports people built: private, or shared with everyone who may see the records in them. */
@RestController
@RequestMapping("/api/saved-reports")
class SavedReports {

    record Saved(UUID id, String name, String about, boolean mine, String owner, boolean shared, int version, Definition definition) {}
    record Change(@NotBlank(message = "Enter a name.") @Size(max = 120, message = "Use at most 120 characters.") String name, @Size(max = 500, message = "Use at most 500 characters.") String about,
            boolean shared, @NotNull(message = "Build the report first.") Definition definition, int version) {}

    private static final String SELECT = "SELECT r.id, r.name, r.about, r.owner_id, u.name, r.shared, r.version, r.definition::text FROM reports.saved_report r JOIN platform.app_user u ON u.id = r.owner_id WHERE (r.owner_id = ?::uuid OR r.shared)";

    private final DSLContext db;
    private final JsonMapper json;
    private final Builder builder;
    private final ReportFiles files;
    private final TransactionTemplate transaction;

    SavedReports(DSLContext db, JsonMapper json, Builder builder, ReportFiles files, TransactionTemplate transaction) {
        this.db = db;
        this.json = json;
        this.builder = builder;
        this.files = files;
        this.transaction = transaction;
    }

    private Saved read(org.jooq.Record r) {
        return new Saved(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class).equals(Actor.current().userId()), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, Integer.class), json.readValue(r.get(7, String.class), Definition.class));
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Saved> all() {
        var actor = Actor.current();
        actor.requireCompany();
        return db.fetch(SELECT + " ORDER BY lower(r.name), r.id", actor.userId()).map(this::read).stream().filter(s -> actor.can(s.definition().source() + ".view")).toList();
    }

    /** Opens its own transaction, as the report itself is made outside of one. */
    @GetMapping("/{id}")
    public Saved one(@PathVariable UUID id) {
        return transaction.execute(t -> find(id));
    }

    private Saved find(UUID id) {
        var row = db.fetchOne(SELECT + " AND r.id = ?::uuid", Actor.current().userId(), id);
        if (row == null) throw Problem.notFound();
        var saved = read(row);
        Actor.current().require(saved.definition().source() + ".view");
        return saved;
    }

    @PostMapping("/try")
    Made preview(@RequestBody Definition definition) { return builder.make(definition); }

    @PostMapping
    @Transactional
    public Saved add(@Valid @RequestBody Change change) {
        check(change);
        var id = db.fetchSingle("INSERT INTO reports.saved_report (company_id, name, about, owner_id, shared, definition) VALUES (?::uuid, ?, ?, ?::uuid, ?, ?::jsonb) RETURNING id",
                Actor.current().requireCompany(), change.name().strip(), change.about(), Actor.current().userId(), change.shared(), json.writeValueAsString(change.definition())).get(0, UUID.class);
        return one(id);
    }

    @PutMapping("/{id}")
    @Transactional
    public Saved change(@PathVariable UUID id, @Valid @RequestBody Change change) {
        if (!one(id).mine()) throw Problem.notAllowed("This report belongs to somebody else. Save your own copy instead.");
        check(change);
        int done = db.execute("UPDATE reports.saved_report SET name = ?, about = ?, shared = ?, definition = ?::jsonb, version = version + 1, changed_at = now() WHERE id = ?::uuid AND version = ?",
                change.name().strip(), change.about(), change.shared(), json.writeValueAsString(change.definition()), id, change.version());
        if (done == 0) throw Problem.conflict("This report was changed in another window. Reload it first.");
        return one(id);
    }

    private static void check(Change change) {
        if (change.shared()) Actor.current().require(ReportsModule.SHARE);
        if (change.definition().source() == null) throw Problem.invalidField("source", "Choose what the report is about.");
        Actor.current().require(change.definition().source() + ".view");
        if (!change.definition().adds() && change.definition().columns().isEmpty()) throw Problem.invalid("Choose columns, or something to add up.");
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void remove(@PathVariable UUID id) {
        if (!one(id).mine()) throw Problem.notAllowed("Only the owner of this report can remove it.");
        if (db.fetchOne("SELECT 1 FROM reports.schedule WHERE saved_id = ?::uuid LIMIT 1", id) != null) throw Problem.conflict("This report is sent by email. Stop that first.");
        db.execute("DELETE FROM reports.saved_report WHERE id = ?::uuid", id);
    }

    /** @param preset another period than the one it was saved with */
    @GetMapping("/{id}/made")
    Made made(@PathVariable UUID id, @RequestParam(required = false) String preset, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        return builder.make(one(id).definition().during(preset, from, to));
    }

    @GetMapping("/{id}/file")
    ResponseEntity<byte[]> file(@PathVariable UUID id, @RequestParam String format, @RequestParam(required = false) String preset, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        var name = one(id).name();
        var made = made(id, preset, from, to);
        boolean pdf = format.equalsIgnoreCase("pdf"), excel = !format.equalsIgnoreCase("csv");
        var kind = pdf ? ContentDisposition.inline() : ContentDisposition.attachment();
        return ResponseEntity.ok().contentType(pdf ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, kind.filename(name + (pdf ? ".pdf" : excel ? ".xlsx" : ".csv"), StandardCharsets.UTF_8).build().toString())
                .body(pdf ? files.pdf(name, dates(made), made.result()) : files.table(made.result(), excel));
    }

    static List<LocalDate> dates(Made made) { return Stream.of(made.from() == null ? null : made.from(), made.to()).filter(java.util.Objects::nonNull).toList(); }
}
