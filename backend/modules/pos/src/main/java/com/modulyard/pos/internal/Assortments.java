package com.modulyard.pos.internal;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.pos.Pos;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Assortments {

    static final String TYPE = "pos.assortment";
    static final String REVIEW = TYPE + ".review";
    static final String PUBLISH = TYPE + ".publish";

    @Bean
    RecordType posAssortment(DSLContext db, ObjectProvider<Records> records) {
        return new RecordType(TYPE, "Till assortment", "Till assortments", "pos.assortment", "name",
                Field.text("name", "Name").asRequired().searchable(),
                Field.choice("state", "State", "DRAFT", "Draft", "REVIEWED", "Reviewed", "PUBLISHED", "Published").asReadOnly(),
                Field.of("reviewedAt", "Reviewed at", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.of("publishedAt", "Published at", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.lines("shops", "Shop rules", "pos.assortment_shop", Field.link("rulesId", "Shop rules", Pos.SHOP_RULES).asRequired()),
                Field.lines("items", "Items for sale", "pos.assortment_item", Field.link("itemId", "Item", Catalogue.ITEM).asRequired()))
                .beforeSave(d -> {
                    if (repeated(d.lines("shops"), "rulesId")) d.problem("shops", "Choose each set of shop rules once.");
                    if (repeated(d.lines("items"), "itemId")) d.problem("items", "Choose each item once.");
                })
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This assortment has been reviewed."))
                .beforeArchive(r -> {
                    if (!r.is("state", "DRAFT")) throw Problem.conflict("Reviewed assortments are kept as release history.");
                })
                .action(new Action("review", "Mark reviewed", REVIEW, true, r -> r.is("state", "DRAFT"), r -> {
                    check(db, r.id());
                    records.getObject().set(TYPE, r.id(), Map.of("state", "REVIEWED", "reviewedAt", OffsetDateTime.now()), "assortment reviewed");
                }))
                .action(new Action("reopen", "Reopen draft", REVIEW, true, r -> r.is("state", "REVIEWED"), r -> {
                    var values = new java.util.HashMap<String, Object>();
                    values.put("state", "DRAFT");
                    values.put("reviewedAt", null);
                    records.getObject().set(TYPE, r.id(), values, "assortment reopened");
                }))
                .action(new Action("publish", "Publish to tills", PUBLISH, true, r -> r.is("state", "REVIEWED"), r -> publish(db, records.getObject(), r)));
    }

    private static boolean repeated(List<Map<String, Object>> lines, String field) {
        var chosen = new HashSet<>();
        return lines.stream().map(l -> l.get(field)).anyMatch(id -> id != null && !chosen.add(id));
    }

    private static void check(DSLContext db, UUID id) {
        if (db.fetchOne("SELECT 1 FROM pos.assortment_shop WHERE parent_id = ?::uuid LIMIT 1", id) == null)
            throw Problem.invalid("Choose at least one set of shop rules.");
        if (db.fetchOne("SELECT 1 FROM pos.assortment_item WHERE parent_id = ?::uuid LIMIT 1", id) == null)
            throw Problem.invalid("Choose at least one item to sell.");
        if (db.fetchOne("""
                SELECT 1 FROM pos.assortment_item a JOIN catalogue.item i ON i.id = a.item_id
                WHERE a.parent_id = ?::uuid AND (i.archived_at IS NOT NULL OR i.state <> 'ACTIVE') LIMIT 1
                """, id) != null) throw Problem.invalid("Choose active catalogue items before publishing.");
    }

    private static void publish(DSLContext db, Records records, Rec release) {
        var shops = db.fetch("""
                SELECT r.id, r.archived_at FROM pos.assortment_shop s
                JOIN pos.shop_rules r ON r.id = s.rules_id
                WHERE s.parent_id = ?::uuid ORDER BY r.id FOR UPDATE OF r
                """, release.id());
        // Read the active release again after obtaining the locks. A concurrent publisher may have just changed it.
        var reviewed = (OffsetDateTime) release.get("reviewedAt");
        var ids = shops.getValues(0, UUID.class).toArray(UUID[]::new);
        if (shops.stream().anyMatch(shop -> shop.get(1) != null))
            throw Problem.conflict("Some selected shop rules were archived. Reopen the draft and choose active rules.");
        if (db.fetchOne("""
                SELECT 1 FROM pos.shop_rules r JOIN pos.assortment a ON a.id = r.assortment_id
                WHERE r.id = ANY(?::uuid[]) AND a.published_at > ?::timestamptz LIMIT 1
                """, (Object) ids, reviewed) != null)
            throw Problem.conflict("A newer assortment was published after this review. Reopen the draft and review it again.");
        check(db, release.id());
        records.set(TYPE, release.id(), Map.of("state", "PUBLISHED", "publishedAt", OffsetDateTime.now()), "assortment published");
        db.execute("UPDATE pos.shop_rules SET assortment_id = ?::uuid WHERE id = ANY(?::uuid[])", release.id(), ids);
    }
}
