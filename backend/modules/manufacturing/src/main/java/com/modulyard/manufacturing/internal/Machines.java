package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.*;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** When work centres stood still, how well they were used, and what was done so a problem does not come back. */
@Configuration
class Machines {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Machines(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    @Bean
    RecordType machineStop() {
        return new RecordType(STOP, "Machine stop", "Machine stops", "manufacturing.stop", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("centreId", "Work centre", CENTRE).asRequired(),
                Field.choice("why", "Why", "BROKEN", "Broken", "SETUP", "Setting up or changing over", "MATERIAL", "No material", "PEOPLE", "Nobody to work", "POWER", "No power, gas or water", "CARE", "Planned care", "OTHER", "Something else").asRequired(),
                Field.of("startedAt", "Stopped at, empty for now", Kind.MOMENT), Field.of("endedAt", "Running again at", Kind.MOMENT), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startedAt").beforeSave(d -> {
                    if (d.get("startedAt") == null) d.set("startedAt", OffsetDateTime.now());
                    OffsetDateTime from = (OffsetDateTime) d.get("startedAt"), to = (OffsetDateTime) d.get("endedAt");
                    var soon = OffsetDateTime.now().plusMinutes(5);
                    if (from.isAfter(soon)) d.problem("startedAt", "This time has not come yet.");
                    if (to != null && to.isAfter(soon)) d.problem("endedAt", "This time has not come yet.");
                    if (to != null && to.isBefore(from)) d.problem("endedAt", "This is before it stopped.");
                    if (d.get("centreId") == null) return;
                    // Two stops at once would count the same time twice.
                    if (db.fetchOne("SELECT 1 FROM manufacturing.stop WHERE centre_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND tstzrange(started_at, ended_at) && tstzrange(?::timestamptz, ?::timestamptz) LIMIT 1", d.get("centreId"), d.isNew() ? null : d.before().id(), from, to) != null)
                        d.problem("startedAt", "This work centre has another stop at that time.");
                    d.set("name", db.fetchOne("SELECT name FROM manufacturing.work_centre WHERE id = ?::uuid", d.get("centreId")).get(0, String.class) + ", " + companies.get().date(from.atZoneSameInstant(companies.get().timeZone()).toLocalDate()));
                })
                .action(new Action("run", "Running again", STOP + ".edit", false, r -> r.get("endedAt") == null, r -> records.getObject().set(STOP, r.id(), Map.of("endedAt", OffsetDateTime.now()), "running again")));
    }

    @Bean NumberSeries problemNumbers() { return new NumberSeries("NC", "Problem reports"); }

    @Bean
    RecordType problemReport(ObjectProvider<Numbers> numbers) {
        return new RecordType(PROBLEM, "Problem report", "Problem reports", "manufacturing.problem", "title", Field.text("number", "Number").asReadOnly().searchable(), Field.text("title", "Problem").asRequired().searchable(), Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(),
                Field.of("date", "Found on", Kind.DATE).startingWith("TODAY").asRequired(), Field.link("itemId", "Product", Catalogue.ITEM), Field.link("orderId", "Production order", ORDER).hiddenInList(), Field.link("checkId", "Quality check", CHECK).hiddenInList(), Field.link("personId", "Who looks after it", Field.MEMBER),
                Field.of("what", "What happened", Kind.LONG_TEXT).hiddenInList(), Field.of("firstHelp", "What was done right away", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("causeKind", "The cause lies in", "PEOPLE", "People", "MACHINE", "Machine", "MATERIAL", "Material", "METHOD", "Way of working", "MEASURING", "Measuring", "PLACE", "Surroundings"), Field.of("cause", "Real cause", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("actions", "So it does not come back", "manufacturing.problem_action", Field.text("what", "What to do").asRequired(), Field.link("personId", "Who", Field.MEMBER), Field.of("untilOn", "Until", Kind.DATE), Field.of("done", "Done", Kind.YES_NO)),
                Field.of("result", "Did it help, and how do we know", Kind.LONG_TEXT).hiddenInList(), Field.of("closedOn", "Closed on", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    d.setIfEmpty("state", "OPEN");
                    if (d.isNew()) d.set("number", numbers.getObject().next("NC", companies.get().today(), null));
                    if (d.get("date") != null && d.date("date").isAfter(companies.get().today())) d.problem("date", "This day has not come yet.");
                }).lockedWhen(r -> r.is("state", "CLOSED") ? Optional.of("This is closed. Open it again to change it.") : Optional.empty())
                .action(new Action("close", "Close", PROBLEM + ".edit", false, r -> r.is("state", "OPEN"), r -> {
                    if (r.get("cause") == null) throw Problem.conflict("Write the real cause first.");
                    if (r.lines("actions").isEmpty()) throw Problem.conflict("Write first what you did so it does not come back.");
                    if (r.lines("actions").stream().anyMatch(l -> !Boolean.TRUE.equals(l.get("done")))) throw Problem.conflict("Something on the list is not done yet.");
                    if (r.get("result") == null) throw Problem.conflict("Write first if it helped.");
                    records.getObject().set(PROBLEM, r.id(), Map.of("state", "CLOSED", "closedOn", companies.get().today()), "closed");
                }))
                .action(new Action("again", "Open again", PROBLEM + ".edit", true, r -> r.is("state", "CLOSED"), r -> {
                    var values = new HashMap<String, Object>();
                    values.put("state", "OPEN");
                    values.put("closedOn", null);
                    records.getObject().set(PROBLEM, r.id(), values, "opened again");
                }));
    }

    private static final String STOPPED = "(extract(epoch FROM least(coalesce(s.ended_at, now()), (?::date + 1)::timestamp AT TIME ZONE z.zone) - greatest(s.started_at, ?::date::timestamp AT TIME ZONE z.zone)) / 60)::numeric";
    private static final String ZONE = "(SELECT time_zone AS zone FROM platform.company WHERE id = platform.current_company()) z";
    private static final List<Field> DAYS = List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE));

