package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.PAGE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The pages of the company, as a tree. Each version is in the history of the page, like with every record. */
@RestController
@RequestMapping("/api/documents/wiki")
class Wiki {

    private static final int MOST = 5000, LONGEST = 200_000;

    record Leaf(UUID id, UUID parentId, String name, boolean old) {}
    record NewPage(String name, UUID parentId, String aboutType, UUID aboutId) {}
    record Made(UUID id) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;

    Wiki(DSLContext db, Records records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    /** @param aboutType with aboutId: only the pages about this record */
    @GetMapping
    @Transactional(readOnly = true)
    public List<Leaf> tree(@RequestParam(required = false) String aboutType, @RequestParam(required = false) UUID aboutId) {
        // Someone who may see only their own pages gets a tree of those.
        var own = Actor.current().require(PAGE + ".view") != Scope.ALL;
        if (aboutId != null) records.get(aboutType, aboutId);
        return db.resultQuery("SELECT id, parent_id, name, coalesce(check_on < ?::date, false) FROM documents.page WHERE archived_at IS NULL AND (NOT ? OR owner_id = ?::uuid) AND (?::uuid IS NULL OR (about_type = ? AND about_id = ?::uuid)) ORDER BY rank, lower(name), id LIMIT " + MOST,
                companies.get().today(), own, Actor.current().userId(), aboutId, aboutType, aboutId).fetch(r -> new Leaf(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Boolean.class)));
    }

    @PostMapping
    @Transactional
    public Made add(@RequestBody NewPage page) {
        if ((page.aboutType() == null) != (page.aboutId() == null)) throw Problem.invalid("Say which record the page is about.");
        if (page.aboutId() != null) records.get(page.aboutType(), page.aboutId());
        var values = new HashMap<String, Object>();
        values.put("name", page.name());
        values.put("parentId", page.parentId());
        var id = records.create(PAGE, values);
        if (page.aboutId() != null) db.execute("UPDATE documents.page SET about_type = ?, about_id = ?::uuid WHERE id = ?::uuid", page.aboutType(), page.aboutId(), id);
        return new Made(id);
    }

    @Configuration
    static class Types {

        @Bean
        RecordType documentsPage(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Company.Current> companies) {
            return new RecordType(PAGE, "Wiki page", "Wiki pages", "documents.page", "name", Field.text("name", "Title").asRequired().searchable(), Field.link("parentId", "Below page", PAGE), Field.of("text", "Text", Kind.LONG_TEXT).searchable().hiddenInList(),
                    Field.of("rank", "Place among its neighbours, the lowest first", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("checkMonths", "Check it again after how many months", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("checkOn", "Check again on", Kind.DATE).asReadOnly())
                    .beforeSave(d -> {
                        d.setIfEmpty("text", "");
                        d.setIfEmpty("rank", 0);
                        if (d.text("text") != null && d.text("text").length() > LONGEST) d.problem("text", "Use at most 200,000 characters. Make a second page for the rest.");
                        var months = d.get("checkMonths") instanceof Integer n ? n : null;
                        if (months != null && (months < 1 || months > 60)) d.problem("checkMonths", "Enter between 1 and 60 months.");
                        else if (months == null) d.set("checkOn", null);
                        else if (d.isNew() || !months.equals(d.before().get("checkMonths"))) d.set("checkOn", companies.getObject().get().today().plusMonths(months));
                        if (d.link("parentId") == null) return;
                        // A page below itself would leave the tree, and nobody would find it again.
                        if (!d.isNew() && db.fetchSingle("""
                                WITH RECURSIVE up AS (SELECT id, parent_id FROM documents.page WHERE id = ?::uuid UNION SELECT p.id, p.parent_id FROM documents.page p JOIN up ON up.parent_id = p.id)
                                SELECT EXISTS (SELECT 1 FROM up WHERE id = ?::uuid)""", d.link("parentId"), d.before().id()).get(0, Boolean.class)) d.problem("parentId", "This page is below the other one already.");
                    })
                    .beforeArchive(r -> { if (db.fetchOne("SELECT 1 FROM documents.page WHERE parent_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("There are pages below this one. Move them first."); })
                    .action(new Action("checked", "It is still right", PAGE + ".edit", false, r -> r.get("checkMonths") != null, r -> {
                        LocalDate next = companies.getObject().get().today().plusMonths((Integer) r.get("checkMonths"));
                        records.getObject().set(PAGE, r.id(), Map.of("checkOn", next), "checked");
                    }));
        }
    }
}
