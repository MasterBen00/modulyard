package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.blank;
import static com.modulyard.pharmacy.internal.Care.with;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The page of a patient. The secret address alone shows nothing: the day of birth is asked each time, because this is about somebody's health. */
@RestController
@RequestMapping("/api/open/pharmacy/{company}/{key}")
class OpenPharmacy {

    record Hello(String company, boolean known) {}
    record Who(LocalDate bornOn) {}
    record Ask(LocalDate bornOn, UUID prescription, String text) {}
    record Medicine(String name, String dose) {}
    record Ready(String number, List<Medicine> medicines, String toPay, boolean controlled) {}
    /** @param canAsk more may be handed out; @param asked we know already */
    record Prescription(UUID id, String number, String doctor, LocalDate validUntil, LocalDate usedUp, List<Medicine> medicines, boolean canAsk, boolean asked, boolean busy) {}
    record Said(String about, String text, String answer, OffsetDateTime at) {}
    record Page(String company, String name, List<Ready> ready, List<Prescription> prescriptions, List<Said> questions) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Throttle throttle;
    private final Counter counter;

    OpenPharmacy(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Throttle throttle, Counter counter) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.throttle = throttle;
        this.counter = counter;
    }

    private <T> T work(UUID company, UUID key, HttpServletRequest request, Function<UUID, T> work) {
        throttle.use("medicine page", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'pharmacy' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                var p = db.fetchOne("SELECT p.id FROM pharmacy.page_key k JOIN pharmacy.patient p ON p.id = k.patient_id WHERE k.key = ?::uuid AND p.archived_at IS NULL", key);
                if (p == null) throw Problem.notFound();
                return work.apply(p.get(0, UUID.class));
            });
        }
    }
    /** Few guesses for each address, wherever they come from. */
    private void same(UUID patient, UUID key, LocalDate bornOn) {
        throttle.use("medicine birthday", key.toString(), 10);
        var known = db.fetchSingle("SELECT born_on FROM pharmacy.patient WHERE id = ?::uuid", patient).get(0, LocalDate.class);
        if (known == null || !known.equals(bornOn)) throw Problem.invalidField("bornOn", "This is not the day of birth that we know.");
        throttle.giveBack("medicine birthday", key.toString());
    }

    @GetMapping
    ResponseEntity<Hello> hello(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, key, request, p -> new Hello(companies.get().name(), db.fetchSingle("SELECT born_on FROM pharmacy.patient WHERE id = ?::uuid", p).get(0) != null)));
    }
    @PostMapping("/look")
    ResponseEntity<Page> look(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Who who, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, key, request, p -> {
            same(p, key, who.bornOn());
            db.execute("UPDATE pharmacy.page_key SET seen_at = now() WHERE key = ?::uuid", key);
            var today = companies.get().today();
            var ready = db.fetch("SELECT id FROM pharmacy.fill WHERE patient_id = ?::uuid AND state = 'READY' AND archived_at IS NULL ORDER BY id", p).getValues(0, UUID.class).stream().map(id -> {
                var f = records.get(FILL, id);
                var open = counter.toPay(f);
                return new Ready(f.text("number"), medicines("pharmacy.fill_line", id), open.signum() > 0 ? counter.money(open) : null, counter.controlled(f));
            }).toList();
            var prescriptions = db.fetch("SELECT r.id, r.number, d.name, r.valid_until, r.next_on, EXISTS (SELECT 1 FROM pharmacy.request q WHERE q.prescription_id = r.id AND q.state = 'NEW'), EXISTS (SELECT 1 FROM pharmacy.fill f WHERE f.prescription_id = r.id AND f.state IN ('PREPARING', 'READY')) FROM pharmacy.prescription r JOIN pharmacy.prescriber d ON d.id = r.prescriber_id WHERE r.patient_id = ?::uuid AND r.state = 'OPEN' AND r.archived_at IS NULL AND r.valid_until >= ?::date ORDER BY r.id DESC LIMIT 50", p, today)
                    .map(r -> new Prescription(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), medicines("pharmacy.prescription_line", r.get(0, UUID.class)), !r.get(5, Boolean.class) && !r.get(6, Boolean.class), r.get(5, Boolean.class), r.get(6, Boolean.class)));
            var questions = db.fetch("SELECT name, text, answer, created_at FROM pharmacy.request WHERE patient_id = ?::uuid AND archived_at IS NULL AND (text IS NOT NULL OR answer IS NOT NULL) ORDER BY id DESC LIMIT 10", p).map(r -> new Said(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class)));
            return new Page(companies.get().name(), db.fetchSingle("SELECT name FROM pharmacy.patient WHERE id = ?::uuid", p).get(0, String.class), ready, prescriptions, questions);
        }));
    }
    private List<Medicine> medicines(String table, UUID parent) {
        return db.fetch("SELECT m.name, l.dose FROM " + table + " l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = ?::uuid ORDER BY l.position", parent).map(r -> new Medicine(r.get(0, String.class), r.get(1, String.class)));
    }
    /** More of a prescription, or a question. */
    @PostMapping("/ask")
    void ask(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Ask a, HttpServletRequest request) {
        throttle.use("medicine question", request.getRemoteAddr(), 20);
        work(company, key, request, p -> {
            same(p, key, a.bornOn());
            db.execute("SELECT 1 FROM pharmacy.patient WHERE id = ?::uuid FOR UPDATE", p);
            var text = blank(Visitors.text(a.text(), 2000));
            String about = "Question";
            if (a.prescription() != null) {
                var r = db.fetchOne("SELECT number FROM pharmacy.prescription WHERE id = ?::uuid AND patient_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL AND valid_until >= ?::date", a.prescription(), p, companies.get().today());
                if (r == null) throw Problem.conflict("This prescription cannot be used any more. Please ask your doctor for a new one.");
                if (db.fetchOne("SELECT 1 FROM pharmacy.request WHERE prescription_id = ?::uuid AND state = 'NEW' LIMIT 1", a.prescription()) != null) throw Problem.conflict("We know this already.");
                about = "More of " + r.get(0);
            } else if (text == null) throw Problem.invalidField("text", "Write your question.");
            else if (db.fetchSingle("SELECT count(*)::int FROM pharmacy.request WHERE patient_id = ?::uuid AND state = 'NEW'", p).get(0, Integer.class) >= 5) throw Problem.conflict("We have several questions of yours already, and answer them soon.");
            records.make(REQUEST, with("name", about, "patientId", p, "prescriptionId", a.prescription(), "text", text, "state", "NEW"));
            return null;
        });
    }
}
