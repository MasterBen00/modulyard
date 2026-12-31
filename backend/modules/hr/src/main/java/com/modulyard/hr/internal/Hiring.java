package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.APPLICANT;
import static com.modulyard.hr.Hr.EMPLOYEE;
import static com.modulyard.hr.Hr.INTERVIEW;
import static com.modulyard.hr.Hr.OFFER;
import static com.modulyard.hr.Hr.OPENING;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Finds the right person for a job, and keeps what applicants sent no longer than needed. */
@Component
class Hiring implements Daily {

    /** Long enough to answer a complaint about the choice, and no longer. */
    static final int KEEP_MONTHS = 6;
    private static final int FILES = 5;

    record FileInfo(UUID id, String name, long size) {}
    record Content(String name, String contentType, byte[] content) {}
    record Talk(UUID id, String interviewer, OffsetDateTime startsAt, Integer score, String opinion, String reason) {}
    record Offer(UUID id, String state, LocalDate startsOn) {}
    record Details(List<FileInfo> files, List<Talk> talks, List<Offer> offers) {}
    record Interview(UUID id, String applicant, String job, OffsetDateTime startsAt, int minutes, String place, String about, String letter, List<FileInfo> files, Integer score, String opinion, String reason, boolean mine) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final OpenLinks links;
    private final Notifications notifications;
    private final History history;
    private final Headcount headcount;

    Hiring(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Jobs jobs, OpenLinks links, Notifications notifications, History history, Headcount headcount) {
        this.history = history;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.links = links;
        this.notifications = notifications;
        this.headcount = headcount;
    }

    private Records all() { return records.getObject(); }

    /** A step that follows from another one, for which the person needs no right of their own. */
    private void byApp(String type, UUID id, Map<String, Object> values, String what) {
        Actor.withModuleRights(() -> {
            all().set(type, id, values, what);
            return null;
        });
    }

    // ---- openings

    void open(Rec opening) {
        var today = companies.get().today();
        if (opening.date("closesOn") != null && opening.date("closesOn").isBefore(today)) throw Problem.conflict("The last day to apply has passed. Choose a later day first.");
        headcount.beforeOpen(opening);
        all().set(OPENING, opening.id(), Map.of("state", "OPEN", "openedOn", opening.date("openedOn") == null ? today : opening.date("openedOn")), "opened");
    }

    void close(Rec opening) { headcount.close(opening, "closed"); }

    // ---- applicants

    static boolean going(Rec applicant) { return List.of("NEW", "TALKS", "OFFER").contains(applicant.text("state")); }

    void check(Draft d) {
        if (d.isNew()) {
            d.setIfEmpty("state", "NEW");
            d.setIfEmpty("source", "BY_HAND");
            d.setIfEmpty("appliedOn", companies.get().today());
        }
        // The person who looks after the job also looks after the people who want it.
        if (d.isNew() && d.get("ownerId") == null && d.get("openingId") != null) d.set("ownerId", all().get(OPENING, d.link("openingId")).link("ownerId"));
    }

    /** @param files names and contents, checked before anything is saved */
    void apply(UUID opening, String name, String email, String phone, String letter, List<Content> files) {
        var values = new HashMap<String, Object>(Map.of("name", name, "openingId", opening, "email", email, "source", "PAGE"));
        values.put("phone", phone);
        values.put("letter", letter);
        UUID id = Actor.withModuleRights(() -> all().make(APPLICANT, values));
        for (var f : files) keep(id, f);
        var job = all().get(OPENING, opening);
        if (job.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(job.link("ownerId")), name + " applied for " + job.text("name"), APPLICANT, id);
        jobs.add(Email.KIND, new Email(email, "Your application for " + job.text("name").replaceAll("\\s+", " "), "Dear " + name + ",\n\nThank you for applying for " + job.text("name") + ". We have received your application and will write to you when we know more.\n\n" + companies.get().name()));
    }

