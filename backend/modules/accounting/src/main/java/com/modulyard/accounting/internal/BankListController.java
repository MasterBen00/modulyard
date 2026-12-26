package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.BankAccounts;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Whom a payment run pays, how much and to which approved account, to type or upload at the bank. */
@RestController
class BankListController {

    /** @param account null when none is approved yet, or this person may not see bank accounts */
    record Line(UUID contactId, String contact, BigDecimal amount, BankAccounts.Account account) {}
    record BankList(String number, boolean seesAccounts, List<Line> lines) {}

    private final DSLContext db;
    private final Records records;
    private final BankAccounts accounts;

    BankListController(DSLContext db, Records records, BankAccounts accounts) {
        this.db = db;
        this.records = records;
        this.accounts = accounts;
    }

    @GetMapping("/api/accounting/payment-runs/{id}/bank-list")
    @Transactional(readOnly = true)
    public BankList list(@PathVariable UUID id) {
        var run = records.get(Accounting.PAYMENT_RUN, id);
        boolean sees = Actor.current().can(Contacts.BANK_ACCOUNT + ".view");
        var rows = db.fetch("SELECT b.contact_id, c.name, sum(l.amount) FROM accounting.payment_run_line l JOIN accounting.bill b ON b.id = l.document_id JOIN contacts.contact c ON c.id = b.contact_id WHERE l.parent_id = ?::uuid GROUP BY 1, 2 ORDER BY lower(c.name), 1", id);
        var known = sees ? accounts.approved(rows.getValues(0, UUID.class)) : java.util.Map.<UUID, BankAccounts.Account>of();
        var lines = new ArrayList<Line>();
        rows.forEach(r -> lines.add(new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), known.get(r.get(0, UUID.class)))));
        return new BankList(run.text("number"), sees, lines);
    }

    /** Banks want different files, so this is a plain one to copy from. Contacts without an approved account are not in it. */
    @GetMapping("/api/accounting/payment-runs/{id}/bank-list.csv")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        Actor.current().require(Contacts.BANK_ACCOUNT + ".view");
        var list = list(id);
        // Excel needs this mark to read the file as UTF-8.
        var out = new StringBuilder("\ufeffName of the account,Account number,Bank,Branch,Bank code,Amount,Reference\r\n");
        for (var l : list.lines()) if (l.account() != null) {
            var a = l.account();
            out.append(java.util.stream.Stream.of(a.name(), a.number(), a.bank(), a.branch(), a.bankCode(), l.amount().toPlainString(), list.number()).map(BankListController::cell).collect(java.util.stream.Collectors.joining(","))).append("\r\n");
        }
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).cacheControl(CacheControl.noStore())
                .header("Content-Disposition", ContentDisposition.attachment().filename("bank-list.csv").build().toString()).body(out.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** A cell that starts like a formula would be run by a spreadsheet. */
    private static String cell(String text) {
        if (text == null) return "";
        var safe = !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 ? "'" + text : text;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }
}
