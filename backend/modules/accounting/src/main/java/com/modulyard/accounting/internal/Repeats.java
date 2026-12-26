package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.BILL;
import static com.modulyard.accounting.Accounting.ENTRY;
import static com.modulyard.accounting.Accounting.INVOICE;
import static com.modulyard.accounting.Accounting.REPEAT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Makes the documents that come back every week, month or year. */
@Component
class Repeats implements Daily {

    static final String KIND = "accounting_repeat";
    record Due(UUID id, LocalDate day) {}

    private final DSLContext db;
    private final Records records;
    private final Jobs jobs;
    private final History history;
    private final Notifications notifications;
    private final Company.Current companies;
    private final TransactionTemplate transaction;

    Repeats(DSLContext db, Records records, Jobs jobs, History history, Notifications notifications, Company.Current companies, TransactionTemplate transaction) {
        this.db = db;
        this.records = records;
        this.jobs = jobs;
        this.history = history;
        this.notifications = notifications;
        this.companies = companies;
        this.transaction = transaction;
    }

    /** Counted from the first day, so what starts on the 31st comes back to the 31st after a short month. */
    static LocalDate next(LocalDate start, String every, LocalDate last, LocalDate end) {
        for (int i = 0; ; i++) {
            var day = switch (every) {
                case "WEEK" -> start.plusWeeks(i);
                case "MONTH" -> start.plusMonths(i);
                case "QUARTER" -> start.plusMonths(3L * i);
                case "HALF_YEAR" -> start.plusMonths(6L * i);
                case "YEAR" -> start.plusYears(i);
                default -> throw new IllegalArgumentException(every);
            };
            if (end != null && day.isAfter(end)) return null;
            if (last == null || day.isAfter(last)) return day;
        }
    }

    @Override
    public void run(LocalDate today) {
        db.fetch("SELECT id, next_on FROM accounting.repeat WHERE archived_at IS NULL AND next_on <= ?::date", today)
                .forEach(r -> jobs.add(KIND, new Due(r.get(0, UUID.class), r.get(1, LocalDate.class))));
    }

    @Component
    static class Maker implements Jobs.Handler<Due> {
        private final Repeats repeats;
        Maker(Repeats repeats) { this.repeats = repeats; }
        @Override public String kind() { return KIND; }
        @Override public Class<Due> payloadType() { return Due.class; }
        @Override public void run(Due due) { repeats.make(due); }
    }

    private void make(Due due) {
        try {
            transaction.executeWithoutResult(s -> make(due, true));
        } catch (Problem e) {
            try {
                // A draft is better than nothing, for example when the month is closed.
                transaction.executeWithoutResult(s -> {
                    make(due, false);
                    tell(due.id(), " was made as a draft, because it could not be posted: " + e.getMessage());
                });
            } catch (Problem worse) {
                transaction.executeWithoutResult(s -> tell(due.id(), " could not be made: " + worse.getMessage()));
            }
        }
    }

    private void make(Due due, boolean post) {
        var repeat = records.lock(REPEAT, due.id());
        // Done already, moved or stopped meanwhile.
        if (repeat.archived() || !due.day().equals(repeat.date("nextOn"))) return;
        var field = repeat.get("invoiceId") != null ? "invoiceId" : repeat.get("billId") != null ? "billId" : "entryId";
        var type = Map.of("invoiceId", INVOICE, "billId", BILL, "entryId", ENTRY).get(field);
        var source = records.get(type, repeat.link(field));
        var id = records.create(type, type.equals(ENTRY) ? entry(source, due.day()) : document(source, type, due.day()));
        if (post && Boolean.TRUE.equals(repeat.get("post"))) records.act(type, id, "post");
        db.execute("INSERT INTO accounting.repeat_made (company_id, parent_id, position, date, " + field.replace("Id", "_id") + ") SELECT ?::uuid, ?::uuid, count(*), ?::date, ?::uuid FROM accounting.repeat_made WHERE parent_id = ?::uuid",
                Actor.current().requireCompany(), repeat.id(), due.day(), id, repeat.id());
        var next = next(repeat.date("startsOn"), repeat.text("every"), due.day(), repeat.date("endsOn"));
        db.execute("UPDATE accounting.repeat SET last_on = ?::date, next_on = ?::date, version = version + 1 WHERE id = ?::uuid", due.day(), next, repeat.id());
        history.add(REPEAT, repeat.id(), "made " + records.get(type, id).text("number"));
        // After some days offline each missed one is made too.
        if (next != null && !next.isAfter(companies.get().today())) jobs.add(KIND, new Due(repeat.id(), next));
    }

    private static Map<String, Object> document(Rec source, String type, LocalDate day) {
        var values = new HashMap<String, Object>();
        for (var name : List.of("contactId", "branchId", "taxIncluded", "note", "ownerId", "address")) if (source.get(name) != null) values.put(name, source.get(name));
        values.put("date", day);
        if (source.date("dueOn") != null) values.put("dueOn", day.plusDays(ChronoUnit.DAYS.between(source.date("date"), source.date("dueOn"))));
        // A supplier's number can be used once, so the date makes it a new one.
        if (source.text("reference") != null) values.put("reference", type.equals(BILL) ? source.text("reference") + " " + day : source.text("reference"));
        values.put("lines", lines(source, "itemId", "description", "quantity", "unitId", "price", "discount", "taxGroupId", "accountId", "costCentreId"));
        return values;
    }

    private static Map<String, Object> entry(Rec source, LocalDate day) {
        var values = new HashMap<String, Object>();
        values.put("date", day);
        for (var name : List.of("description", "ownerId")) if (source.get(name) != null) values.put(name, source.get(name));
        values.put("lines", lines(source, "accountId", "contactId", "costCentreId", "debit", "credit"));
        return values;
    }

    private static List<Map<String, Object>> lines(Rec source, String... names) {
        return source.lines("lines").stream().map(l -> {
            Map<String, Object> line = new LinkedHashMap<>();
            for (var name : names) line.put(name, l.get(name));
            return line;
        }).toList();
    }

    private void tell(UUID id, String what) {
        var repeat = records.get(REPEAT, id);
        history.add(REPEAT, id, "had a problem");
        if (repeat.get("ownerId") instanceof UUID owner) notifications.remind(Notifications.Kind.ALERT, List.of(owner), "\"" + repeat.text("name") + "\"" + what, REPEAT, id);
    }
}
