package com.modulyard.crm.internal;

import static com.modulyard.platform.reports.Report.*;

import com.modulyard.crm.Crm;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What each seller should bring, what they promise themselves, and what a manager agreed to. */
@Configuration
class Targets {

    private final ObjectProvider<Records> records;
    private final DSLContext db;
    private final Company.Current companies;

    Targets(ObjectProvider<Records> records, DSLContext db, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.companies = companies;
    }

    private static boolean own(Rec r) { return r.get("personId").equals(Actor.current().userId()); }

    @Bean
    RecordType crmTarget() {
        return new RecordType(Crm.TARGET, "Seller target", "Seller targets", "crm.target", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("personId", "Seller", Field.MEMBER).asRequired(), Field.of("startsOn", "From", Kind.DATE).asRequired(), Field.of("endsOn", "Until", Kind.DATE).asRequired(),
                Field.of("target", "Target", Kind.MONEY).asRequired(), Field.of("promised", "What the seller promises", Kind.MONEY), Field.of("why", "What this is built on", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("state", "State", "OPEN", "Open", "PROMISED", "Promised", "AGREED", "Agreed").asReadOnly(), Field.of("promisedOn", "Promised on", Kind.DATE).asReadOnly().hiddenInList(), Field.link("agreedById", "Agreed by", Field.MEMBER).asReadOnly().hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "AGREED") ? Optional.of("This was agreed. Open it again to change it.") : Optional.empty())
                .action(new Action("promise", "I promise this", Crm.TARGET + ".view", true, r -> r.is("state", "OPEN") && own(r), r -> {
                    if (r.get("promised") == null) throw Problem.conflict("Write first what you promise.");
                    records.getObject().set(Crm.TARGET, r.id(), Map.of("state", "PROMISED", "promisedOn", companies.get().today()), "promised");
                }))
                .action(new Action("agree", "Agree", CrmTypes.REPORTS, true, r -> r.is("state", "PROMISED") && !own(r), r -> records.getObject().set(Crm.TARGET, r.id(), Map.of("state", "AGREED", "agreedById", Actor.current().userId()), "agreed")))
                .action(new Action("again", "Open again", CrmTypes.REPORTS, true, r -> !r.is("state", "OPEN"), r -> {
                    var values = new java.util.HashMap<String, Object>();
                    values.put("state", "OPEN");
                    values.put("promisedOn", null);
                    values.put("agreedById", null);
                    records.getObject().set(Crm.TARGET, r.id(), values, "opened again");
                }));
    }

    private void check(Draft d) {
        d.setIfEmpty("state", "OPEN");
        if (d.get("target") != null && d.number("target").signum() <= 0) d.problem("target", "This must be more than zero.");
        if (d.get("promised") != null && d.number("promised").signum() < 0) d.problem("promised", "This cannot be below zero.");
        if (d.get("personId") == null || d.get("startsOn") == null || d.get("endsOn") == null) return;
        if (d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        boolean own = d.get("personId").equals(Actor.current().userId()), manages = Actor.current().can(CrmTypes.REPORTS);
        // Sellers write only what they promise. The target comes from somebody who sees all figures.
        if (!manages && (d.isNew() || changed(d, "target") || changed(d, "startsOn") || changed(d, "endsOn") || changed(d, "personId"))) d.problem("target", "Only a manager sets the target.");
        if (!own && !d.isNew() && changed(d, "promised")) d.problem("promised", "Only the seller promises something.");
        if (db.fetchOne("SELECT 1 FROM crm.target WHERE person_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND daterange(starts_on, ends_on, '[]') && daterange(?::date, ?::date, '[]') LIMIT 1", d.get("personId"), d.isNew() ? null : d.before().id(), d.get("startsOn"), d.get("endsOn")) != null)
            d.problem("startsOn", "This person has a target for some of these days already.");
        d.set("ownerId", d.get("personId"));
        d.set("name", db.fetchOne("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.get("personId")).get(0, String.class) + ", " + companies.get().date(d.date("startsOn")) + " to " + companies.get().date(d.date("endsOn")));
    }

    private static boolean changed(Draft d, String name) {
        Object a = d.before().get(name), b = d.get(name);
        return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) != 0 : !Objects.equals(a, b);
    }

    @Bean
    Report crmTargets() {
        return new Report("crm.targets", "Targets and promises", "What each seller won in the time of their target, what open deals may still bring in it, and what they promised. Likely means won, plus value times chance of deals expected before the end.", CrmTypes.REPORTS, List.of(Field.of("on", "Targets that count on", Kind.DATE)), a -> {
            var on = a.date("on") == null ? companies.get().today() : a.date("on");
            var sheet = sheet(text("Seller"), date("Until"), money("Target"), money("Won"), number("Reached %"), money("Likely"), money("Promised"), text("Agreed"), money("Won above or below the promise"));
            var sums = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT t.id, u.name, t.ends_on, t.target, coalesce(d.won, 0), coalesce(d.won, 0) + coalesce(d.likely, 0), t.promised, CASE t.state WHEN 'AGREED' THEN 'Yes' WHEN 'PROMISED' THEN 'Not yet' END FROM crm.target t JOIN platform.app_user u ON u.id = t.person_id
                      CROSS JOIN LATERAL (SELECT round(sum(x.value * s.part) FILTER (WHERE x.state = 'WON' AND x.closed_on BETWEEN t.starts_on AND t.ends_on), 2) AS won, round(sum(x.value * s.part * x.chance / 100) FILTER (WHERE x.state = 'OPEN' AND x.expected_on <= t.ends_on), 2) AS likely
                             FROM crm.deal x CROSS JOIN LATERAL (SELECT CASE WHEN x.owner_id = t.person_id THEN 1 - coalesce(sum(h.percent), 0) / 100 ELSE coalesce(sum(h.percent) FILTER (WHERE h.person_id = t.person_id), 0) / 100 END AS part FROM crm.deal_share h WHERE h.parent_id = x.id) s
                             WHERE x.archived_at IS NULL AND (x.owner_id = t.person_id OR EXISTS (SELECT 1 FROM crm.deal_share h WHERE h.parent_id = x.id AND h.person_id = t.person_id))) d
                     WHERE t.archived_at IS NULL AND ?::date BETWEEN t.starts_on AND t.ends_on ORDER BY u.name, t.id""", on)) {
                BigDecimal target = r.get(3, BigDecimal.class), won = r.get(4, BigDecimal.class), likely = r.get(5, BigDecimal.class), promised = r.get(6, BigDecimal.class);
                sheet.row(0, "/r/" + Crm.TARGET + "/" + r.get(0), r.get(1), r.get(2, LocalDate.class), target, won, won.multiply(BigDecimal.valueOf(100)).divide(target, 0, RoundingMode.HALF_UP), likely, promised, r.get(7), promised == null ? null : won.subtract(promised));
                var row = new BigDecimal[] {target, won, likely, promised == null ? BigDecimal.ZERO : promised};
                for (int i = 0; i < 4; i++) sums[i] = sums[i].add(row[i]);
            }
            return sheet.total("Total", null, sums[0], sums[1], sums[0].signum() == 0 ? null : sums[1].multiply(BigDecimal.valueOf(100)).divide(sums[0], 0, RoundingMode.HALF_UP), sums[2], sums[3], null, null).done();
        });
    }
}
