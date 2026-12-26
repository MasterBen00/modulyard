package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.WITHHOLDING_CERTIFICATE;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.PersonalData;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Proof of tax that was kept back from a payment. Suppliers get one from us, and customers give us theirs, which we need to count that tax as
 * paid. The payments are filled in from the books, and each is on one certificate only.
 */
@Configuration
class WithholdingCertificates {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;

    WithholdingCertificates(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
    }

    @Bean static NumberSeries certificateNumbers() { return new NumberSeries("WHT", "Certificates of withheld tax"); }
    @Bean static PersonalData certificatePersonalData() { return new PersonalData(PersonalData.Place.of("Certificates of withheld tax", "accounting.withholding_certificate")); }

    private static String table(boolean given) { return given ? "accounting.supplier_payment" : "accounting.receipt"; }
    /** Numbers of payments and receipts come from different series, so the side is compared too. */
    private static final String ON_ANOTHER = "EXISTS (SELECT 1 FROM accounting.withholding_certificate_line l JOIN accounting.withholding_certificate c ON c.id = l.parent_id WHERE l.payment = p.number AND c.state = 'ISSUED' AND c.side = ?)";

    private List<Map<String, Object>> payments(boolean given, UUID contact, LocalDate from, LocalDate to) {
        var found = new ArrayList<Map<String, Object>>();
        for (var r : db.fetch("SELECT p.date, p.number, w.name, p.amount + p.withheld, p.withheld, (SELECT percent FROM accounting.withholding_rate x WHERE x.parent_id = w.id AND x.starts_on <= p.date ORDER BY starts_on DESC LIMIT 1) FROM " + table(given)
                + " p LEFT JOIN accounting.withholding w ON w.id = p.withholding_id WHERE p.state = 'POSTED' AND p.withheld > 0 AND p.contact_id = ?::uuid AND p.date BETWEEN ?::date AND ?::date AND NOT " + ON_ANOTHER + " ORDER BY p.date, p.number",
                contact, from, to, given ? "GIVEN" : "RECEIVED")) {
            var line = new HashMap<String, Object>();
            line.put("date", r.get(0, LocalDate.class));
            line.put("payment", r.get(1));
            line.put("kind", r.get(2));
            line.put("whole", r.get(3, BigDecimal.class));
            line.put("withheld", r.get(4, BigDecimal.class));
            line.put("percent", r.get(5, BigDecimal.class));
            found.add(line);
        }
        return found;
    }

