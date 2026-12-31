package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** What the screens of risk and compliance need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/risk")
class RiskController {

    record Said(String text, LocalDate on) {}
    record Outcome(boolean worked, String note) {}
    record Answers(List<Inspections.Given> answers) {}
    /** @param key made on the phone, so a picture that is sent twice is kept once; @param content base64 */
    record Picture(UUID key, UUID answerId, OffsetDateTime at, String content) {}
    record Phone(String company, LocalDate today, List<Inspections.Full> inspections) {}
    record ProofList(List<Proofs.View> files, boolean canAdd) {}

    private final Records records;
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final com.modulyard.platform.Company.Current companies;
    private final FileContents files;
    private final Proofs proofs;
    private final Duties duties;
    private final Licences licences;
    private final Inspections inspections;
    private final Cases cases;
    private final Ratings ratings;
    private final Audits audits;
    private final Settings settings;
    private final Access access;

    RiskController(Records records, DSLContext db, TransactionTemplate transaction, com.modulyard.platform.Company.Current companies, FileContents files, Proofs proofs, Duties duties, Licences licences, Inspections inspections, Cases cases, Ratings ratings, Audits audits, Settings settings, Access access) {
        this.records = records;
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.files = files;
        this.proofs = proofs;
        this.duties = duties;
        this.licences = licences;
        this.inspections = inspections;
        this.cases = cases;
        this.ratings = ratings;
        this.audits = audits;
        this.settings = settings;
        this.access = access;
    }

    private <T> T read(String type, UUID id, Function<Rec, T> work) { return transaction.execute(t -> work.apply(records.get(type, id))); }
    private void change(String type, UUID id, Consumer<Rec> work) { transaction.executeWithoutResult(t -> work.accept(records.lock(type, id))); }

    // ---- proof

    @GetMapping("/proof/of/{type}/{id}")
    ProofList proof(@PathVariable String type, @PathVariable UUID id) {
        Proofs.type(type);
        return read(type, id, r -> new ProofList(proofs.of(type, id), !r.archived() && Actor.current().can(type + ".edit") && !(type.equals(INSPECTION) && !r.is("state", "OPEN"))));
    }

    @PostMapping("/proof/of/{type}/{id}")
    void addProof(@PathVariable String type, @PathVariable UUID id, @RequestParam MultipartFile file, @RequestParam(required = false) String note) throws Exception {
        Proofs.type(type);
        proofs.keep(Proofs.file(UUID.randomUUID(), file.getOriginalFilename(), file.getBytes()), f -> {
            var r = records.lock(type, id);
            access.edit(type, r);
            if (type.equals(INSPECTION) && !r.is("state", "OPEN")) throw Problem.conflict("This inspection is finished. It stays as it was.");
            proofs.add(f, type, id, null, note, null);
        });
    }