    static Content file(String fileName, byte[] content) {
        var name = String.valueOf(fileName).replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty() || name.length() > 200) throw Problem.invalidField("file", "Give the file a shorter name.");
        if (content.length > 5_000_000) throw Problem.invalidField("file", "Use a file of at most 5 MB.");
        var type = Claims.type(content);
        if (type == null) throw Problem.invalidField("file", "Add a PDF or a photo (JPG, PNG or WebP).");
        return new Content(name, type, content);
    }

    void keep(UUID applicant, Content f) {
        if (files(applicant).size() >= FILES) throw Problem.invalidField("file", "Add at most " + FILES + " files.");
        db.execute("INSERT INTO hr.applicant_file (company_id, applicant_id, name, content_type, content) VALUES (?::uuid, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), applicant, f.name(), f.contentType(), f.content());
    }

    void removeFile(UUID applicant, UUID file) { db.execute("DELETE FROM hr.applicant_file WHERE applicant_id = ?::uuid AND id = ?::uuid", applicant, file); }

    private List<FileInfo> files(UUID applicant) {
        return db.resultQuery("SELECT id, name, length(content) FROM hr.applicant_file WHERE applicant_id = ?::uuid ORDER BY id", applicant).fetch(r -> new FileInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Long.class)));
    }

    Content content(UUID applicant, UUID file) {
        return db.resultQuery("SELECT name, content_type, content FROM hr.applicant_file WHERE applicant_id = ?::uuid AND id = ?::uuid", applicant, file)
                .fetchOptional(r -> new Content(r.get(0, String.class), r.get(1, String.class), r.get(2, byte[].class))).orElseThrow(Problem::notFound);
    }

    Details details(UUID applicant) {
        return new Details(files(applicant), !Actor.current().can(INTERVIEW + ".view") ? List.of() : db.resultQuery("SELECT i.id, u.name, i.starts_at, i.score, i.opinion, i.reason FROM hr.interview i JOIN platform.app_user u ON u.id = i.interviewer_id WHERE i.applicant_id = ?::uuid AND i.archived_at IS NULL ORDER BY i.starts_at", applicant)
                .fetch(r -> new Talk(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, Integer.class), r.get(4, String.class), r.get(5, String.class))),
                !Actor.current().can(OFFER + ".view") ? List.of() : db.resultQuery("SELECT id, state, starts_on FROM hr.offer WHERE applicant_id = ?::uuid AND archived_at IS NULL ORDER BY id DESC", applicant).fetch(r -> new Offer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class))));
    }

    void refuse(Rec applicant, boolean tell) {
        if (db.fetchOne("SELECT 1 FROM hr.offer WHERE applicant_id = ?::uuid AND state IN ('SENT', 'ACCEPTED') AND archived_at IS NULL LIMIT 1", applicant.id()) != null) throw Problem.conflict("They have an offer. Take it back first.");
        all().set(APPLICANT, applicant.id(), Map.of("state", "REFUSED", "eraseOn", companies.get().today().plusMonths(KEEP_MONTHS)), tell ? "not chosen, and told by email" : "not chosen");
        if (!tell) return;
        var job = all().get(OPENING, applicant.link("openingId")).text("name");
        jobs.add(Email.KIND, new Email(applicant.text("email"), "Your application for " + job.replaceAll("\\s+", " "), "Dear " + applicant.text("name") + ",\n\nThank you for your interest in " + job + ", and for your time. We have chosen somebody else this time.\n\nWe wish you all the best.\n\n" + companies.get().name()));
    }

    void again(Rec applicant) {
        var values = new HashMap<String, Object>(Map.of("state", "NEW"));
        values.put("eraseOn", null);
        all().set(APPLICANT, applicant.id(), values, "considered again");
    }

    // ---- talks

    void checkInterview(Draft d) {
        if (d.get("minutes") instanceof Integer n && (n < 5 || n > 600)) d.problem("minutes", "Use between 5 and 600.");
        if (d.get("applicantId") == null || d.get("interviewerId") == null) return;
        var applicant = all().get(APPLICANT, d.link("applicantId"));
        if (d.isNew() && !going(applicant)) d.problem("applicantId", applicant.text("name") + " is not in the running any more.");
        d.set("name", applicant.text("name") + ", " + db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.link("interviewerId")).get(0, String.class));
        // Somebody who may see only their own records sees the talks they have themselves.
        d.set("ownerId", d.link("interviewerId"));
    }

    void interviewSaved(Rec interview) {
        if (interview.version() != 1) return;
        var applicant = all().get(APPLICANT, interview.link("applicantId"));
        if (applicant.is("state", "NEW")) byApp(APPLICANT, applicant.id(), Map.of("state", "TALKS"), "in talks");
        notifications.send(Notifications.Kind.ALERT, List.of(interview.link("interviewerId")), "Interview with " + applicant.text("name") + " on " + companies.get().moment((OffsetDateTime) interview.get("startsAt")), INTERVIEW, interview.id());
    }

    void invite(Rec interview) {
        var applicant = all().get(APPLICANT, interview.link("applicantId"));
        if (applicant.text("email") == null) throw Problem.invalid(applicant.text("name") + " has no email address. Add one first.");
        var job = all().get(OPENING, applicant.link("openingId")).text("name");
        var company = companies.get();
        jobs.add(Email.KIND, new Email(applicant.text("email"), "Invitation to talk about " + job.replaceAll("\\s+", " "), "Dear " + applicant.text("name") + ",\n\nWe would like to talk with you about " + job + ".\n\nWhen: " + company.moment((OffsetDateTime) interview.get("startsAt")) + " ("
                + company.timeZone().getId() + "), about " + interview.get("minutes") + " minutes" + (interview.text("place") == null ? "" : "\nWhere: " + interview.text("place")) + "\n\nIf this does not suit you, please answer us.\n\n" + company.name()));
        all().set(INTERVIEW, interview.id(), Map.of(), "invited by email");
    }

    /** For the interviewer, who may have no other right in HR. */
    Interview interview(UUID id) {
        var me = Actor.current().userId();
        var r = db.fetchOne("SELECT i.interviewer_id, a.id, a.name, o.name, i.starts_at, i.minutes, i.place, i.about, a.letter, i.score, i.opinion, i.reason FROM hr.interview i JOIN hr.applicant a ON a.id = i.applicant_id JOIN hr.opening o ON o.id = a.opening_id WHERE i.id = ?::uuid AND i.archived_at IS NULL", id);
        if (r == null) throw Problem.notFound();
        boolean mine = r.get(0).equals(me);
        if (!mine) all().get(INTERVIEW, id); // checks the right
        return new Interview(id, r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, Integer.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), files(r.get(1, UUID.class)), r.get(9, Integer.class), r.get(10, String.class),
                r.get(11, String.class), mine);
    }

    Content interviewFile(UUID id, UUID file) {
        interview(id);
        return content(db.fetchSingle("SELECT applicant_id FROM hr.interview WHERE id = ?::uuid", id).get(0, UUID.class), file);
    }

    /** Can be corrected until the choice is made. */
    void answer(UUID id, Integer score, String opinion, String reason) {
        var talk = interview(id);
        if (!talk.mine()) throw Problem.notAllowed("Only the person who had the talk can answer.");
        if (score == null || score < 1 || score > 5) throw Problem.invalidField("score", "Choose one of the five.");
        if (opinion == null || !List.of("YES", "NO", "UNSURE").contains(opinion)) throw Problem.invalidField("opinion", "Choose one.");
        if (reason == null || reason.isBlank()) throw Problem.invalidField("reason", "Say why, so that others can follow it.");
        if (reason.length() > 10_000) throw Problem.invalidField("reason", "Use at most 10,000 characters.");
        Actor.withModuleRights(() -> {
            var interview = all().lock(INTERVIEW, id);
            var applicant = all().get(APPLICANT, interview.link("applicantId"));
            if (!going(applicant)) throw Problem.conflict("The choice was made already.");
            all().set(INTERVIEW, id, Map.of("score", score, "opinion", opinion, "reason", reason.strip(), "answeredAt", OffsetDateTime.now()), "answered");
            if (applicant.link("ownerId") != null && !applicant.link("ownerId").equals(Actor.current().userId())) notifications.send(Notifications.Kind.ALERT, List.of(applicant.link("ownerId")), "The talk with " + applicant.text("name") + " has an answer", APPLICANT, applicant.id());
            return null;
        });
    }

    // ---- offers

    void startOffer(Rec applicant) {
        var today = companies.get().today();
        var values = new HashMap<String, Object>(Map.of("applicantId", applicant.id(), "pay", java.math.BigDecimal.ZERO, "payFor", "MONTH", "startsOn", today.plusMonths(1).withDayOfMonth(1), "validUntil", today.plusDays(14)));
        values.put("positionId", all().get(OPENING, applicant.link("openingId")).link("positionId"));
        all().create(OFFER, values);
    }

    void checkOffer(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.number("pay") != null && d.number("pay").signum() < 0) d.problem("pay", "This cannot be below zero.");
        if (d.get("applicantId") == null) return;
        var applicant = all().get(APPLICANT, d.link("applicantId"));
        if (d.isNew() && !going(applicant)) d.problem("applicantId", applicant.text("name") + " is not in the running any more.");
        d.set("name", "Offer to " + applicant.text("name"));
        if (d.isNew()) d.set("ownerId", applicant.link("ownerId"));
    }

    void sendOffer(Rec offer) {
        var today = companies.get().today();
        if (offer.number("pay").signum() == 0) throw Problem.invalid("Enter the pay first.");
        if (offer.date("validUntil").isBefore(today)) throw Problem.invalid("The day to answer by has passed. Choose a later one.");
        var applicant = all().get(APPLICANT, offer.link("applicantId"));
        if (!going(applicant)) throw Problem.conflict(applicant.text("name") + " is not in the running any more.");
        if (db.fetchOne("SELECT 1 FROM hr.offer WHERE applicant_id = ?::uuid AND id <> ?::uuid AND state IN ('SENT', 'ACCEPTED') AND archived_at IS NULL LIMIT 1", applicant.id(), offer.id()) != null) throw Problem.conflict("They have another offer already. Take it back first.");
        links.send(OFFER, offer.id(), Duration.ofDays(ChronoUnit.DAYS.between(today, offer.date("validUntil")) + 1), applicant.text("email"), "A job offer from " + companies.get().name(),
                "Dear " + applicant.text("name") + ",\n\nWe would like to work with you. Please read our offer and answer by " + companies.get().date(offer.date("validUntil")) + ":");
        all().set(OFFER, offer.id(), Map.of("state", "SENT"), "sent");
        byApp(APPLICANT, applicant.id(), Map.of("state", "OFFER"), "has an offer");
    }

    boolean canAnswer(Rec offer) { return offer.is("state", "SENT") && !offer.date("validUntil").isBefore(companies.get().today()); }

    void takeBack(Rec offer) {
        links.stop(OFFER, offer.id());
        all().set(OFFER, offer.id(), Map.of("state", "TAKEN_BACK"), "taken back");
        byApp(APPLICANT, offer.link("applicantId"), Map.of("state", "TALKS"), "offer taken back");
    }

    /** @param by who answered on the page, or null when somebody here wrote it down */
    void answer(Rec offer, boolean yes, String by, String note) {
        var values = new HashMap<String, Object>(Map.of("state", yes ? "ACCEPTED" : "DECLINED", "answeredOn", companies.get().today()));
        values.put("answerNote", note);
        all().set(OFFER, offer.id(), values, (yes ? "accepted" : "declined") + (by == null ? "" : " by " + by));
        var applicant = all().get(APPLICANT, offer.link("applicantId"));
        if (!yes) byApp(APPLICANT, applicant.id(), Map.of("state", "TALKS"), "declined the offer");
        if (by != null && applicant.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(applicant.link("ownerId")), applicant.text("name") + (yes ? " accepted the offer" : " declined the offer"), APPLICANT, applicant.id());
    }

    private Rec accepted(UUID applicant) {
        var row = db.fetchOne("SELECT id FROM hr.offer WHERE applicant_id = ?::uuid AND state = 'ACCEPTED' AND archived_at IS NULL ORDER BY id DESC LIMIT 1", applicant);
        return row == null ? null : Actor.withModuleRights(() -> all().get(OFFER, row.get(0, UUID.class)));
    }

    boolean mayHire(Rec applicant) { return applicant.is("state", "OFFER") && accepted(applicant.id()) != null; }

    void hire(Rec applicant) {
        var offer = accepted(applicant.id());
        var opening = all().lock(OPENING, applicant.link("openingId"));
        headcount.beforeHire(opening, offer);
        var values = new HashMap<String, Object>(Map.of("name", applicant.text("name"), "joinedOn", offer.date("startsOn")));
        values.put("positionId", offer.link("positionId") != null ? offer.link("positionId") : opening.link("positionId"));
        values.put("departmentId", opening.link("departmentId"));
        values.put("branchId", opening.link("branchId"));
        UUID employee = all().create(EMPLOYEE, values);
        all().set(APPLICANT, applicant.id(), Map.of("state", "HIRED", "employeeId", employee), "hired");
        int hired = db.fetchSingle("SELECT count(*) FROM hr.applicant WHERE opening_id = ?::uuid AND state = 'HIRED'", opening.id()).get(0, Integer.class);
        if (hired >= (Integer) opening.get("places") && opening.is("state", "OPEN")) headcount.close(opening, "closed, as everybody was found");
    }

    // ---- every morning

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM hr.opening WHERE state = 'OPEN' AND closes_on < ?::date AND archived_at IS NULL", today).getValues(0, UUID.class)) {
            var opening = all().lock(OPENING, id);
            if (opening.is("state", "OPEN") && opening.date("closesOn") != null && opening.date("closesOn").isBefore(today))
                headcount.close(opening, "closed after the last day");
        }
        for (var r : db.fetch("SELECT id, interviewer_id, name FROM hr.interview WHERE opinion IS NULL AND archived_at IS NULL AND starts_at < now() - interval '1 day' AND starts_at >= now() - interval '2 days'"))
            notifications.remind(Notifications.Kind.ALERT, List.of(r.get(1, UUID.class)), "How was the talk? " + r.get(2), INTERVIEW, r.get(0, UUID.class));
        erase(today);
    }

    /** What is left says that somebody applied and was not chosen, without saying who. */
    private void erase(LocalDate today) {
        var due = new ArrayList<>(db.fetch("SELECT id FROM hr.applicant WHERE state = 'REFUSED' AND erase_on <= ?::date AND name <> 'Erased applicant'", today).getValues(0, UUID.class));
        if (due.isEmpty()) return;
        Object ids = due.toArray(UUID[]::new);
        db.execute("DELETE FROM hr.applicant_file WHERE applicant_id = ANY(?::uuid[])", ids);
        db.execute("UPDATE hr.interview SET name = 'Erased applicant', reason = NULL, about = NULL WHERE applicant_id = ANY(?::uuid[])", ids);
        db.execute("UPDATE hr.offer SET name = 'Erased applicant', terms = NULL, answer_note = NULL WHERE applicant_id = ANY(?::uuid[])", ids);
        db.execute("UPDATE hr.applicant SET name = 'Erased applicant', email = NULL, phone = NULL, letter = NULL, refused_why = NULL, custom = '{}', version = version + 1, updated_at = now() WHERE id = ANY(?::uuid[])", ids);
history.forget(db.fetch("SELECT id FROM hr.interview WHERE applicant_id = ANY(?::uuid[]) UNION ALL SELECT id FROM hr.offer WHERE applicant_id = ANY(?::uuid[]) UNION ALL SELECT unnest(?::uuid[])", ids, ids, ids).getValues(0, UUID.class));
    }
}
