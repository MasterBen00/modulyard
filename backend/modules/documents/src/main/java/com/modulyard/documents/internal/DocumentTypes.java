package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Approvable;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DocumentTypes {

    static final String SHARE = "documents.links.manage";
    static final String APPROVE = "documents.reviews.decide";

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();

    @Bean
    static ModuleTables documentsTables() {
        return new ModuleTables("documents", List.of());
    }

    @Bean
    RecordType documentsFolder(Access access) {
        return new RecordType(FOLDER, "Folder", "Folders", "documents.folder", "name", NAME, Field.link("parentId", "Inside folder", FOLDER), Field.of("ownRulesOnly", "Only its own access rules", Kind.YES_NO).asReadOnly().hiddenInList(), NOTE)
                .beforeSave(access::checkFolder).beforeArchive(access::archiveFolder).lockedWhen(r -> access.locked(FOLDER, r));
    }

    /** Made only together with a file. */
    @Bean
    RecordType documentsDocument(Access access, Reviews reviews, Keeping keeping) {
        return new RecordType(DOCUMENT, "Document", "Documents", "documents.document", "name", NAME, Field.link("folderId", "Folder", FOLDER).asRequired(), Field.link("typeId", "Type", TYPE), Field.of("tags", "Tags", Kind.TAGS),
                Field.choice("state", "State", "DRAFT", "Draft", "REVIEW", "In review", "APPROVED", "Approved", "CHANGES", "Changes asked for").startingWith("DRAFT").asReadOnly(),
                Field.of("expiresOn", "Expires on", Kind.DATE), Field.of("remindDays", "Days to remind before it expires", Kind.WHOLE_NUMBER).hiddenInList(), NOTE,
                Field.text("fileName", "File name").asReadOnly().searchable().hiddenInList(), Field.text("kind", "Kind of file").asReadOnly(), Field.of("versionNumber", "Version", Kind.WHOLE_NUMBER).asReadOnly())
                .createdBySystem().beforeSave(DocumentTypes::checkDays).beforeSave(access::checkPlace).beforeArchive(r -> keeping.mayBin(r.id())).lockedWhen(reviews::locked)
                .action(new Action("review", "Send for review", DOCUMENT + ".edit", true, reviews::maySend, reviews::send))
                .action(new Action("takeBack", "Take back from review", DOCUMENT + ".edit", true, reviews::mayTakeBack, reviews::takeBack));
    }

    @Bean
    RecordType documentsType() {
        return RecordType.forSetUp(TYPE, "Document type", "Document types", "documents.type", "name", NAME, Field.of("remindDays", "Days to remind before a document expires", Kind.WHOLE_NUMBER).startingWith("30"),
                Field.of("keepMonths", "Months to keep documents, empty for no limit", Kind.WHOLE_NUMBER), Field.choice("afterKeeping", "After that time", "STAY", "They stay", "ASK", "Ask the owner", "BIN", "Move them to the recycle bin").startingWith("STAY").hiddenInList(), NOTE)
                .beforeSave(draft -> { draft.setIfEmpty("remindDays", 30); checkDays(draft); draft.setIfEmpty("afterKeeping", "STAY");
                    if (draft.get("keepMonths") instanceof Integer n && (n < 1 || n > 1200)) draft.problem("keepMonths", "Enter 1 to 1,200 months."); });
    }

    @Bean
    RecordType documentsTemplate(Templates templates) {
        return RecordType.forSetUp(TEMPLATE, "Template", "Document templates", "documents.template", "name", NAME, Field.text("about", "What it is for"), Field.text("title", "Title on the paper").asRequired().hiddenInList(),
                Field.of("text", "Text", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.link("typeId", "Type of the new document", TYPE)).beforeSave(templates::check);
    }

    @Bean
    RecordType documentsClause(Templates templates) {
        return RecordType.forSetUp(CLAUSE, "Clause", "Clauses", "documents.clause", "name", NAME, Field.text("key", "Short name, for {{clause.short_name}}").asRequired().searchable(), Field.of("text", "Text", Kind.LONG_TEXT).asRequired().searchable().hiddenInList(),
                Field.text("about", "When to use it")).beforeSave(templates::checkClause).beforeArchive(templates::notUsed);
    }

    private static void checkDays(Draft draft) {
        if (draft.get("remindDays") instanceof Number n && (new BigDecimal(n.toString()).signum() < 0 || n.longValue() > 365)) draft.problem("remindDays", "Enter 0 to 365 days.");
    }

    @Bean
    Approvable documentsApprovable() {
        return new Approvable(DOCUMENT, "Documents");
    }

    @Bean
    ModuleManifest documentsManifest(RecordType documentsFolder, RecordType documentsDocument, RecordType documentsType, RecordType documentsTemplate, RecordType documentsClause, RecordType documentsContract, RecordType documentsPolicy, RecordType documentsPage, RecordType documentsSigning) {
        var all = new ArrayList<Permission>(List.of(new Permission(SHARE, "Share documents by link with people outside", false, com.modulyard.platform.ModuleManifest.Staff.NOTHING), new Permission(APPROVE, "Approve documents in review", false, com.modulyard.platform.ModuleManifest.Staff.NOTHING), new Permission(Keeping.HOLD, "Put documents on hold, so nobody can delete them", false, com.modulyard.platform.ModuleManifest.Staff.NOTHING)));
        for (var type : List.of(documentsFolder, documentsDocument, documentsPage, documentsType, documentsTemplate, documentsClause)) all.addAll(type.permissions());
        // Contracts say what the company pays and owes. Policies are read by everybody on their own page.
        for (var type : List.of(documentsContract, documentsPolicy, documentsSigning)) type.permissions().forEach(p -> all.add(p.forStaff(com.modulyard.platform.ModuleManifest.Staff.NOTHING)));
        return new ModuleManifest("documents", "Documents", List.of(), all);
    }
}
