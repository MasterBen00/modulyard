package com.modulyard.risk.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Checks that need nobody to fill in anything, and the pack for the yearly meeting of the management. */
@Configuration
class ControlReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final int MOST = 500;

    private final DSLContext db;
    private final Company.Current companies;

    ControlReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    Report riskSamePerson(ObjectProvider<RecordType> types) {
        return new Report("risk.same_person", "Made and approved by one person", "Every record of any part of the app that the same person made, and later approved, released or paid. In a small company this can be fine. Otherwise a second person should look.", RiskTypes.REPORTS, List.of(FROM, TO, Field.link("person", "Only", Field.MEMBER)), a -> {
            var known = new HashMap<String, RecordType>();
            types.stream().forEach(t -> known.put(t.key(), t));
            var sheet = sheet(text("Person"), text("What"), text("Record"), text("What they did"), date("On"));
            int shown = 0;
            for (var r : db.fetch("""
                    SELECT u.name, h.record_type, h.record_id, h.action, (h.created_at AT TIME ZONE ?)::date FROM platform.record_history h JOIN platform.app_user u ON u.id = h.user_id
                     WHERE h.action ~ '^(approved|agreed|released|paid)( |$)' AND h.action !~ '^(approved|agreed|paid) (by|online|back|with)' AND (h.created_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR h.user_id = ?::uuid)
                       AND EXISTS (SELECT 1 FROM platform.record_history m WHERE m.record_type = h.record_type AND m.record_id = h.record_id AND m.action = 'created' AND m.user_id = h.user_id)
                     ORDER BY h.id DESC LIMIT ?""", companies.get().timeZone().getId(), companies.get().timeZone().getId(), a.date("from"), a.date("to"), a.link("person"), a.link("person"), MOST)) {
                var type = known.get(r.get(1, String.class));
                if (type == null) continue;
                // Whoever may not open such a record sees that it happened, not what it is called.
                boolean may = Actor.current().can(type.key() + ".view");
                sheet.row(0, may ? "/r/" + type.key() + "/" + r.get(2) : null, r.get(0), type.title(), may ? name(type, r.get(2, UUID.class)) : "You may not open this", r.get(3), r.get(4));
                shown++;
            }
            return sheet.note(shown == 0 ? "Nothing found. Everything approved here was made by somebody else." : shown + (shown == MOST ? ", the newest ones. Choose fewer days to see the others." : " found.")).done();
        });
    }

    private String name(RecordType type, UUID id) {
        var row = db.fetchOne("SELECT " + type.nameField().replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT) + "::text FROM " + type.table() + " WHERE id = ?::uuid", id);
        return row == null ? "Not there any more" : row.get(0, String.class);
    }

    @Bean
    Report riskProofs() {
        return new Report("risk.proofs", "Requirements and their proof", "What shows that each requirement is met. One proof can count for several.", RiskTypes.REPORTS, List.of(), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Requirement"), text("Do we meet it"), text("Proof"), text("Part"), date("Good until"));
            for (var r : db.fetch("""
                    SELECT q.id, q.name, q.state, p.id, p.name, l.part, p.valid_until FROM risk.requirement q LEFT JOIN (risk.paper_requirement l JOIN risk.paper p ON p.id = l.parent_id AND p.archived_at IS NULL) ON l.requirement_id = q.id
                     WHERE q.archived_at IS NULL ORDER BY lower(q.name), q.id, p.valid_until NULLS FIRST""")) {
                var until = r.get(6, LocalDate.class);
                var state = switch (r.get(2, String.class)) { case "MET" -> "Yes"; case "PARTLY" -> "Partly"; case "NOT_MET" -> "No"; default -> "Not checked yet"; };
                sheet.row(0, r.get(3) == null ? "/r/" + REQUIREMENT + "/" + r.get(0) : "/r/" + PAPER + "/" + r.get(3), r.get(1), state, r.get(3) == null ? "No proof" : until != null && until.isBefore(today) ? r.get(4) + " (over)" : r.get(4), r.get(5), until);
            }
            return sheet.done();
        });
    }

    @Bean
    Report riskReview() {
        return new Report("risk.review", "Pack for the management review", "The figures a management looks at once or twice a year, for these days and for as many days before them.", RiskTypes.REPORTS, List.of(FROM, TO), a -> {
            var from = a.date("from");
            var to = a.date("to");
            long days = to.toEpochDay() - from.toEpochDay() + 1;
            var today = companies.get().today();
            var zone = companies.get().timeZone().getId().replace("'", "");
            var sheet = sheet(text("What"), number("These days"), number("Before"));
            sheet.heading("What happened");
            for (var line : List.of(
                    new String[] {"Accidents", "SELECT count(*) FROM risk.incident WHERE kind = 'ACCIDENT' AND (happened_at AT TIME ZONE '" + zone + "')::date", "risk.incidents"},
                    new String[] {"Incidents", "SELECT count(*) FROM risk.incident WHERE kind = 'INCIDENT' AND (happened_at AT TIME ZONE '" + zone + "')::date", "risk.incidents"},
                    new String[] {"Near misses reported", "SELECT count(*) FROM risk.incident WHERE kind = 'NEAR_MISS' AND (happened_at AT TIME ZONE '" + zone + "')::date", "risk.incidents"},
                    new String[] {"Duties that were due", "SELECT count(*) FROM risk.task WHERE archived_at IS NULL AND state <> 'EXCUSED' AND due_on", "risk.duties"},
                    new String[] {"Duties done in time", "SELECT count(*) FROM risk.task WHERE archived_at IS NULL AND state = 'DONE' AND (done_at AT TIME ZONE '" + zone + "')::date <= due_on AND due_on", "risk.duties"},
                    new String[] {"Audits with a report", "SELECT count(*) FROM risk.audit WHERE (reported_at AT TIME ZONE '" + zone + "')::date", null},
                    new String[] {"Serious findings in them", "SELECT count(*) FROM risk.finding f JOIN risk.audit t ON t.id = f.audit_id WHERE f.kind = 'MAJOR' AND f.archived_at IS NULL AND (t.reported_at AT TIME ZONE '" + zone + "')::date", null},
                    new String[] {"Minor findings in them", "SELECT count(*) FROM risk.finding f JOIN risk.audit t ON t.id = f.audit_id WHERE f.kind = 'MINOR' AND f.archived_at IS NULL AND (t.reported_at AT TIME ZONE '" + zone + "')::date", null}))
                sheet.row(1, line[2] == null ? null : "/reports/" + line[2], line[0], count(line[1] + " BETWEEN ?::date AND ?::date", from, to), count(line[1] + " BETWEEN ?::date AND ?::date", from.minusDays(days), from.minusDays(1)));
            sheet.heading("How it is today");
            for (var line : List.of(
                    new String[] {"Open actions", "SELECT count(*) FROM risk.action WHERE state = 'OPEN' AND archived_at IS NULL", "risk.actions"},
                    new String[] {"Open actions that are late", "SELECT count(*) FROM risk.action WHERE state = 'OPEN' AND archived_at IS NULL AND due_on < '" + today + "'", "risk.actions"},
                    new String[] {"Duties that are late", "SELECT count(*) FROM risk.task WHERE state = 'OPEN' AND archived_at IS NULL AND due_on < '" + today + "'", "risk.duties"},
                    new String[] {"High and extreme risks", "SELECT count(*) FROM risk.risk WHERE archived_at IS NULL AND level IN ('HIGH', 'EXTREME')", null},
                    new String[] {"Requirements that are met", "SELECT count(*) FROM risk.requirement WHERE archived_at IS NULL AND state = 'MET'", "risk.proofs"},
                    new String[] {"Requirements not met, or partly", "SELECT count(*) FROM risk.requirement WHERE archived_at IS NULL AND state IN ('PARTLY', 'NOT_MET')", "risk.proofs"},
                    new String[] {"Requirements nobody checked", "SELECT count(*) FROM risk.requirement WHERE archived_at IS NULL AND state = 'UNKNOWN'", "risk.proofs"},
                    new String[] {"Licences that are over", "SELECT count(*) FROM risk.licence WHERE archived_at IS NULL AND state <> 'ENDED' AND valid_until < '" + today + "'", "risk.licences"}))
                sheet.row(1, line[2] == null ? null : "/reports/" + line[2], line[0], count(line[1]), null);
            return sheet.note("Compared with " + companies.get().date(from.minusDays(days)) + " to " + companies.get().date(from.minusDays(1)) + ".").done();
        });
    }

    private BigDecimal count(String sql, Object... values) { return BigDecimal.valueOf(db.fetchSingle(sql, values).get(0, Long.class)); }
}
