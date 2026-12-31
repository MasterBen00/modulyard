package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.CLOSE_STEP;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The checklist of a month: every step has somebody who does it, and the needed ones come before closing. */
@Component
class CloseSteps implements Daily {

    /** @param doneBy null while it is still to be done; @param mayTick whether this person can say so, or take it back */
    record Step(UUID id, String name, String about, String assignee, LocalDate dueOn, boolean needed, String doneBy, OffsetDateTime doneAt, String note, boolean mayTick) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final History history;
    private final Notifications notifications;

    CloseSteps(DSLContext db, Company.Current companies, History history, Notifications notifications) {
        this.db = db;
        this.companies = companies;
        this.history = history;
        this.notifications = notifications;
    }

    static String title(YearMonth month) { return month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)); }

    private boolean closed(YearMonth month) { return db.fetchOne("SELECT 1 FROM accounting.settings WHERE locked_until >= ?::date LIMIT 1", month.atEndOfMonth()) != null; }

    /** Everything for whoever closes months, otherwise the person's own steps. In a closed month a step that was removed later is still shown when it was done. */
    List<Step> of(YearMonth month) {
        var me = Actor.current().userId();
        boolean all = Actor.current().can(AccountingTypes.CLOSE), open = !closed(month);
        return db.resultQuery("""
                SELECT s.id, s.name, s.about, u.name, s.due_day, s.needed, w.name, d.done_at, d.note, s.assignee_id
                  FROM accounting.close_step s JOIN platform.app_user u ON u.id = s.assignee_id
                  LEFT JOIN accounting.close_done d ON d.step_id = s.id AND d.month = ?::date LEFT JOIN platform.app_user w ON w.id = d.user_id
                 WHERE (d.id IS NOT NULL OR (s.archived_at IS NULL AND ?)) AND (? OR s.assignee_id = ?::uuid) ORDER BY s.due_day, s.name, s.id""", month.atDay(1), open, all, me)
                .fetch(r -> new Step(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), month.plusMonths(1).atDay(r.get(4, Integer.class)), r.get(5, Boolean.class),
                        r.get(6, String.class), r.get(7, OffsetDateTime.class), r.get(8, String.class), open && (all || r.get(9, UUID.class).equals(me))));
    }

    void tick(YearMonth month, UUID id, boolean done, String note) {
        if (month == null || month.isAfter(YearMonth.from(companies.get().today()))) throw Problem.invalid("This month has not started yet.");
        // Whoever closes the month at the same moment waits, or this does.
        if (db.fetchOne("SELECT 1 FROM accounting.settings FOR UPDATE") == null) throw Problem.conflict("Set up accounting first.");
        var step = of(month).stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow(Problem::notFound);
        if (!step.mayTick()) throw Problem.conflict("This month is closed.");
        if (done == (step.doneBy() != null)) return;
        if (note != null && note.length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
        if (done) db.execute("INSERT INTO accounting.close_done (company_id, step_id, month, user_id, note) VALUES (?::uuid, ?::uuid, ?::date, ?::uuid, ?)", Actor.current().requireCompany(), id, month.atDay(1), Actor.current().userId(), note == null || note.isBlank() ? null : note.strip());
        else db.execute("DELETE FROM accounting.close_done WHERE step_id = ?::uuid AND month = ?::date", id, month.atDay(1));
        history.add(CLOSE_STEP, id, (done ? "done for " : "not done after all for ") + title(month));
    }

    /** Before a month is closed. */
    void need(YearMonth month) {
        var missing = missing(month);
        if (!missing.isEmpty()) throw Problem.conflict("Still to do for " + title(month) + ": " + String.join(", ", missing.subList(0, Math.min(5, missing.size()))) + (missing.size() > 5 ? " and " + (missing.size() - 5) + " more" : "") + ".");
    }

    List<String> missing(YearMonth month) {
        return db.fetch("SELECT s.name || ' (' || u.name || ')' FROM accounting.close_step s JOIN platform.app_user u ON u.id = s.assignee_id WHERE s.archived_at IS NULL AND s.needed"
                + " AND NOT EXISTS (SELECT 1 FROM accounting.close_done d WHERE d.step_id = s.id AND d.month = ?::date) ORDER BY s.due_day, s.name", month.atDay(1)).getValues(0, String.class);
    }

    /** Asks each person on the day a step is due, and once more a week later. */
    @Override
    public void run(LocalDate today) {
        var month = YearMonth.from(today).minusMonths(1);
        if (closed(month)) return;
        for (var s : db.fetch("SELECT s.id, s.name, s.assignee_id, s.due_day FROM accounting.close_step s WHERE s.archived_at IS NULL AND s.due_day IN (?, ?) AND EXISTS (SELECT 1 FROM accounting.settings)"
                + " AND NOT EXISTS (SELECT 1 FROM accounting.close_done d WHERE d.step_id = s.id AND d.month = ?::date)", today.getDayOfMonth(), today.getDayOfMonth() - 7, month.atDay(1)))
            notifications.remind(Notifications.Kind.ALERT, List.of(s.get(2, UUID.class)), (s.get(3, Integer.class) == today.getDayOfMonth() ? "Due today for " : "Late for ") + title(month) + ": " + s.get(1), CLOSE_STEP, s.get(0, UUID.class));
    }
}
