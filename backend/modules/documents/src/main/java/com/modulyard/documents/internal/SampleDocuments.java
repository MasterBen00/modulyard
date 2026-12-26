package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Invented papers in a few folders, with one that expires soon. */
@Component
class SampleDocuments implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Contents contents;
    private final Access access;
    private final RecordLinks links;

    SampleDocuments(Records records, DSLContext db, Company.Current companies, Contents contents, Access access, RecordLinks links) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.contents = contents;
        this.access = access;
        this.links = links;
    }

    @Override public int order() { return 90; }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM documents.folder LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var today = companies.get().today();
        var contract = type("Contract", 60);
        var licence = type("Licence", 45);
        var policy = type("Policy", 30);
        var letter = type("Letter", 0);

        var shared = folder("Company papers", null, new Access.Rule(null, null, true, Access.OPEN));
        var policies = folder("Policies", shared);
        var licences = folder("Licences", shared);
        var agreements = folder("Agreements", null);
        var letters = folder("Letters", null, new Access.Rule(null, null, true, Access.CHANGE));

        var leave = add(policies, "Leave policy.txt", """
                Leave policy

                Everybody has 20 days of paid leave a year.
                Ask at least two weeks before a longer leave.
                Sick leave needs a note after three days.
                """.getBytes(StandardCharsets.UTF_8), policy, List.of("staff", "leave"), "First version");
        contents.newVersion(leave, file("Leave policy.txt", """
                Leave policy

                Everybody has 22 days of paid leave a year.
                Ask at least two weeks before a longer leave.
                Up to five days can be moved to the next year.
                Sick leave needs a note after three days.
                """.getBytes(StandardCharsets.UTF_8)), "Two more days, and days can be moved");
        add(policies, "Data handling.md", """
                # Data handling

                - Keep customer papers in this app, not on your own computer.
                - Share a file with people outside by a link that expires.
                """.getBytes(StandardCharsets.UTF_8), policy, List.of("staff", "privacy"), null);
        set(add(licences, "Trade licence.pdf", pdf("Trade licence", "This is an invented licence for " + company + ".", "Renew it before the end date."), licence, List.of("licence"), null), today.plusDays(30));
        set(add(licences, "Fire safety certificate.pdf", pdf("Fire safety certificate", "Checked: extinguishers, exits and alarms.", "Invented for " + company + "."), licence, List.of("licence", "safety"), null), today.plusMonths(8));
        var lease = add(agreements, "Office lease.docx", docx("Office lease", "The rent is due on the first day of each month.", "Either side can end this agreement with three months of notice."), contract, List.of("office", "rent"), null);
        set(lease, today.plusMonths(10));
        add(agreements, wholesale ? "Shipping rates.csv" : "Print prices.csv", (wholesale ? "Route,Days,Price\nHarbour to city,1,1200\nHarbour to north,3,3400\n" : "Paper,Size,Price\nMatt,A4,3\nGloss,A3,7\n").getBytes(StandardCharsets.UTF_8), null, List.of("prices"), null);

        records.create(TEMPLATE, Map.of("name", "Welcome letter", "about", "For a new customer or supplier. Choose a contact.", "title", "Welcome, {{record.name}}", "typeId", letter, "text", """
                {{today}}

                Dear {{record.name}},

                Thank you for working with **{{company.name}}**. These are the details we have for you:

                - Email: {{record.email}}
                - Phone: {{record.phone}}

                Please tell us if something is not right.

                Kind regards,
                {{me.name}}
                """));
        records.create(TEMPLATE, Map.of("name", "Letter without a record", "about", "An empty letter on our paper.", "title", "Letter", "typeId", letter, "text", "{{today}}\n\nTo whom it may concern,\n\n\n\nKind regards,\n{{me.name}}\n{{company.name}}\n"));

        // Any record of any module can have documents. The contacts module may not be there.
        if (links.types().containsKey("contacts.contact")) {
            var contacts = records.find("contacts.contact", Records.Query.all()).rows();
            if (!contacts.isEmpty()) {
                links.add(lease, new RecordLinks.Target("contacts.contact", contacts.getFirst().id()));
                links.add(add(letters, "Meeting notes.txt", "We agreed to meet again next month and to send the new prices before that.\n".getBytes(StandardCharsets.UTF_8), null, List.of("meeting"), null), new RecordLinks.Target("contacts.contact", contacts.getFirst().id()));
            }
        }
    }

    private UUID type(String name, int days) {
        return records.create(TYPE, Map.of("name", name, "remindDays", days));
    }

    private UUID folder(String name, UUID parent, Access.Rule... rules) {
        var values = new HashMap<String, Object>(Map.of("name", name));
        values.put("parentId", parent);
        var id = records.create(FOLDER, values);
        if (rules.length > 0) access.change(FOLDER, id, new Access.Change(false, List.of(rules)));
        return id;
    }

    private static Kinds.Checked file(String name, byte[] content) {
        return Kinds.check(name, content);
    }

    private UUID add(UUID folder, String name, byte[] content, UUID type, List<String> tags, String note) {
        return contents.add(file(name, content), new Contents.New(folder, null, type, tags, note, false, null)).id();
    }

    private void set(UUID document, LocalDate expires) {
        records.change(DOCUMENT, document, records.get(DOCUMENT, document).version(), Map.of("expiresOn", expires));
    }

    private static byte[] pdf(String title, String... lines) {
        try (var file = new PDDocument(); var out = new ByteArrayOutputStream()) {
            var page = new PDPage(PDRectangle.A4);
            file.addPage(page);
            try (var text = new PDPageContentStream(file, page)) {
                text.beginText();
                text.setLeading(22);
                text.newLineAtOffset(70, 750);
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 20);
                text.showText(title);
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                for (var line : lines) { text.newLine(); text.showText(line); }
                text.endText();
            }
            file.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The smallest file Word opens. */
    private static byte[] docx(String... lines) {
        var body = new StringBuilder();
        for (var line : lines) body.append("<w:p><w:r><w:t>").append(line).append("</w:t></w:r></w:p>");
        var parts = Map.of("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
                "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
                "word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + body + "</w:body></w:document>");
        try (var out = new ByteArrayOutputStream(); var zip = new ZipOutputStream(out)) {
            for (var name : List.of("[Content_Types].xml", "_rels/.rels", "word/document.xml")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" + parts.get(name)).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