    @GetMapping("/proof/{id}")
    ResponseEntity<InputStreamResource> open(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean preview) {
        var file = transaction.execute(t -> proofs.find(id));
        boolean inline = preview && (file.type().startsWith("image/") || file.type().equals("application/pdf"));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.type())).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; frame-ancestors 'self'").header("X-Frame-Options", "SAMEORIGIN")
                .body(new InputStreamResource(files.open(Actor.current().requireCompany(), id)));
    }

    // ---- duties and licences

    @GetMapping("/tasks/{id}")
    Duties.View task(@PathVariable UUID id) { return read(TASK, id, duties::view); }

    @PostMapping("/tasks/{id}/finish")
    void finishTask(@PathVariable UUID id, @RequestBody Said s) { change(TASK, id, t -> duties.finish(t, s.text())); }

    @PostMapping("/tasks/{id}/excuse")
    void excuse(@PathVariable UUID id, @RequestBody Said s) { change(TASK, id, t -> duties.excuse(t, s.text())); }

    @GetMapping("/licences/{id}")
    Licences.View licence(@PathVariable UUID id) { return read(LICENCE, id, licences::view); }

    @PostMapping("/licences/{id}/renew")
    void renew(@PathVariable UUID id, @RequestParam MultipartFile file, @RequestParam(required = false) String number, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate validFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate validUntil, @RequestParam(required = false) String note) throws Exception {
        proofs.keep(Proofs.file(UUID.randomUUID(), file.getOriginalFilename(), file.getBytes()), f -> licences.renew(records.lock(LICENCE, id), new Licences.Renewal(number, validFrom, validUntil, note), f));
    }

    // ---- inspections

    /** Everything the phone keeps to go on without a connection. */
    @GetMapping("/phone")
    Phone phone() {
        return transaction.execute(t -> new Phone(companies.get().name(), companies.get().today(), inspections.mine()));
    }

    @GetMapping("/inspections/{id}")
    Inspections.Full inspection(@PathVariable UUID id) { return read(INSPECTION, id, inspections::full); }

    @PostMapping("/inspections/{id}/answers")
    void answer(@PathVariable UUID id, @RequestBody Answers a) {
        if (a.answers() == null || a.answers().size() > 500) throw Problem.invalid("Send at most 500 answers at once.");
        change(INSPECTION, id, r -> inspections.answer(r, a.answers()));
    }

    @PostMapping("/inspections/{id}/photos")
    void photo(@PathVariable UUID id, @RequestBody Picture p) {
        if (p.key() == null || p.answerId() == null || p.content() == null) throw Problem.invalid("Every picture needs a key, a question and its contents.");
        if (p.content().length() > 8_000_000) throw Problem.invalidField("content", "This picture is too large.");
        // Checked here first, so sending it again does not touch the picture that arrived already.
        if (arrived(p.key(), id)) return;
        byte[] content;
        try {
            content = Base64.getDecoder().decode(p.content());
        } catch (IllegalArgumentException e) {
            throw Problem.invalidField("content", "This is not a picture.");
        }
        proofs.keep(Proofs.file(UUID.randomUUID(), "photo.jpg", content), f -> {
            inspections.pictureFor(records.lock(INSPECTION, id), p.answerId());
            // The inspection is ours now, so the same picture cannot arrive at the same moment.
            if (db.execute("INSERT INTO risk.reminder (company_id, record_id, kind, due_on) VALUES (?::uuid, ?::uuid, 'PICTURE', DATE '1970-01-01') ON CONFLICT DO NOTHING", Actor.current().requireCompany(), p.key()) == 0) throw Problem.conflict("This picture arrived already.");
            proofs.add(f, INSPECTION, id, p.answerId(), null, p.at());
        });
    }

    private boolean arrived(UUID key, UUID inspection) {
        return read(INSPECTION, inspection, r -> db.fetchOne("SELECT 1 FROM risk.reminder WHERE record_id = ?::uuid AND kind = 'PICTURE' LIMIT 1", key) != null);
    }

    @PostMapping("/inspections/{id}/finish")
    void finishInspection(@PathVariable UUID id, @RequestBody Said s) { transaction.executeWithoutResult(t -> inspections.finish(id, s.text())); }

    // ---- actions, risks and audits

    @GetMapping("/actions/of/{type}/{id}")
    List<Cases.Line> actions(@PathVariable String type, @PathVariable UUID id) {
        return read(type, id, r -> Actor.current().can(ACTION + ".view") ? cases.of(type, id) : List.<Cases.Line>of());
    }

    @GetMapping("/actions/{id}")
    Cases.ActionView action(@PathVariable UUID id) { return read(ACTION, id, cases::view); }

    @PostMapping("/actions/{id}/finish")
    void finishAction(@PathVariable UUID id, @RequestBody Said s) { change(ACTION, id, r -> cases.finish(r, s.text(), s.on())); }

    @PostMapping("/actions/{id}/confirm")
    void confirm(@PathVariable UUID id, @RequestBody Outcome o) { change(ACTION, id, r -> cases.confirm(r, o.worked(), o.note())); }

    @PostMapping("/actions/{id}/cancel")
    void cancel(@PathVariable UUID id, @RequestBody Said s) { change(ACTION, id, r -> cases.cancel(r, s.text())); }

    @GetMapping("/risks/{id}")
    Ratings.View risk(@PathVariable UUID id) { return read(RISK, id, ratings::view); }

    @PostMapping("/risks/{id}/review")
    void review(@PathVariable UUID id, @RequestBody Ratings.Review v) { change(RISK, id, r -> ratings.review(r, v)); }

    @GetMapping("/map")
    Ratings.Map5 map(@RequestParam(defaultValue = "false") boolean before) { return transaction.execute(t -> ratings.map(before)); }

    @GetMapping("/audits/{id}")
    Audits.View audit(@PathVariable UUID id) { return read(AUDIT, id, audits::view); }

    @PostMapping("/audits/{id}/report")
    void report(@PathVariable UUID id, @RequestBody Said s) { audits.report(id, s.text()); }

    // ---- settings

    @GetMapping("/settings")
    Settings.View settings() {
        Actor.current().require(RiskTypes.SETTINGS);
        return transaction.execute(t -> settings.view());
    }

    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) {
        Actor.current().require(RiskTypes.SETTINGS);
        transaction.executeWithoutResult(t -> settings.save(v));
    }
}
