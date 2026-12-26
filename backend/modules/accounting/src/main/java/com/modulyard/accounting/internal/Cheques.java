package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.ACCOUNT;
import static com.modulyard.accounting.Accounting.CHEQUE_IN;
import static com.modulyard.accounting.Accounting.CHEQUE_OUT;
import static com.modulyard.accounting.Accounting.ENTRY;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.CashAhead.Expected;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Cheques, also for a later day. The debt is settled when the cheque changes hands; the bank account moves only when the bank pays. */
@Component
class Cheques {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Company.Current companies;
    private final Numbers numbers;

    Cheques(DSLContext db, ObjectProvider<Records> records, Ledger ledger, ObjectProvider<Settlements> settlements, Company.Current companies, Numbers numbers) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.companies = companies;
        this.numbers = numbers;
    }

    private static String type(boolean in) { return in ? CHEQUE_IN : CHEQUE_OUT; }

    void check(Draft d, boolean in) {
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("number", "Draft");
        d.setIfEmpty("date", companies.get().today());
        d.setIfEmpty("chequeDate", d.date("date"));
        if (d.get("bankId") != null && !db.fetchSingle("SELECT kind FROM accounting.account WHERE id = ?::uuid", d.get("bankId")).get(0, String.class).equals("BANK")) d.problem("bankId", "Choose a bank account.");
        if (!d.isNew() && d.before().is("state", "WAITING")) {
            // It is in the books. Only what the bank does with it is still open.
            for (var name : List.of("contactId", "chequeNo", "bankName", "date", "chequeDate", "amount")) if (!same(d.get(name), d.before().get(name))) d.problem(name, "This is in the books. Cancel the cheque and enter it again.");
            if (!in && !same(d.get("bankId"), d.before().get("bankId"))) d.problem("bankId", "This is in the books. Cancel the cheque and enter it again.");
            if (!lines(d.lines("lines")).equals(lines(d.before().lines("lines")))) d.problem("lines", "This is in the books. Cancel the cheque and enter it again.");
            if (d.date("clearedOn") != null) clearDay(d.date("clearedOn"), d.date("date"), d.date("chequeDate")).ifPresent(p -> d.problem("clearedOn", p));
            return;
        }
        if (d.date("clearedOn") != null && "DRAFT".equals(d.text("state"))) d.problem("clearedOn", "Post the cheque first.");
        if (d.date("chequeDate").isAfter(d.date("date").plusYears(5))) d.problem("chequeDate", "This is too far away.");
        var settled = BigDecimal.ZERO;
        var seen = new HashSet<Object>();
        var lines = d.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var doc = records.getObject().get(Documents.type(in), (UUID) line.get("documentId"));
            if (!seen.add(doc.id())) d.problem("lines." + i + ".documentId", "This is listed twice.");
            if (!doc.get("contactId").equals(d.get("contactId"))) d.problem("lines." + i + ".documentId", "This belongs to another contact.");
            else if (!"OPEN".equals(doc.text("state")) || "CREDIT".equals(doc.text("kind"))) d.problem("lines." + i + ".documentId", "Nothing is left to pay on this.");
            else if (doc.get("currency") != null) d.problem("lines." + i + ".documentId", "This is in " + doc.text("currency") + ", and a cheque is in your own currency.");
            if (line.get("amount") == null) line.put("amount", doc.number("balance"));
            var amount = (BigDecimal) line.get("amount");
            if (amount.signum() <= 0) d.problem("lines." + i + ".amount", "Enter an amount above zero.");
            else if (amount.compareTo(doc.number("balance")) > 0) d.problem("lines." + i + ".amount", "Only " + companies.get().money(doc.number("balance")) + " is left to pay.");
            settled = settled.add(amount);
        }
        d.set("lines", lines);
        if (d.get("amount") == null && settled.signum() > 0) d.set("amount", settled);
        if (d.get("amount") == null || d.number("amount").signum() <= 0) d.problem("amount", "Enter an amount above zero.");
        else if (settled.compareTo(d.number("amount")) > 0) d.problem("lines", "These add up to more than the cheque.");
        if (d.get("chequeNo") == null || (!in && d.get("bankId") == null)) return;
        var self = d.isNew() ? null : d.before().id();
        if (db.fetchOne(in ? "SELECT 1 FROM accounting.cheque_in WHERE archived_at IS NULL AND state IN ('DRAFT', 'WAITING', 'CLEARED') AND contact_id = ?::uuid AND cheque_no = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1"
                : "SELECT 1 FROM accounting.cheque_out WHERE archived_at IS NULL AND bank_id = ?::uuid AND cheque_no = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.get(in ? "contactId" : "bankId"), d.text("chequeNo"), self) != null)
            d.problem("chequeNo", in ? "This customer's cheque is already here." : "A cheque with this number was already given from this account.");
    }

    private static boolean same(Object a, Object b) { return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b); }
    private static List<String> lines(List<Map<String, Object>> lines) { return lines.stream().map(l -> l.get("documentId") + " " + ((BigDecimal) l.get("amount")).stripTrailingZeros().toPlainString()).toList(); }

    private Optional<String> clearDay(LocalDate day, LocalDate got, LocalDate written) {
        if (day.isAfter(companies.get().today())) return Optional.of("This day is still to come.");
        if (day.isBefore(got)) return Optional.of("This is before the cheque changed hands.");
        return day.isBefore(written) ? Optional.of("The bank pays from " + companies.get().date(written) + ", the date on the cheque.") : Optional.empty();
    }

    private UUID waiting(boolean in) {
        return in ? ledger.accountOrAdd("CHEQUES_IN", "1045", "Cheques waiting for the bank", "CURRENT_ASSET") : ledger.accountOrAdd("CHEQUES_OUT", "2045", "Cheques given, not paid yet", "CURRENT_LIABILITY");
    }

    void post(Rec c, boolean in) {
        var number = numbers.next(in ? "CHI" : "CHO", c.date("date"));
        var amount = in ? c.number("amount") : c.number("amount").negate();
        var entry = ledger.post(new Ledger.Posting(c.date("date"), "GENERAL", "Cheque " + c.text("chequeNo") + (in ? " from " : " to ") + c.labels().get("contactId"), new Ledger.Source(type(in), c.id(), number),
                List.of(Ledger.Line.of(waiting(in), amount), Ledger.Line.of(ledger.account(in ? "RECEIVABLE" : "PAYABLE"), amount.negate()).contact(c.link("contactId"), c.date("date"))), List.of()));
        records.getObject().set(type(in), c.id(), Map.of("number", number, "state", "WAITING", "entryId", entry), "posted");
        var settle = settlements.getObject();
        var own = settle.of(c.id());
        for (var line : c.lines("lines")) settle.settle(settle.of((UUID) line.get("documentId")).id(), own.id(), (BigDecimal) line.get("amount"), c.date("date"), true);
    }

    void clear(Rec c, boolean in) {
        if (c.get("bankId") == null) throw Problem.conflict("Choose the bank account it was paid into first.");
        var day = c.date("clearedOn") == null ? companies.get().today() : c.date("clearedOn");
        clearDay(day, c.date("date"), c.date("chequeDate")).ifPresent(p -> { throw Problem.conflict(p); });
        var amount = in ? c.number("amount") : c.number("amount").negate();
        var entry = ledger.post(new Ledger.Posting(day, "CASH", "Cheque " + c.text("chequeNo") + (in ? " from " : " to ") + c.labels().get("contactId") + " paid by the bank", new Ledger.Source(type(in), c.id(), c.text("number")),
                List.of(Ledger.Line.of(c.link("bankId"), amount), Ledger.Line.of(waiting(in), amount.negate())), List.of()));
        records.getObject().set(type(in), c.id(), Map.of("state", "CLEARED", "clearedOn", day, "clearEntryId", entry), "paid by the bank");
    }

    /** The debt is open again, as if the cheque had never come. The first entries stay. */
    void undo(Rec c, boolean in, boolean bounced) {
        var today = companies.get().today();
        var settle = settlements.getObject();
        if (c.is("state", "CLEARED")) ledger.reverse(c.link("clearEntryId"), today, settle);
        var own = db.fetchSingle("SELECT id FROM accounting.open_item WHERE entry_id = ?::uuid", c.get("entryId")).get(0, UUID.class);
        settle.undoAll(own);
        ledger.reverse(c.link("entryId"), today, settle);
        records.getObject().set(type(in), c.id(), Map.of("state", bounced ? "BOUNCED" : "CANCELLED"), bounced ? "bounced" : "cancelled");
    }

    /** For the cash forecast: the debts behind these cheques count as paid already. */
    List<Expected> ahead(LocalDate today, LocalDate last) {
        return db.fetch("""
                SELECT greatest(cheque_date, ?::date), amount FROM accounting.cheque_in WHERE state = 'WAITING' AND cheque_date <= ?::date
                UNION ALL SELECT greatest(cheque_date, ?::date), -amount FROM accounting.cheque_out WHERE state = 'WAITING' AND cheque_date <= ?::date""", today, last, today, last).map(r -> new Expected(r.get(0, LocalDate.class), r.get(1, BigDecimal.class)));
    }

    Watch toHandle() {
        return new Watch("accounting.cheques", "Cheques the bank should have paid", Watch.Kind.CHECK, "The date on these cheques has come. Take them to the bank, or say what the bank did with them.", AccountingTypes.REPORTS, day -> {
            var found = new java.util.ArrayList<Watch.Finding>();
            for (var r : db.fetch("""
                    SELECT 'accounting.cheque_in', x.id, 'From ' || c.name || ', ' || x.cheque_no, x.amount, x.cheque_date FROM accounting.cheque_in x JOIN contacts.contact c ON c.id = x.contact_id WHERE x.state = 'WAITING' AND x.cheque_date <= ?::date
                    UNION ALL SELECT 'accounting.cheque_out', x.id, 'To ' || c.name || ', ' || x.cheque_no, x.amount, x.cheque_date FROM accounting.cheque_out x JOIN contacts.contact c ON c.id = x.contact_id WHERE x.state = 'WAITING' AND x.cheque_date < ?::date - 7
                    ORDER BY 5 LIMIT\s""" + Watch.MOST, day, day))
                found.add(new Watch.Finding(r.get(2) + ": " + companies.get().number(r.get(3, BigDecimal.class)) + ", dated " + companies.get().date(r.get(4, LocalDate.class)), "/r/" + r.get(0) + "/" + r.get(1)));
            return found;
        });
    }

    @Configuration
    static class Types {

        @Bean RecordType chequeIn(Cheques cheques) { return cheque(cheques, true); }
        @Bean RecordType chequeOut(Cheques cheques) { return cheque(cheques, false); }
        @Bean NumberSeries chequeInNumbers() { return new NumberSeries("CHI", "Cheques received"); }
        @Bean NumberSeries chequeOutNumbers() { return new NumberSeries("CHO", "Cheques given"); }

        private static RecordType cheque(Cheques cheques, boolean in) {
            var key = type(in);
            return new RecordType(key, in ? "Cheque received" : "Cheque given", in ? "Cheques received" : "Cheques given", key, "number",
                    Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", in ? "Customer" : "Supplier", Contacts.CONTACT).choosingFrom(in ? "customer=true" : "supplier=true").asRequired(),
                    Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waiting for the bank", "CLEARED", "Paid by the bank", "BOUNCED", "Bounced", "CANCELLED", "Cancelled").asReadOnly(),
                    Field.text("chequeNo", "Cheque number").asRequired().searchable(), Field.text("bankName", in ? "Their bank and branch" : "Written to, if another name").hiddenInList(),
                    Field.of("date", in ? "Received on" : "Given on", Kind.DATE).startingWith("TODAY"), Field.of("chequeDate", "Date on the cheque", Kind.DATE), Field.of("amount", "Amount", Kind.MONEY),
                    in ? Field.link("bankId", "Paid into", ACCOUNT).choosingFrom("kind=BANK").hiddenInList() : Field.link("bankId", "Bank account", ACCOUNT).choosingFrom("kind=BANK").asRequired().hiddenInList(),
                    Field.of("clearedOn", "Paid by the bank on. Left empty: today", Kind.DATE).hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                    Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList(), Field.link("clearEntryId", "Entry of the bank", ENTRY).asReadOnly().hiddenInList(),
                    Field.lines("lines", in ? "Settles these invoices" : "Settles these bills", key + "_line", Field.link("documentId", in ? "Invoice" : "Bill", Documents.type(in)).choosingFrom("state=OPEN").asRequired(), Field.of("amount", "Amount", Kind.MONEY)))
                    .sortedBy("-chequeDate").beforeSave(d -> cheques.check(d, in))
                    .lockedWhen(r -> r.is("state", "DRAFT") || r.is("state", "WAITING") ? Optional.empty() : Optional.of("This is in the books, so it stays as it is."))
                    .beforeArchive(r -> { if (!r.is("state", "DRAFT")) throw Problem.conflict("This is in the books, so it stays."); })
                    .action(new Action("post", "Post", key + ".post", true, r -> r.is("state", "DRAFT"), r -> cheques.post(r, in)))
                    .action(new Action("clear", "The bank paid it", key + ".post", true, r -> r.is("state", "WAITING"), r -> cheques.clear(r, in)))
                    .action(new Action("bounce", "It bounced", key + ".post", true, r -> r.is("state", "WAITING") || r.is("state", "CLEARED"), r -> cheques.undo(r, in, true)))
                    .action(new Action("cancel", in ? "Give it back" : "Cancel the cheque", key + ".post", true, r -> r.is("state", "WAITING"), r -> cheques.undo(r, in, false)));
        }
    }
}
