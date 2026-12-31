package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.APPLICANT;
import static com.modulyard.hr.Hr.OPENING;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Hiring for the people inside, and the jobs page for everybody else. */
@RestController
class HiringController {

    record Step(String state, long people) {}
    record Overview(String page, List<Step> steps) {}
    record Answer(Integer score, String opinion, String reason) {}
    record Job(UUID id, String name, String department, String place, String kind, String pay, LocalDate closesOn, String about) {}
    record JobsPage(String company, List<Job> jobs) {}

    private final DSLContext db;
    private final Hiring hiring;
    private final Records records;
    private final Company.Current companies;
    private final TransactionTemplate transaction;
    private final Throttle throttle;

    HiringController(DSLContext db, Hiring hiring, Records records, Company.Current companies, TransactionTemplate transaction, Throttle throttle) {
        this.db = db;
        this.hiring = hiring;
        this.records = records;
        this.companies = companies;
        this.transaction = transaction;
        this.throttle = throttle;
    }

    @GetMapping("/api/hr/openings/{id}")
    @Transactional(readOnly = true)
    public Overview overview(@PathVariable UUID id) {
        var opening = records.get(OPENING, id);
        Actor.current().require(APPLICANT + ".view");
        return new Overview(opening.is("state", "OPEN") && Boolean.TRUE.equals(opening.get("onPage")) ? "/jobs/" + Actor.current().requireCompany() + "/" + id : null,
                db.resultQuery("SELECT state, count(*) FROM hr.applicant WHERE opening_id = ?::uuid AND archived_at IS NULL GROUP BY 1", id).fetch(r -> new Step(r.get(0, String.class), r.get(1, Long.class))));
    }

    @GetMapping("/api/hr/applicants/{id}")
    @Transactional(readOnly = true)
    public Hiring.Details applicant(@PathVariable UUID id) {
        records.get(APPLICANT, id);
        return hiring.details(id);
    }

    @PostMapping("/api/hr/applicants/{id}/files")
    @Transactional
    public void addFile(@PathVariable UUID id, @RequestParam MultipartFile file) throws IOException {
        Actor.current().require(APPLICANT + ".edit");
        records.lock(APPLICANT, id);
        hiring.keep(id, Hiring.file(file.getOriginalFilename(), file.getBytes()));
    }

    @DeleteMapping("/api/hr/applicants/{id}/files/{file}")
    @Transactional
    public void removeFile(@PathVariable UUID id, @PathVariable UUID file) {
        Actor.current().require(APPLICANT + ".edit");
        records.lock(APPLICANT, id);
        hiring.removeFile(id, file);
    }

    @GetMapping("/api/hr/applicants/{id}/files/{file}")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> file(@PathVariable UUID id, @PathVariable UUID file) {
        records.get(APPLICANT, id);
        return show(hiring.content(id, file));
    }

    @GetMapping("/api/hr/interviews/{id}")
    @Transactional(readOnly = true)
    public Hiring.Interview interview(@PathVariable UUID id) {
        Actor.current().requireCompany();
        return hiring.interview(id);
    }

    @GetMapping("/api/hr/interviews/{id}/files/{file}")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> interviewFile(@PathVariable UUID id, @PathVariable UUID file) {
        Actor.current().requireCompany();
        return show(hiring.interviewFile(id, file));
    }

    @PostMapping("/api/hr/interviews/{id}/answer")
    @Transactional
    public void answer(@PathVariable UUID id, @RequestBody Answer answer) {
        Actor.current().requireCompany();
        hiring.answer(id, answer.score(), answer.opinion(), answer.reason());
    }

    private static ResponseEntity<byte[]> show(Hiring.Content file) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType())).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'").header("X-Content-Type-Options", "nosniff").body(file.content());
    }

    // ---- the jobs page

    private <T> T in(UUID company, String action, HttpServletRequest request, Supplier<T> work) {
        throttle.use("jobs " + action, request.getRemoteAddr());
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                var off = db.fetchOne("SELECT 'hr' = ANY(modules_off) OR trial_of IS NOT NULL FROM platform.company WHERE id = ?::uuid", company);
                if (off == null || off.get(0, Boolean.class)) throw Problem.notFound();
                return work.get();
            });
        }
    }

    private List<Job> jobs() {
        return db.resultQuery("""
                SELECT o.id, o.name, d.name, b.name, o.kind, o.pay, o.closes_on, o.about FROM hr.opening o LEFT JOIN platform.department d ON d.id = o.department_id LEFT JOIN platform.branch b ON b.id = o.branch_id
                 WHERE o.state = 'OPEN' AND o.on_page AND o.archived_at IS NULL AND coalesce(o.closes_on >= ?::date, true) ORDER BY o.opened_on DESC, o.name""", companies.get().today())
                .fetch(r -> new Job(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, String.class)));
    }

    @GetMapping("/api/open/jobs/{company}")
    public JobsPage page(@PathVariable UUID company, HttpServletRequest request) {
        return in(company, "view", request, () -> {
            if (db.fetchOne("SELECT 1 FROM hr.opening WHERE on_page AND state <> 'DRAFT' LIMIT 1") == null) throw Problem.notFound();
            return new JobsPage(companies.get().name(), jobs());
        });
    }

    /** @param website a trap: people do not see this field, but programs fill it in */
    @PostMapping("/api/open/jobs/{company}/{id}")
    public void apply(@PathVariable UUID company, @PathVariable UUID id, @RequestParam(defaultValue = "") String name, @RequestParam(defaultValue = "") String email, @RequestParam(defaultValue = "") String phone,
            @RequestParam(defaultValue = "") String letter, @RequestParam(defaultValue = "false") boolean agreed, @RequestParam(defaultValue = "") String website, @RequestParam(name = "file", required = false) List<MultipartFile> files, HttpServletRequest request) throws IOException {
        var kept = new ArrayList<Hiring.Content>();
        if (files != null) {
            if (files.size() > 3) throw Problem.invalidField("file", "Add at most three files.");
            for (var f : files) if (!f.isEmpty()) kept.add(Hiring.file(f.getOriginalFilename(), f.getBytes()));
        }
        in(company, "apply", request, () -> {
            if (!website.isBlank()) return null;
            if (jobs().stream().noneMatch(j -> j.id().equals(id))) throw Problem.conflict("This job is not open any more.");
            if (name.isBlank() || name.length() > 200) throw Problem.invalidField("name", "Enter your name.");
            if (email.length() > 254 || !email.strip().matches("[^\\s@<>\",;:]+@[^\\s@<>\",;:]+\\.[^\\s@<>\",;:]+")) throw Problem.invalidField("email", "Enter a complete email address.");
            if (phone.length() > 40) throw Problem.invalidField("phone", "This is too long.");
            if (letter.length() > 20_000) throw Problem.invalidField("letter", "Use at most 20,000 characters.");
            if (letter.isBlank() && kept.isEmpty()) throw Problem.invalidField("letter", "Write a few lines about yourself, or add your CV.");
            if (!agreed) throw Problem.invalidField("agreed", "We need your permission to keep what you send.");
            var mail = email.strip().toLowerCase(Locale.ROOT);
            // Sent twice by accident: the first one counts. The answer does not say so, as anybody can type any address.
            if (db.fetchOne("SELECT 1 FROM hr.applicant WHERE opening_id = ?::uuid AND lower(email) = ? AND state <> 'REFUSED' AND archived_at IS NULL LIMIT 1", id, mail) != null) return null;
            hiring.apply(id, name.strip(), mail, phone.isBlank() ? null : phone.strip(), letter.isBlank() ? null : letter.strip(), kept);
            return null;
        });
    }
}
