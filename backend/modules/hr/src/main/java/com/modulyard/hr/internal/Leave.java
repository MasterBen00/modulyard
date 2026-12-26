package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Leave requests and the ledger. Balance = earned - used - expired, always added up from the ledger's lines and stored nowhere.
 * Every change first locks the employee, so what is checked is still true when it is saved.
 */
@Component
class Leave implements Decisions.Handler {

    static final BigDecimal HALF = new BigDecimal("0.5");
    private static final int LONGEST = 400;

    record Type(UUID id, String name, boolean paid, boolean allDays, boolean halfDays, boolean mayOverdraw) {}
    /** @param part FULL, FIRST or SECOND half */
    record LeaveDay(LocalDate day, String part) {
        BigDecimal days() { return part.equals("FULL") ? BigDecimal.ONE : HALF; }
        boolean meets(String other) { return part.equals("FULL") || other.equals("FULL") || part.equals(other); }
    }
    /** @param waiting asked for and not decided yet; it is not used, but cannot be asked for again */
    record Balance(UUID typeId, String name, boolean paid, boolean halfDays, boolean mayOverdraw, BigDecimal earned, BigDecimal used, BigDecimal expired, BigDecimal balance, BigDecimal waiting) {
        BigDecimal free() { return balance.subtract(waiting); }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final Planning planning;
    private final Decisions decisions;
    private final Approvals approvals;
    private final Settings settings;

    Leave(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, Planning planning, Decisions decisions, Approvals approvals, Settings settings) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.planning = planning;
        this.decisions = decisions;
        this.approvals = approvals;
        this.settings = settings;
    }

    // ---- balances

