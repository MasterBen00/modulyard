package com.modulyard.platform.internal.records;

import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.OldData;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Throws away old data by the rules of the company, every morning. */
@Configuration
class KeepRules implements Daily {

    static final String KEEP_RULE = "organisation.keep_rule";

    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;
    private final List<OldData.Place> places;

    KeepRules(DSLContext db, Company.Current companies, ObjectProvider<Records> records, List<OldData> modules) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.places = modules.stream().flatMap(m -> m.places().stream()).sorted(java.util.Comparator.comparing(OldData.Place::title)).toList();
    }

    @Bean
    static OldData platformOldData() {
        return new OldData(OldData.Place.of("platform.notification", "Notifications that were read", "platform.notification", "created_at").only("t.read_at IS NOT NULL"));
    }

    @Bean
    RecordType keepRule() {
        return RecordType.forSetUp(KEEP_RULE, "Keep rule", "Keep rules", "platform.keep_rule", "what", Field.choice("what", "What to throw away", places.stream().flatMap(p -> Stream.of(p.key(), p.title())).toArray(String[]::new)).asRequired(),
                Field.of("months", "After so many months", Kind.WHOLE_NUMBER).asRequired(), Field.of("active", "Throw it away every morning, for good", Kind.YES_NO),
                Field.of("found", "Old enough when this was saved", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("removed", "Thrown away so far", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("ranOn", "Last on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.of("note", "Why, such as the law or your own promise", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(this::check);
    }

    private void check(Draft d) {
        if (!(d.get("months") instanceof Number months) || d.get("what") == null) return;
        if (months.intValue() < 1 || months.intValue() > 240) { d.problem("months", "Enter 1 to 240."); return; }
        if (db.fetchOne("SELECT 1 FROM platform.keep_rule WHERE what = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("what"), d.isNew() ? null : d.before().id()) != null) d.problem("what", "There is a rule for this already.");
        if (d.isNew()) d.set("removed", 0);
        d.set("found", db.fetchSingle(place(d.text("what")).count(), companies.get().today(), months.intValue()).get(0, Integer.class));
    }

    private OldData.Place place(String key) { return places.stream().filter(p -> p.key().equals(key)).findFirst().orElseThrow(); }

    @Override
    public void run(LocalDate today) {
        for (var rule : db.fetch("SELECT id, what, months FROM platform.keep_rule WHERE active AND archived_at IS NULL ORDER BY id")) {
            // A rule of a module that was taken out of the app waits until it is back.
            var place = places.stream().filter(p -> p.key().equals(rule.get(1))).findFirst().orElse(null);
            if (place == null) continue;
            var gone = db.fetch(place.delete(), today, rule.get(2, Integer.class)).getValues(0, UUID.class);
            if (gone.isEmpty()) continue;
            if (place.records()) db.execute("SELECT platform.forget(?::uuid[])", (Object) gone.toArray(UUID[]::new));
            var before = db.fetchSingle("SELECT removed FROM platform.keep_rule WHERE id = ?::uuid", rule.get(0)).get(0, Integer.class);
            records.getObject().set(KEEP_RULE, rule.get(0, UUID.class), Map.of("removed", before + gone.size(), "ranOn", today), "threw away " + companies.get().number(java.math.BigDecimal.valueOf(gone.size())));
        }
    }
}
