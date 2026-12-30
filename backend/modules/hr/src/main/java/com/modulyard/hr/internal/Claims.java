package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.ClaimApproved;
import com.modulyard.hr.ClaimRepaid;
import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.BoughtFor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.StaffCosts;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Money an employee paid for the company. */
@Component
class Claims implements Decisions.Handler {

    static final String REPAY = "hr.claim.repay";
    static final List<String> HOW = List.of("BANK", "CASH", "WALLET", "PAYROLL");
    private static final int RECEIPTS = 20;

    record Receipt(UUID id, String name, String contentType, long size) {}
    record Content(String name, String contentType, byte[] content) {}
    private record Kind(String name, BigDecimal limitEach, BigDecimal limitMonth, BigDecimal receiptAbove) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final Decisions decisions;
    private final Approvals approvals;
    private final Numbers numbers;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<StaffCosts> books;
    private final Optional<BoughtFor> projects;

    Claims(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, Decisions decisions, Approvals approvals, Numbers numbers, ApplicationEventPublisher events, ObjectProvider<StaffCosts> books, ObjectProvider<BoughtFor> boughtFor) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.decisions = decisions;
        this.approvals = approvals;
        this.numbers = numbers;
        this.events = events;
        this.books = books;
        this.projects = boughtFor.stream().filter(b -> b.kind() == BoughtFor.Kind.PROJECT).findFirst();
    }

    /** What an expense can be for, when the app has projects. */
    Optional<BoughtFor> projects() { return projects; }

    /** People choose only projects that they may see. */
    void checkProjects(Object lines) {
        if (projects.isEmpty() || !(lines instanceof Collection<?> all)) return;
        var type = projects.get().type();
        for (var line : all) if (line instanceof Map<?, ?> values && values.get("projectId") != null) {
            var found = Actor.current().can(type + ".view") ? records.getObject().find(type, Records.Query.all().where("id", "is", values.get("projectId"))).total() : 0;
            if (found == 0) throw Problem.invalidField("lines", "Choose a project from the list.");
        }
    }

    private void owe(Rec claim, Person person, LocalDate on) {
        var kinds = db.fetch("SELECT id, name, account_id FROM hr.claim_kind").intoMap(r -> r.get(0, UUID.class));
        var group = person.departmentId() == null ? null : db.fetchSingle("SELECT name FROM platform.department WHERE id = ?::uuid", person.departmentId()).get(0, String.class);
        books.getObject().owe(CLAIM, claim.id(), claim.text("number"), on, claim.lines("lines").stream().map(l -> {
            var kind = kinds.get((UUID) l.get("kindId"));
            var project = l.get("projectId") == null || projects.isEmpty() ? null : projects.get().label((UUID) l.get("projectId"));
            return new StaffCosts.Cost(kind.get(1, String.class) + ": " + l.get("description"), (BigDecimal) l.get("amount"), kind.get(2, UUID.class), project, group);
        }).toList());
    }

    /** Whether this claim goes into the books of this company. A claim in a currency of earlier days does not. */
    private boolean booked(Rec claim) {
        return books.getIfAvailable() != null && books.getObject().ready() && claim.text("currency").equals(companies.get().currencyCode());
    }

    static Optional<String> locked(Rec claim) {
        return List.of("DRAFT", "REFUSED").contains(claim.text("state")) ? Optional.empty() : Optional.of("This claim was sent, so it stays as it is. Take it back to change it.");
    }

    void check(Draft draft) {
        var person = people.lock(draft.link("employeeId"));
        var company = companies.get();
        if (draft.isNew()) draft.set("currency", company.currencyCode());
        else if (!draft.before().get("employeeId").equals(draft.get("employeeId"))) draft.problem("employeeId", "A claim stays with its person.");
        var total = BigDecimal.ZERO;
        var lines = draft.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var amount = (BigDecimal) lines.get(i).get("amount");
            var date = (LocalDate) lines.get(i).get("date");
            if (date != null && date.isAfter(company.today())) draft.problem("lines." + i + ".date", "This date is in the future.");
            if (amount == null) continue;
            if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > Company.decimals(draft.text("currency"))) draft.problem("lines." + i + ".amount", "Enter an amount above 0, such as 250.");
            total = total.add(amount);
        }
        draft.set("total", total);
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "DRAFT");
        draft.set("ownerId", person.userId());
    }

    // ---- receipts

    private Rec open(UUID id) {
        var claim = decisions.lock(CLAIM, id);
        var person = people.get(claim.link("employeeId"));
        boolean own = person.userId() != null && person.userId().equals(Actor.current().userId());
        if (!own && !Actor.current().can(CLAIM + ".edit")) throw Problem.notFound();
        locked(claim).ifPresent(reason -> { throw Problem.conflict(reason); });
        return claim;
    }

    UUID addReceipt(UUID claim, String fileName, byte[] content) {
        open(claim);
        var name = String.valueOf(fileName).replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty() || name.length() > 200) throw Problem.invalidField("file", "Give the file a shorter name.");
        if (content.length > 5_000_000) throw Problem.invalidField("file", "Use a file of at most 5 MB.");
        var type = type(content);
        if (type == null) throw Problem.invalidField("file", "Add a photo (JPG, PNG or WebP) or a PDF.");
        if (receipts(claim).size() >= RECEIPTS) throw Problem.invalidField("file", "Add at most " + RECEIPTS + " receipts.");
        return db.fetchSingle("INSERT INTO hr.receipt (company_id, claim_id, name, content_type, content) VALUES (?::uuid, ?::uuid, ?, ?, ?) RETURNING id", Actor.current().requireCompany(), claim, name, type, content).get(0, UUID.class);
    }

    /** By the first bytes, so the name cannot lie about it. */
    static String type(byte[] c) {
        var start = new String(c, 0, Math.min(c.length, 12), StandardCharsets.ISO_8859_1);
        return start.startsWith("%PDF-") ? "application/pdf" : start.startsWith("\u0089PNG") ? "image/png" : start.startsWith("\u00ff\u00d8\u00ff") ? "image/jpeg" : start.startsWith("RIFF") && start.endsWith("WEBP") ? "image/webp" : null;
    }

    void removeReceipt(UUID claim, UUID receipt) {
        open(claim);
        db.execute("DELETE FROM hr.receipt WHERE id = ?::uuid AND claim_id = ?::uuid", receipt, claim);
    }

    List<Receipt> receipts(UUID claim) {
        return db.resultQuery("SELECT id, name, content_type, length(content) FROM hr.receipt WHERE claim_id = ?::uuid ORDER BY id", claim).fetch(r -> new Receipt(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Long.class)));
    }

    /** The caller has checked that this person may see the claim. */
    Content receipt(UUID claim, UUID id) {
        return db.resultQuery("SELECT name, content_type, content FROM hr.receipt WHERE id = ?::uuid AND claim_id = ?::uuid", id, claim).fetchOptional(r -> new Content(r.get(0, String.class), r.get(1, String.class), r.get(2, byte[].class))).orElseThrow(Problem::notFound);
    }

    // ---- sending and approving

    void submit(UUID id) {
        var person = people.lock(decisions.read(CLAIM, id).link("employeeId"));
        var claim = open(id);
        if (claim.archived()) throw Problem.notFound();
        if (claim.lines("lines").isEmpty()) throw Problem.invalidField("lines", "Add what you paid for.");
        limits(claim, person);
        int needed = 0;
        for (var line : claim.lines("lines")) {
            var kind = kind((UUID) line.get("kindId"));
            if (kind.receiptAbove() != null && ((BigDecimal) line.get("amount")).compareTo(kind.receiptAbove()) > 0) needed++;
        }
        int there = receipts(id).size();
        if (there < needed) throw Problem.invalidField("receipts", "This needs " + needed + (needed == 1 ? " receipt" : " receipts") + ", and " + there + (there == 1 ? " is" : " are") + " added.");
        if (claim.text("number").equals("Draft")) decisions.set(CLAIM, id, Map.of("number", numbers.next("CLM", companies.get().today())), "numbered");
        claim = decisions.read(CLAIM, id);
        decisions.ask(CLAIM, id, person, "Expenses " + claim.text("number") + " of " + person.name() + ", " + companies.get().money(claim.number("total"), claim.text("currency")) + " " + claim.text("currency"), claim.number("total"));
    }

    private Kind kind(UUID id) {
        return db.resultQuery("SELECT name, limit_each, limit_month, receipt_above FROM hr.claim_kind WHERE id = ?::uuid", id).fetchSingle(r -> new Kind(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class)));
    }

    /** The person's row is locked, so two claims at once cannot both fit under a month's limit. */
    private void limits(Rec claim, Person person) {
        record Month(UUID kind, YearMonth month) {}
        var months = new HashMap<Month, BigDecimal>();
        for (var line : claim.lines("lines")) {
            var amount = (BigDecimal) line.get("amount");
            var kind = kind((UUID) line.get("kindId"));
            if (kind.limitEach() != null && amount.compareTo(kind.limitEach()) > 0) throw Problem.invalidField("lines", kind.name() + " has a limit of " + companies.get().money(kind.limitEach(), claim.text("currency")) + " each time.");
            months.merge(new Month((UUID) line.get("kindId"), YearMonth.from((LocalDate) line.get("date"))), amount, BigDecimal::add);
        }
        months.forEach((key, amount) -> {
            var kind = kind(key.kind());
            if (kind.limitMonth() == null) return;
            var others = db.fetchSingle("SELECT coalesce(sum(l.amount), 0) FROM hr.claim_line l JOIN hr.claim c ON c.id = l.parent_id WHERE c.employee_id = ?::uuid AND c.id <> ?::uuid AND c.state IN ('WAITING', 'APPROVED', 'REPAID') AND l.kind_id = ?::uuid AND l.date BETWEEN ?::date AND ?::date",
                    person.id(), claim.id(), key.kind(), key.month().atDay(1), key.month().atEndOfMonth()).get(0, BigDecimal.class);
            if (others.add(amount).compareTo(kind.limitMonth()) > 0) throw Problem.invalidField("lines", kind.name() + " has a limit of " + companies.get().money(kind.limitMonth(), claim.text("currency")) + " a month, and " + companies.get().money(others, claim.text("currency")) + " was already claimed.");
        });
    }

    @Override public String type() { return CLAIM; }

    @Override
    public void approved(Rec claim, Person person) {
        var today = companies.get().today();
        decisions.set(CLAIM, claim.id(), Map.of("approvedOn", today), "to be repaid");
        if (booked(claim)) owe(claim, person, today);
        events.publishEvent(new ClaimApproved(claim.id(), claim.text("number"), person.id(), person.contactId(), claim.number("total"), claim.text("currency"), today));
    }

    /** While nobody decided, the person can take it back and change it. */
    void takeBack(UUID id) {
        var person = people.get(decisions.read(CLAIM, id).link("employeeId"));
        boolean own = person.userId() != null && person.userId().equals(Actor.current().userId());
        if (!own && !Actor.current().can(CLAIM + ".edit")) throw Problem.notFound();
        approvals.drop(CLAIM, id);
        people.lock(person.id());
        if (!decisions.lock(CLAIM, id).text("state").equals("WAITING")) throw Problem.conflict("This was already decided.");
        decisions.set(CLAIM, id, Map.of("state", "DRAFT", "managerOk", false, "rulesOk", false), "taken back");
    }

    /** With the wages: the pay run writes it in the books. */
    void repaid(Collection<UUID> ids, LocalDate on, String how, String reference) { repaid(ids, on, how, reference, null, false); }

    /** @param bank the cash or bank account it was paid from, or null for the usual one; @param write whether it goes into the books here */
    void repaid(Collection<UUID> ids, LocalDate on, String how, String reference, UUID bank, boolean write) {
        if (on == null || on.isAfter(companies.get().today())) throw Problem.invalidField("on", "Enter the day it was paid, today or before.");
        if (!HOW.contains(how)) throw Problem.invalidField("how", "Choose how it was paid.");
        if (reference != null && reference.length() > 200) throw Problem.invalidField("reference", "Use at most 200 characters.");
        if (ids.isEmpty() || ids.size() > 1000) throw Problem.invalid("Choose between 1 and 1000 claims.");
        for (var id : new HashSet<>(ids).stream().sorted().toList()) {
            var claim = decisions.lock(CLAIM, id);
            if (claim.archived() || !claim.text("state").equals("APPROVED")) throw Problem.conflict(claim.text("number") + (claim.text("state").equals("REPAID") ? " was already paid back." : " is not approved."));
            if (on.isBefore(claim.date("approvedOn")) && claim.lines("lines").stream().anyMatch(l -> ((LocalDate) l.get("date")).isAfter(on))) throw Problem.invalidField("on", "This is before the day of an expense in " + claim.text("number") + ".");
            var values = new HashMap<String, Object>(Map.of("state", "REPAID", "paidOn", on, "paidHow", how));
            values.put("paidReference", reference == null || reference.isBlank() ? null : reference.strip());
            decisions.set(CLAIM, id, values, "paid back");
            var person = people.get(claim.link("employeeId"));
            if (write && booked(claim)) {
                // Approved before the books were kept here.
                if (books.getObject().owed(CLAIM, id).signum() == 0) owe(claim, person, on);
                books.getObject().paid(CLAIM, id, claim.text("number"), on, bank, how.equals("CASH"));
            }
            events.publishEvent(new ClaimRepaid(id, claim.text("number"), person.id(), person.contactId(), claim.number("total"), claim.text("currency"), on, how, reference));
            decisions.tell(person, "Paid back: " + claim.text("number") + ", " + companies.get().money(claim.number("total"), claim.text("currency")) + " " + claim.text("currency"), CLAIM, id);
        }
    }
}