    @Bean
    Report machineUse() {
        return new Report("manufacturing.machines", "How well machines are used", "Available is the part of the working time a work centre did not stand still. Speed is the planned time of what was made against the time it was available. Good is the part that was not thrown away. The three together show how much of the time made good pieces.", ManufacturingTypes.REPORTS, DAYS, a -> {
            var sheet = sheet(text("Work centre"), number("Days used"), number("Working minutes"), number("Stopped minutes"), number("Available %"), number("Speed %"), number("Good %"), number("All together %"));
            // A step that ran on more days counts for the part of its time in these days.
            for (var r : db.fetch("""
                    SELECT c.id, c.name, d.days, d.days * c.day_hours * 60, coalesce(s.minutes, 0), coalesce(w.planned, 0), coalesce(w.good, 0), coalesce(w.pieces, 0) FROM manufacturing.work_centre c
                      CROSS JOIN LATERAL (SELECT count(*) AS days FROM (SELECT k.date FROM manufacturing.work_cost k JOIN manufacturing.work_order o ON o.id = k.work_order_id WHERE o.centre_id = c.id AND k.minutes > 0 AND NOT k.planned AND k.date BETWEEN ?::date AND ?::date
                             UNION SELECT (s.started_at AT TIME ZONE z.zone)::date FROM manufacturing.stop s CROSS JOIN %1$s WHERE s.centre_id = c.id AND s.archived_at IS NULL AND (s.started_at AT TIME ZONE z.zone)::date BETWEEN ?::date AND ?::date) x) d
                      CROSS JOIN LATERAL (SELECT sum(%2$s) AS minutes FROM manufacturing.stop s CROSS JOIN %1$s WHERE s.centre_id = c.id AND s.archived_at IS NULL AND (s.started_at AT TIME ZONE z.zone)::date <= ?::date AND (coalesce(s.ended_at, now()) AT TIME ZONE z.zone)::date >= ?::date) s
                      CROSS JOIN LATERAL (SELECT sum((o.setup_minutes + o.run_minutes * (o.good + o.scrapped)) * t.part) AS planned, sum(o.good * t.part) AS good, sum((o.good + o.scrapped) * t.part) AS pieces FROM manufacturing.work_order o
                             CROSS JOIN LATERAL (SELECT sum(k.minutes) FILTER (WHERE k.date BETWEEN ?::date AND ?::date) / nullif(sum(k.minutes), 0) AS part FROM manufacturing.work_cost k WHERE k.work_order_id = o.id AND k.kind = 'LABOUR' AND NOT k.planned) t WHERE o.centre_id = c.id) w
                     WHERE d.days > 0 ORDER BY c.name, c.id""".formatted(ZONE, STOPPED), a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("from"), a.date("to"))) {
                BigDecimal time = r.get(3, BigDecimal.class), stopped = r.get(4, BigDecimal.class).min(time), open = time.subtract(stopped), planned = r.get(5, BigDecimal.class), good = r.get(6, BigDecimal.class), pieces = r.get(7, BigDecimal.class);
                // planned / time × good / pieces is the same as the three parts multiplied, without rounding in between.
                var all = pieces.signum() == 0 ? null : ManufacturingReports.percent(planned.multiply(good), time.multiply(pieces));
                sheet.row(0, "/r/" + CENTRE + "/" + r.get(0), r.get(1), r.get(2), time.setScale(0, RoundingMode.HALF_UP), stopped.setScale(0, RoundingMode.HALF_UP), ManufacturingReports.percent(open, time), ManufacturingReports.percent(planned, open), ManufacturingReports.percent(good, pieces), all);
            }
            return sheet.note("A day counts when somebody recorded time or a stop at the work centre. Its hours a day are set on the work centre.").done();
        });
    }

    @Bean
    Report machineStops() {
        return new Report("manufacturing.stops", "Why machines stood still", "The longest first.", ManufacturingTypes.REPORTS, DAYS, a -> {
            var sheet = sheet(text("Work centre"), text("Why"), number("Times"), number("Minutes"), number("Minutes each time"));
            for (var r : db.fetch("""
                    SELECT c.name, CASE s.why WHEN 'BROKEN' THEN 'Broken' WHEN 'SETUP' THEN 'Setting up or changing over' WHEN 'MATERIAL' THEN 'No material' WHEN 'PEOPLE' THEN 'Nobody to work' WHEN 'POWER' THEN 'No power, gas or water' WHEN 'CARE' THEN 'Planned care' ELSE 'Something else' END, count(*), round(sum(%2$s)), round(avg(%2$s))
                      FROM manufacturing.stop s CROSS JOIN %1$s JOIN manufacturing.work_centre c ON c.id = s.centre_id WHERE s.archived_at IS NULL AND (s.started_at AT TIME ZONE z.zone)::date <= ?::date AND (coalesce(s.ended_at, now()) AT TIME ZONE z.zone)::date >= ?::date
                     GROUP BY c.name, s.why ORDER BY 4 DESC, 1, 2""".formatted(ZONE, STOPPED), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"))) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            return sheet.done();
        });
    }
}