    List<Balance> balances(UUID employee, LocalDate on) {
        return db.resultQuery("""
                SELECT t.id, t.name, t.paid, t.half_days, t.may_overdraw, coalesce(e.earned, 0), coalesce(e.used, 0), coalesce(e.expired, 0), coalesce(w.days, 0)
                  FROM hr.leave_type t
                  LEFT JOIN (SELECT leave_type_id, sum(days) FILTER (WHERE kind = 'EARNED') AS earned, sum(days) FILTER (WHERE kind = 'USED') AS used, sum(days) FILTER (WHERE kind = 'EXPIRED') AS expired
                               FROM hr.leave_entry WHERE employee_id = ?::uuid AND (?::date IS NULL OR date <= ?::date) GROUP BY 1) e ON e.leave_type_id = t.id
                  LEFT JOIN (SELECT leave_type_id, sum(days) AS days FROM hr.leave_request WHERE employee_id = ?::uuid AND state = 'WAITING' AND archived_at IS NULL GROUP BY 1) w ON w.leave_type_id = t.id
                 WHERE t.archived_at IS NULL OR e.earned IS NOT NULL OR e.used IS NOT NULL ORDER BY t.name, t.id""", employee, on, on, employee).fetch(r -> {
                    var earned = plain(r.get(5, BigDecimal.class));
                    var used = plain(r.get(6, BigDecimal.class));
                    var expired = plain(r.get(7, BigDecimal.class));
                    return new Balance(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, Boolean.class), r.get(4, Boolean.class), earned, used, expired, plain(earned.subtract(used).subtract(expired)), plain(r.get(8, BigDecimal.class)));
                });
    }

    private static BigDecimal plain(BigDecimal n) { return n.signum() == 0 ? BigDecimal.ZERO : new BigDecimal(n.stripTrailingZeros().toPlainString()); }

    BigDecimal balance(UUID employee, UUID type) {
        return db.fetchSingle("SELECT coalesce(sum(CASE WHEN kind = 'EARNED' THEN days ELSE -days END), 0) FROM hr.leave_entry WHERE employee_id = ?::uuid AND leave_type_id = ?::uuid", employee, type).get(0, BigDecimal.class);
    }

    Type type(UUID id) {
        return db.resultQuery("SELECT id, name, paid, counts = 'ALL_DAYS', half_days, may_overdraw FROM hr.leave_type WHERE id = ?::uuid", id)
                .fetchOptional(r -> new Type(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, Boolean.class))).orElseThrow(Problem::notFound);
    }

    /** One line of the ledger. The caller has locked the employee. */
    void write(Person person, UUID type, LocalDate date, String kind, BigDecimal days, BigDecimal counted, String text, String key, UUID request, UUID rule) {
        db.execute("""
                INSERT INTO hr.leave_entry (company_id, name, employee_id, leave_type_id, date, kind, days, counted, key, request_id, rule_id, owner_id, created_by)
                VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::date, ?, ?::numeric, ?::numeric, ?, ?::uuid, ?::uuid, ?::uuid, ?::uuid)""",
                Actor.current().requireCompany(), text, person.id(), type, date, kind, days, counted, key, request, rule, person.userId(), Actor.current().userId());
    }

    /** HR adds days, such as an opening balance, or takes some away. */
    void checkEntry(Draft draft) {
        var person = people.lock(draft.link("employeeId"));
        draft.setIfEmpty("date", companies.get().today());
        draft.set("kind", "EARNED");
        draft.set("ownerId", person.userId());
        var days = draft.number("days");
        if (days == null || draft.get("leaveTypeId") == null) return;
        if (days.signum() == 0 || days.abs().compareTo(new BigDecimal(1000)) > 0 || days.stripTrailingZeros().scale() > 2) draft.problem("days", "Enter the days, such as 5 or -0.5.");
        else if (days.signum() < 0) enough(person, type(draft.link("leaveTypeId")), days.negate(), null, "days");
    }

    /** Stops when it would take more than there is. Days that others wait for are not free either. */
    private void enough(Person person, Type type, BigDecimal days, UUID exceptRequest, String field) {
        if (type.mayOverdraw()) return;
        var waiting = db.fetchSingle("SELECT coalesce(sum(days), 0) FROM hr.leave_request WHERE employee_id = ?::uuid AND leave_type_id = ?::uuid AND state = 'WAITING' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid", person.id(), type.id(), exceptRequest).get(0, BigDecimal.class);
        // Whoever approves uses days that are there now, also when others are still waiting for the same ones.
        var free = exceptRequest != null ? balance(person.id(), type.id()) : balance(person.id(), type.id()).subtract(waiting);
        if (days.compareTo(free) > 0) throw Problem.invalidField(field, "This takes " + text(days) + " of " + type.name() + ", and only " + text(free.max(BigDecimal.ZERO)) + " can be taken.");
    }

    static String text(BigDecimal days) {
        var n = plain(days).toPlainString();
        return n + (n.equals("1") ? " day" : " days");
    }

    // ---- counting days

    /** The days a request takes. Days off and holidays are left out, unless this kind of leave counts all days. */
    List<LeaveDay> count(Person person, Type type, LocalDate from, LocalDate to, boolean startsMidday, boolean endsMidday) {
        var book = planning.book(List.of(person.id()), from, to);
        var days = new ArrayList<LeaveDay>();
        for (var day = from; !day.isAfter(to); day = day.plusDays(1)) {
            var plan = book.day(person.id(), day);
            if (!type.allDays() && !plan.planned() && plan.holiday() == null) throw Problem.invalidField("startsOn", "Nobody said yet which days " + person.name() + " works. Choose a working week for this day first.");
            if (!type.allDays() && plan.shift() == null) continue;
            days.add(new LeaveDay(day, day.equals(from) && startsMidday ? "SECOND" : day.equals(to) && endsMidday ? "FIRST" : "FULL"));
        }
        return days;
    }

    static BigDecimal sum(List<LeaveDay> days) { return days.stream().map(LeaveDay::days).reduce(BigDecimal.ZERO, BigDecimal::add); }

    void checkRequest(Draft draft) {
        // Only new ones get here: a request is taken back and asked for again, never changed.
        var person = people.lock(draft.link("employeeId"));
        if (draft.get("startsOn") == null || draft.get("leaveTypeId") == null) return;
        draft.setIfEmpty("endsOn", draft.get("startsOn"));
        var from = draft.date("startsOn");
        var to = draft.date("endsOn");
        var type = type(draft.link("leaveTypeId"));
        if (to.isBefore(from)) draft.problem("endsOn", "This is before the first day.");
        else if (from.plusDays(LONGEST).isBefore(to)) draft.problem("endsOn", "Ask for at most " + LONGEST + " days at once.");
        if (!person.employedOn(from) || !person.employedOn(to)) draft.problem("startsOn", person.name() + " does not work here on all of these days.");
        boolean half = draft.yes("startsMidday") || draft.yes("endsMidday");
        if (half && !type.halfDays()) draft.problem(draft.yes("startsMidday") ? "startsMidday" : "endsMidday", type.name() + " is taken in whole days.");
        if (from.equals(to) && draft.yes("startsMidday") && draft.yes("endsMidday")) draft.problem("endsMidday", "Choose one half of the day, or none for the whole day.");
        if (!draft.problems().isEmpty()) return;
        var days = count(person, type, from, to, draft.yes("startsMidday"), draft.yes("endsMidday"));
        if (days.isEmpty()) draft.problem("startsOn", "These are all days off or holidays, so no leave is needed.");
        for (var taken : db.fetch("SELECT d.day, d.part FROM hr.leave_day d JOIN hr.leave_request r ON r.id = d.request_id WHERE r.employee_id = ?::uuid AND r.state IN ('WAITING', 'APPROVED') AND d.day BETWEEN ?::date AND ?::date ORDER BY d.day", person.id(), from, to)) {
            if (days.stream().anyMatch(d -> d.day().equals(taken.get(0, LocalDate.class)) && d.meets(taken.get(1, String.class)))) draft.problem("startsOn", "There is already leave on " + companies.get().date(taken.get(0, LocalDate.class)) + ".");
        }
        if (!draft.problems().isEmpty()) return;
        enough(person, type, sum(days), null, "endsOn");
        draft.set("days", sum(days));
        draft.set("state", "WAITING");
        draft.set("ownerId", person.userId());
        var company = companies.get();
        draft.set("name", person.name() + ", " + type.name() + ", " + company.date(from) + (to.equals(from) ? "" : " to " + company.date(to)));
    }

    void requestSaved(Rec request) {
        if (request.version() != 1 || db.fetchOne("SELECT 1 FROM hr.leave_day WHERE request_id = ?::uuid LIMIT 1", request.id()) != null) return;
        var person = people.get(request.link("employeeId"));
        saveDays(request.id(), count(person, type(request.link("leaveTypeId")), request.date("startsOn"), request.date("endsOn"), request.yes("startsMidday"), request.yes("endsMidday")));
        decisions.ask(LEAVE_REQUEST, request.id(), person, request.text("name") + ", " + text(request.number("days")), null);
    }

    private void saveDays(UUID request, List<LeaveDay> days) {
        db.execute("DELETE FROM hr.leave_day WHERE request_id = ?::uuid", request);
        for (var day : days) db.execute("INSERT INTO hr.leave_day (company_id, request_id, day, part) VALUES (?::uuid, ?::uuid, ?::date, ?)", Actor.current().requireCompany(), request, day.day(), day.part());
    }

    record Wish(UUID leaveTypeId, LocalDate startsOn, LocalDate endsOn, boolean startsMidday, boolean endsMidday) {}

    HrController.Preview preview(Person person, Wish wish) {
        if (wish.leaveTypeId() == null || wish.startsOn() == null) throw Problem.invalid("Choose the kind of leave and the first day.");
        var to = wish.endsOn() == null ? wish.startsOn() : wish.endsOn();
        if (to.isBefore(wish.startsOn()) || wish.startsOn().plusDays(LONGEST).isBefore(to)) throw Problem.invalidField("endsOn", "Choose a last day that is not before the first.");
        var days = count(person, type(wish.leaveTypeId()), wish.startsOn(), to, wish.startsMidday(), wish.endsMidday());
        return new HrController.Preview(sum(days), days, conflicts(person, wish.startsOn(), to), balances(person.id(), null).stream().filter(b -> b.typeId().equals(wish.leaveTypeId())).findFirst().orElse(null));
    }

    // ---- approved, taken back, or changed by a holiday

    @Override public String type() { return LEAVE_REQUEST; }

    @Override
    public void approved(Rec request, Person person) {
        // The state is no longer "waiting" here, so its own days are not counted against it.
        enough(person, type(request.link("leaveTypeId")), request.number("days"), request.id(), "endsOn");
        use(request, person, request.link("leaveTypeId"), days(request.id()), 1);
    }

    private List<LeaveDay> days(UUID request) {
        return db.resultQuery("SELECT day, part FROM hr.leave_day WHERE request_id = ?::uuid ORDER BY day", request).fetch(r -> new LeaveDay(r.get(0, LocalDate.class), r.get(1, String.class)));
    }

    /** One line for each leave year, so a year's end counts only the days before it. */
    private void use(Rec request, Person person, UUID type, List<LeaveDay> days, int sign) {
        var years = new java.util.TreeMap<LocalDate, List<LeaveDay>>();
        int month = settings.get().leaveYearMonth();
        for (var day : days) years.computeIfAbsent(yearStart(day.day(), month), y -> new ArrayList<>()).add(day);
        years.values().forEach(part -> write(person, type, part.getFirst().day(), "USED", sum(part).multiply(BigDecimal.valueOf(sign)), null, sign > 0 ? "Taken" : "Given back", null, request.id(), null));
    }

    static LocalDate yearStart(LocalDate day, int month) {
        var start = LocalDate.of(day.getYear(), month, 1);
        return start.isAfter(day) ? start.minusYears(1) : start;
    }

    void cancel(UUID id) {
        var person = people.get(decisions.read(LEAVE_REQUEST, id).link("employeeId"));
        boolean own = person.userId() != null && person.userId().equals(Actor.current().userId());
        if (!own && !decisions.may(person)) throw Problem.notFound();
        approvals.drop(LEAVE_REQUEST, id);
        people.lock(person.id());
        var request = decisions.lock(LEAVE_REQUEST, id);
        if (!List.of("WAITING", "APPROVED").contains(request.text("state"))) throw Problem.conflict("This request is already closed.");
        if (request.text("state").equals("APPROVED") && !decisions.may(person) && !request.date("startsOn").isAfter(companies.get().today())) throw Problem.notAllowed("This leave has already begun. Ask your manager to take it back.");
        cancel(request, person, own ? "taken back" : "cancelled");
        if (own) people.tell(people.managersOf(person).stream().limit(1).toList(), "Taken back: " + request.text("name"), LEAVE_REQUEST, id);
        else decisions.tell(person, "Cancelled: " + request.text("name"), LEAVE_REQUEST, id);
    }

    private void cancel(Rec request, Person person, String action) {
        if (request.text("state").equals("APPROVED")) use(request, person, request.link("leaveTypeId"), days(request.id()), -1);
        decisions.set(LEAVE_REQUEST, request.id(), Map.of("state", "CANCELLED"), action);
    }

    /** Leave after somebody's last day is not taken. */
    void cancelAfter(Person person, LocalDate last) {
        for (var id : db.fetch("SELECT id FROM hr.leave_request WHERE employee_id = ?::uuid AND state IN ('WAITING', 'APPROVED') AND starts_on > ?::date ORDER BY id", person.id(), last).getValues(0, UUID.class)) {
            approvals.drop(LEAVE_REQUEST, id);
            cancel(decisions.lock(LEAVE_REQUEST, id), person, "cancelled, because of the last day");
        }
        if (db.fetchOne("SELECT 1 FROM hr.leave_request WHERE employee_id = ?::uuid AND state IN ('WAITING', 'APPROVED') AND ends_on > ?::date LIMIT 1", person.id(), last) != null) throw Problem.invalidField("on", "There is leave that goes on after this day. Take it back first, and enter the part before it again.");
    }

    /**
     * A holiday, roster or week changed: requests over those days take more or fewer days now, and the ledger gets the difference.
     *
     * @param to null for no end; @param only null for everybody
     */
    void recount(LocalDate from, LocalDate to, UUID only) {
        for (var row : db.fetch("""
                SELECT id, employee_id FROM hr.leave_request WHERE state IN ('WAITING', 'APPROVED') AND archived_at IS NULL AND ends_on >= ?::date AND (?::date IS NULL OR starts_on <= ?::date) AND (?::uuid IS NULL OR employee_id = ?::uuid)
                 ORDER BY employee_id, id""", from, to, to, only, only)) {
            var person = people.lock(row.get(1, UUID.class));
            var request = decisions.lock(LEAVE_REQUEST, row.get(0, UUID.class));
            if (!List.of("WAITING", "APPROVED").contains(request.text("state"))) continue;
            var type = type(request.link("leaveTypeId"));
            var before = days(request.id());
            var after = count(person, type, request.date("startsOn"), request.date("endsOn"), request.yes("startsMidday"), request.yes("endsMidday"));
            if (before.equals(after)) continue;
            var more = sum(after).subtract(sum(before));
            if (more.signum() > 0 && !type.mayOverdraw() && more.compareTo(balance(person.id(), type.id())) > 0) throw Problem.invalid("This would make " + request.text("name") + " take " + text(more) + " more than there is. Take that leave back first.");
            saveDays(request.id(), after);
            if (request.text("state").equals("APPROVED")) {
                use(request, person, type.id(), before.stream().filter(d -> !after.contains(d)).toList(), -1);
                use(request, person, type.id(), after.stream().filter(d -> !before.contains(d)).toList(), 1);
            }
            decisions.set(LEAVE_REQUEST, request.id(), Map.of("days", sum(after)), "counted again");
            decisions.tell(person, request.text("name") + " now takes " + text(sum(after)) + ", because your working days changed", LEAVE_REQUEST, request.id());
        }
    }

    // ---- who else is away

    record Away(LocalDate day, List<String> names) {}

    /** Days on which this many people of the same team would be away together. */
    List<Away> conflicts(Person person, LocalDate from, LocalDate to) {
        int limit = settings.get().awayLimit();
        var days = new java.util.TreeMap<LocalDate, List<String>>();
        db.fetch("""
                SELECT DISTINCT d.day, e.name FROM hr.leave_day d JOIN hr.leave_request r ON r.id = d.request_id JOIN hr.employee e ON e.id = r.employee_id
                 WHERE r.state IN ('WAITING', 'APPROVED') AND d.day BETWEEN ?::date AND ?::date AND e.id <> ?::uuid AND (e.manager_id = ?::uuid OR e.department_id = ?::uuid) ORDER BY 1, 2""", from, to, person.id(), person.managerId(), person.departmentId())
                .forEach(r -> days.computeIfAbsent(r.get(0, LocalDate.class), d -> new ArrayList<>()).add(r.get(1, String.class)));
        return days.entrySet().stream().filter(d -> d.getValue().size() + 1 >= limit).map(d -> new Away(d.getKey(), d.getValue())).toList();
    }
}
