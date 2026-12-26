package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.ACCOUNT;
import static com.modulyard.accounting.Accounting.CHEQUE_OUT;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/** Prints on the cheque leaves of a bank. The company measures one leaf once and tries it on plain paper. */
@Configuration
class ChequePaper {

    static final String PAPER = "accounting.cheque_paper";
    /** Only a first guess to move things from; every bank prints its own leaves. */
    private static final List<String[]> PLACES = List.of(new String[] {"width", "Width of the cheque", "190"}, new String[] {"height", "Height of the cheque", "89"},
            new String[] {"dateX", "Date: from the left", "145"}, new String[] {"dateY", "Date: from the top", "12"}, new String[] {"dateStep", "Date: from box to box. 0 when there are no boxes", "5"},
            new String[] {"payeeX", "Name: from the left", "20"}, new String[] {"payeeY", "Name: from the top", "28"}, new String[] {"wordsX", "Amount in words: from the left", "30"}, new String[] {"wordsY", "Amount in words: from the top", "38"},
            new String[] {"wordsWidth", "Amount in words: width", "100"}, new String[] {"wordsStep", "Amount in words: from line to line", "8"}, new String[] {"amountX", "Amount: from the left", "145"}, new String[] {"amountY", "Amount: from the top", "42"}, new String[] {"size", "Letter size in points", "11"});

    private final DSLContext db;

    ChequePaper(DSLContext db) { this.db = db; }

    @Bean
    RecordType chequePaperType() {
        var fields = new java.util.ArrayList<Field>(List.of(Field.text("name", "Name").asRequired().searchable(), Field.link("bankId", "Bank account", ACCOUNT).choosingFrom("kind=BANK").asRequired()));
        for (var p : PLACES) {
            var field = Field.of(p[0], p[1], Kind.DECIMAL).startingWith(p[2]);
            fields.add(p[0].equals("width") || p[0].equals("height") ? field : field.hiddenInList());
        }
        fields.add(Field.of("crossed", "Print two lines and \"A/C payee only\" in the corner", Kind.YES_NO).startingWith("true").hiddenInList());
        return RecordType.forSetUp(PAPER, "Cheque paper", "Cheque papers", PAPER, "name", fields.toArray(Field[]::new)).beforeSave(this::check);
    }

    private void check(Draft d) {
        for (var p : PLACES) d.setIfEmpty(p[0], new BigDecimal(p[2]));
        if (d.get("bankId") != null && db.fetchOne("SELECT 1 FROM accounting.cheque_paper WHERE bank_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("bankId"), d.isNew() ? null : d.before().id()) != null)
            d.problem("bankId", "This bank account has its cheque paper already.");
        limit(d, "width", 100, 300);
        limit(d, "height", 50, 300);
        limit(d, "dateStep", 0, 20);
        limit(d, "wordsWidth", 20, 300);
        limit(d, "wordsStep", 3, 20);
        limit(d, "size", 6, 20);
        for (var x : List.of("dateX", "payeeX", "wordsX", "amountX")) limit(d, x, 0, d.number("width").intValue());
        for (var y : List.of("dateY", "payeeY", "wordsY", "amountY")) limit(d, y, 0, d.number("height").intValue());
    }

    private static void limit(Draft d, String field, int least, int most) {
        var n = d.number(field);
        if (n.compareTo(BigDecimal.valueOf(least)) < 0 || n.compareTo(BigDecimal.valueOf(most)) > 0) d.problem(field, "Enter a number from " + least + " to " + most + ".");
    }

    @RestController
    static class Web {

        private final DSLContext db;
        private final Records records;
        private final Company.Current companies;
        private final Paper paper;
        private final History history;
        private final TransactionTemplate transaction;

        Web(DSLContext db, Records records, Company.Current companies, Paper paper, History history, TransactionTemplate transaction) {
            this.db = db;
            this.records = records;
            this.companies = companies;
            this.paper = paper;
            this.history = history;
            this.transaction = transaction;
        }

        /** @param paperId null when the bank account has no cheque paper yet */
        record Ready(UUID paperId, String payee, String words) {}

        private UUID paperOf(Rec cheque) {
            var row = db.fetchOne("SELECT id FROM accounting.cheque_paper WHERE bank_id = ?::uuid AND archived_at IS NULL", cheque.link("bankId"));
            return row == null ? null : row.get(0, UUID.class);
        }

        private String payee(Rec cheque) {
            return cheque.text("bankName") != null ? cheque.text("bankName") : Actor.withModuleRights(() -> records.get(Contacts.CONTACT, cheque.link("contactId")).text("name"));
        }

        private String words(BigDecimal amount) {
            var company = companies.get();
            return Words.amount(amount, company.currencyCode(), company.numberFormat().equals("south_asian"));
        }

        @GetMapping("/api/accounting/cheques/{id}/paper")
        Ready ready(@PathVariable UUID id) {
            return transaction.execute(s -> {
                var cheque = records.get(CHEQUE_OUT, id);
                return new Ready(paperOf(cheque), payee(cheque), words(cheque.number("amount")));
            });
        }

        @GetMapping("/api/accounting/cheques/{id}/print")
        ResponseEntity<byte[]> print(@PathVariable UUID id) {
            Actor.current().require(CHEQUE_OUT + ".post");
            var made = pdf(transaction.execute(s -> {
                var cheque = records.get(CHEQUE_OUT, id);
                if (!cheque.is("state", "DRAFT") && !cheque.is("state", "WAITING")) throw Problem.conflict("Only a cheque that is not paid, bounced or cancelled can be printed.");
                var paperId = paperOf(cheque);
                if (paperId == null) throw Problem.conflict("Set up the cheque paper of this bank account first.");
                var date = cheque.date("chequeDate") != null ? cheque.date("chequeDate") : cheque.date("date");
                return page(Actor.withModuleRights(() -> records.get(PAPER, paperId)), date, payee(cheque), cheque.number("amount"), false);
            }));
            transaction.executeWithoutResult(s -> history.add(CHEQUE_OUT, id, "printed on cheque paper"));
            return made;
        }

        /** To hold against a real leaf: made-up values, with the edge of the cheque drawn. */
        @GetMapping("/api/accounting/cheque-papers/{id}/try")
        ResponseEntity<byte[]> tryOut(@PathVariable UUID id) {
            return pdf(transaction.execute(s -> page(records.get(PAPER, id), companies.get().today(), "Name of the supplier", new BigDecimal("123456.78"), true)));
        }

        private ResponseEntity<byte[]> pdf(String page) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore()).header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"cheque.pdf\"").body(paper.pdf(page));
        }

