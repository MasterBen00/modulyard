package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.AREA;
import static com.modulyard.crm.Crm.INTEREST;
import static com.modulyard.crm.Crm.LEAD;
import static com.modulyard.crm.Crm.SCORE_RULE;
import static com.modulyard.crm.Crm.SOURCE;

import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Adds up the points of each open lead, so the best ones are called first. */
@Component
class Scores implements Daily {

    record Reason(String text, int points) {}

    /** The rules that fit a lead "l" on a day. */
    private static final String FITS = """
            r.archived_at IS NULL AND CASE r.what WHEN 'SOURCE' THEN l.source_id = r.source_id WHEN 'INTEREST' THEN l.interest_id = r.interest_id WHEN 'AREA' THEN l.area_id = r.area_id WHEN 'EMAIL' THEN l.email IS NOT NULL WHEN 'PHONE' THEN l.phone IS NOT NULL
                WHEN 'ORGANISATION' THEN l.organisation IS NOT NULL WHEN 'VALUE' THEN l.value >= r.number WHEN 'ACTIVE' THEN EXISTS (SELECT 1 FROM crm.activity a WHERE a.lead_id = l.id AND a.done AND a.archived_at IS NULL AND a.date > ?::date - r.number::int)
                ELSE l.created_at::date <= ?::date - r.number::int AND NOT EXISTS (SELECT 1 FROM crm.activity a WHERE a.lead_id = l.id AND a.done AND a.archived_at IS NULL AND a.date > ?::date - r.number::int) END""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Scores(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    /** @param lead only this one, or null for all; @param without a rule that is about to go, or null */
    void count(UUID lead, UUID without) {
        var today = companies.get().today();
        // The score is worked out, not typed, so it is no new version of the lead.
        db.execute("""
                UPDATE crm.lead x SET score = n.score FROM (SELECT l.id, (SELECT CASE WHEN count(*) = 0 THEN NULL ELSE coalesce(sum(r.points) FILTER (WHERE %s), 0)::int END FROM crm.score_rule r WHERE r.archived_at IS NULL AND r.id IS DISTINCT FROM ?::uuid) AS score
                         FROM crm.lead l WHERE l.state IN ('NEW', 'WORKING') AND l.archived_at IS NULL AND (?::uuid IS NULL OR l.id = ?::uuid)) n
                 WHERE x.id = n.id AND x.score IS DISTINCT FROM n.score""".formatted(FITS), today, today, today, without, lead, lead);
    }

    List<Reason> reasons(UUID lead) {
        records.getObject().get(LEAD, lead);
        var today = companies.get().today();
        return db.fetch("SELECT r.name, r.points FROM crm.lead l JOIN crm.score_rule r ON " + FITS + " WHERE l.id = ?::uuid ORDER BY r.points DESC, r.name", today, today, today, lead).map(r -> new Reason(r.get(0, String.class), r.get(1, Integer.class)));
    }

    @Override
    public void run(LocalDate today) {
        count(null, null);
    }

    @Configuration
    static class Types {
        @Bean
        RecordType scoreRule(ObjectProvider<Scores> scores) {
            return RecordType.forSetUp(SCORE_RULE, "Lead score rule", "Lead score rules", "crm.score_rule", "name", Field.text("name", "Name, shown as the reason").asRequired().searchable(),
                    Field.choice("what", "Give points when", "SOURCE", "It came from", "INTEREST", "They are interested in", "AREA", "They are in the area", "EMAIL", "The email is known", "PHONE", "The phone number is known", "ORGANISATION", "The organisation is known",
                            "VALUE", "It is worth at least", "ACTIVE", "Something was done in the last days", "SILENT", "Nothing was done for some days").asRequired(),
                    Field.link("sourceId", "Source", SOURCE).hiddenInList(), Field.link("interestId", "Interest", INTEREST).hiddenInList(), Field.link("areaId", "Area", AREA).hiddenInList(), Field.of("number", "Worth at least, or number of days", Kind.DECIMAL).hiddenInList(),
                    Field.of("points", "Points. Below zero takes some off", Kind.WHOLE_NUMBER).asRequired())
                    .sortedBy("-points").beforeSave(d -> {
                        var what = d.text("what");
                        if (what == null) return;
                        for (var pair : List.of(List.of("SOURCE", "sourceId", "Choose the source."), List.of("INTEREST", "interestId", "Choose the interest."), List.of("AREA", "areaId", "Choose the area."))) {
                            // Something left over from another choice would never be seen again.
                            if (!what.equals(pair.get(0))) d.set(pair.get(1), null);
                            else if (d.get(pair.get(1)) == null) d.problem(pair.get(1), pair.get(2));
                        }
                        if (!List.of("VALUE", "ACTIVE", "SILENT").contains(what)) d.set("number", null);
                        else if (d.number("number") == null || d.number("number").signum() <= 0) d.problem("number", "Enter a number above zero.");
                        else if (!what.equals("VALUE") && (d.number("number").stripTrailingZeros().scale() > 0 || d.number("number").compareTo(BigDecimal.valueOf(3650)) > 0)) d.problem("number", "Enter whole days, at most 3650.");
                        if (d.get("points") instanceof Integer p && (p == 0 || Math.abs(p) > 100)) d.problem("points", "Use between -100 and 100, but not 0.");
                    }).afterSave(r -> scores.getObject().count(null, null)).beforeArchive(r -> scores.getObject().count(null, r.id()));
        }
    }
}
