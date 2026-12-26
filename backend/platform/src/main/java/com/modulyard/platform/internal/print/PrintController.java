package com.modulyard.platform.internal.print;

import static org.springframework.web.util.HtmlUtils.htmlEscape;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.internal.files.FileStore;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.internal.records.Shown;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Prints any record with the company's logo, colour and layout. All text from people is escaped. */
@RestController
public class PrintController {

    private final com.modulyard.platform.records.Records records;
    private final RecordFields fields;
    private final Company.Current company;
    private final Letterhead letterhead;
    private final TransactionTemplate transaction;
    private final PdfMaker pdf;
    private final DSLContext db;
    private final FileStore files;

    PrintController(com.modulyard.platform.records.Records records, RecordFields fields, Company.Current company, Letterhead letterhead, TransactionTemplate transaction, PdfMaker pdf, DSLContext db, FileStore files) {
        this.records = records;
        this.fields = fields;
        this.company = company;
        this.letterhead = letterhead;
        this.transaction = transaction;
        this.pdf = pdf;
        this.db = db;
        this.files = files;
    }

    public record Page(String name, String html) {}

    @GetMapping("/api/records/{type}/{id}/print")
    ResponseEntity<byte[]> print(@PathVariable String type, @PathVariable UUID id) {
        return file(transaction.execute(s -> page(type, id)));
    }

    /** Needs a transaction. */
    public Page page(String type, UUID id) {
        var record = records.get(type, id);
        var found = fields.type(type);
        var name = Shown.text(company.get(), found.field(found.nameField()), record.get(found.nameField()), record.labels().get(found.nameField()));
        return new Page(name, html(company.get(), found, name, fields.visible(type), record));
    }

    public ResponseEntity<byte[]> file(Page page) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(page.name() + ".pdf", StandardCharsets.UTF_8).build().toString())
                .body(pdf.make(page.html()));
    }

    private String html(Company c, com.modulyard.platform.records.RecordType type, String name, List<Field> all, Rec record) {
        var out = new StringBuilder(letterhead.top(c, type.printTitle(record), name)).append("<dl>");
        for (var f : all) {
            if (f.kind() == Kind.LINES || f.kind() == Kind.MOMENT || f.name().equals("ownerId") || !type.printed(record, f.name()) || f.name().equals(type.nameField())) continue;
            var value = Shown.text(c, f, record.get(f.name()), record.labels().get(f.name()), record);
            if (!value.isEmpty()) out.append("<div><dt>").append(htmlEscape(Shown.title(f, record))).append("</dt><dd class=\"plain\">").append(htmlEscape(value)).append("</dd></div>");
        }
        out.append("</dl>");
        for (var f : all) if (f.kind() == Kind.LINES && type.printed(record, f.name()) && !record.lines(f.name()).isEmpty()) {
            // A column nobody filled in only takes up space.
            var columns = f.lines().stream().filter(x -> !x.name().equals("section") && type.printed(record, f.name() + "." + x.name()) && record.lines(f.name()).stream().anyMatch(l -> l.get(x.name()) != null)).toList();
            out.append("<table><thead><tr>");
            for (var column : columns) out.append("<th").append(right(column)).append(">").append(htmlEscape(Shown.title(column, record))).append("</th>");
            out.append("</tr></thead><tbody>");
            Object section = null;
            for (var line : record.lines(f.name())) {
                // Lines may be grouped under headings by a field called "section".
                if (line.get("section") != null && !line.get("section").equals(section)) out.append("<tr class=\"head\"><td colspan=\"").append(columns.size()).append("\">").append(htmlEscape(line.get("section").toString())).append("</td></tr>");
                section = line.get("section");
                out.append("<tr>");
                for (var column : columns) out.append("<td").append(right(column)).append(">").append(htmlEscape(Shown.text(c, column, line.get(column.name()), (String) line.get(column.name() + "Label"), record))).append("</td>");
                out.append("</tr>");
            }
            out.append("</tbody></table>");
        }
        if (type.printNote(record) != null) out.append("<p class=\"plain\">").append(htmlEscape(type.printNote(record))).append("</p>");
        if (type.printsPictures(record)) pictures(out, type.key(), record.id());
        return out.append(letterhead.bottom(c)).toString();
    }

    private void pictures(StringBuilder out, String type, UUID id) {
        var found = db.fetch("SELECT id, name, content_type FROM platform.stored_file WHERE record_type = ? AND record_id = ?::uuid AND content_type LIKE 'image/%' AND size <= 3000000 ORDER BY id LIMIT 8", type, id);
        if (found.isEmpty()) return;
        out.append("<div class=\"pictures\">");
        for (var file : found) {
            try (var content = files.open(Actor.current().companyId(), file.get(0, UUID.class))) {
                out.append("<img alt=\"").append(htmlEscape(file.get(1, String.class))).append("\" src=\"data:").append(file.get(2, String.class)).append(";base64,").append(Base64.getEncoder().encodeToString(content.readAllBytes())).append("\">");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        out.append("</div>");
    }

    private static String right(Field f) {
        return f.kind() == Kind.MONEY || f.kind() == Kind.DECIMAL || f.kind() == Kind.WHOLE_NUMBER ? " class=\"right\"" : "";
    }
}