        private static String at(Rec p, String x, String y, String more, String html) {
            return "<div style=\"left:" + p.number(x).toPlainString() + "mm;top:" + p.number(y).toPlainString() + "mm;" + more + "\">" + html + "</div>";
        }

        private String page(Rec p, LocalDate date, String payee, BigDecimal amount, boolean edge) {
            var step = p.number("dateStep");
            var html = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Cheque</title><style>@page{size:" + p.number("width").toPlainString() + "mm " + p.number("height").toPlainString() + "mm;margin:0}"
                    + "*{margin:0;box-sizing:border-box}body{position:relative;width:" + p.number("width").toPlainString() + "mm;height:" + p.number("height").subtract(new BigDecimal("0.5")).toPlainString() + "mm;overflow:hidden;font:" + p.number("size").toPlainString() + "pt Arial,Helvetica,sans-serif;color:#000"
                    + (edge ? ";border:0.2mm dashed #777" : "") + "}div{position:absolute;white-space:nowrap;line-height:1}</style></head><body>");
            if (step.signum() == 0) html.append(at(p, "dateX", "dateY", "", date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))));
            else {
                var boxes = new StringBuilder();
                for (char c : date.format(DateTimeFormatter.ofPattern("ddMMyyyy")).toCharArray()) boxes.append("<span style=\"display:inline-block;text-align:center;width:").append(step.toPlainString()).append("mm\">").append(c).append("</span>");
                html.append(at(p, "dateX", "dateY", "", boxes.toString()));
            }
            // Stars in front and behind leave no room to add a figure.
            html.append(at(p, "payeeX", "payeeY", "", HtmlUtils.htmlEscape(payee))).append(at(p, "amountX", "amountY", "", "**" + companies.get().money(amount) + "**"))
                    .append(at(p, "wordsX", "wordsY", "white-space:normal;width:" + p.number("wordsWidth").toPlainString() + "mm;line-height:" + p.number("wordsStep").toPlainString() + "mm", HtmlUtils.htmlEscape(words(amount))));
            if (p.yes("crossed")) html.append("<div style=\"left:-8mm;top:9mm;width:42mm;padding:1mm 0;border:solid #000;border-width:0.3mm 0;text-align:center;transform:rotate(-35deg);font-size:8pt\">A/C payee only</div>");
            return html.append("</body></html>").toString();
        }
    }
}