    private static BigDecimal total(List<Map<String, Object>> lines, String field) { return lines.stream().map(l -> (BigDecimal) l.get(field)).reduce(BigDecimal.ZERO, BigDecimal::add); }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        d.setIfEmpty("side", "GIVEN");
        LocalDate from = d.date("startsOn"), to = d.date("endsOn");
        if (from == null || to == null || d.get("contactId") == null) return;
        if (to.isBefore(from)) {
            d.problem("endsOn", "This is before the first day.");
            return;
        }
        var lines = payments("GIVEN".equals(d.text("side")), d.link("contactId"), from, to);
        if (lines.isEmpty()) d.problem("contactId", "No tax was withheld on payments in these days that is not on a certificate yet.");
        d.set("lines", lines);
        d.set("whole", total(lines, "whole"));
        d.set("withheld", total(lines, "withheld"));
        if (d.isNew()) d.set("number", numbers.next("WHT", companies.get().today()));
    }

    private void issue(Rec r) {
        boolean given = r.is("side", "GIVEN");
        if (!given && r.text("reference") == null) throw Problem.conflict("Enter the number on the customer's certificate first.");
        db.execute("SELECT 1 FROM accounting.settings FOR UPDATE");
        var now = payments(given, r.link("contactId"), r.date("startsOn"), r.date("endsOn"));
        if (now.isEmpty() || now.size() != r.lines("lines").size() || total(now, "withheld").compareTo(r.number("withheld")) != 0) throw Problem.conflict("The payments changed. Save this again and look at them first.");
        records.getObject().set(WITHHOLDING_CERTIFICATE, r.id(), Map.of("state", "ISSUED", "issuedOn", companies.get().today()), given ? "issued" : "received");
    }

    private void back(Rec r) {
        var values = new HashMap<String, Object>(Map.of("state", "DRAFT"));
        values.put("issuedOn", null);
        records.getObject().set(WITHHOLDING_CERTIFICATE, r.id(), values, "taken back");
    }

    @Bean
    RecordType withholdingCertificate() {
        var post = WITHHOLDING_CERTIFICATE + ".post";
        return new RecordType(WITHHOLDING_CERTIFICATE, "Certificate of withheld tax", "Certificates of withheld tax", "accounting.withholding_certificate", "number", Field.text("number", "Number").asReadOnly().searchable(),
                Field.choice("side", "Who withheld", "GIVEN", "We did, from a supplier", "RECEIVED", "A customer did, from us").asRequired().startingWith("GIVEN"), Field.link("contactId", "Supplier or customer", Contacts.CONTACT).asRequired(),
                Field.of("startsOn", "Payments from", Kind.DATE).asRequired(), Field.of("endsOn", "Until", Kind.DATE).asRequired(), Field.choice("state", "State", "DRAFT", "Draft", "ISSUED", "Done").asReadOnly(), Field.of("issuedOn", "Date", Kind.DATE).asReadOnly().hiddenInList(),
                Field.of("whole", "Paid, with the tax", Kind.MONEY).asReadOnly(), Field.of("withheld", "Tax withheld", Kind.MONEY).asReadOnly(),
                Field.of("paidOn", "Paid to the tax office on", Kind.DATE).hiddenInList(), Field.text("paidWith", "Number of that payment").searchable().hiddenInList(), Field.text("reference", "Number on the customer's certificate").searchable().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "Payments, filled in when you save", "accounting.withholding_certificate_line", Field.of("date", "Date", Kind.DATE), Field.text("payment", "Payment"), Field.text("kind", "Kind"), Field.of("whole", "Paid, with the tax", Kind.MONEY), Field.of("percent", "Rate %", Kind.DECIMAL), Field.of("withheld", "Tax withheld", Kind.MONEY)).asReadOnly())
                .sortedBy("-endsOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "ISSUED") ? Optional.of("This is done. Take it back to change it.") : Optional.empty())
                .printed(r -> "Certificate of withheld tax", r -> r.is("side", "GIVEN") ? "We certify that we withheld this tax from the payments below." : null, "side", "state", "note", "reference")
                .action(new Action("issue", "Issue", post, true, r -> r.is("state", "DRAFT") && r.is("side", "GIVEN"), this::issue))
                .action(new Action("received", "We have it", post, true, r -> r.is("state", "DRAFT") && r.is("side", "RECEIVED"), this::issue))
                .action(new Action("back", "Take back", post, true, r -> r.is("state", "ISSUED"), this::back));
    }

    @Bean
    Report withheldWithoutCertificate() {
        var side = Field.choice("side", "Who", "CUSTOMER", "Customers", "SUPPLIER", "Suppliers");
        return new Report("accounting.withheld_without_certificate", "Withheld tax without a certificate", "Certificates to ask customers for, or to give to suppliers.", AccountingTypes.REPORTS,
                List.of(side, Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            boolean given = "SUPPLIER".equals(a.text("side"));
            var sheet = sheet(text(given ? "Supplier" : "Customer"), number("Payments"), money("Tax withheld"));
            var total = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT c.id, c.name, count(*), sum(p.withheld) FROM " + table(given) + " p JOIN contacts.contact c ON c.id = p.contact_id WHERE p.state = 'POSTED' AND p.withheld > 0 AND p.date BETWEEN ?::date AND ?::date AND NOT " + ON_ANOTHER
                    + " GROUP BY c.id ORDER BY c.name", a.date("from"), a.date("to"), given ? "GIVEN" : "RECEIVED")) {
                total = total.add(r.get(3, BigDecimal.class));
                sheet.row(0, "/r/" + Contacts.CONTACT + "/" + r.get(0), r.get(1, String.class), new BigDecimal(r.get(2, Long.class)), r.get(3, BigDecimal.class));
            }
            return sheet.total("Total", null, total).done();
        });
    }
}
