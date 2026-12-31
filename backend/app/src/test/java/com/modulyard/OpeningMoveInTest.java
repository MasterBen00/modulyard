package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import org.dhatim.fastexcel.Workbook;
import org.junit.jupiter.api.Test;

class OpeningMoveInTest extends IntegrationTest {

    private static final String OPENING = "/api/accounting/opening?date=2026-01-01&save=";
    private static final String TRIAL = "Account,Amount\n1020,950\nCustomers,100\nSuppliers,-50\n3000,-1000\n";

    @Test
    void theUnpaidFilesReplaceControlTotalsAndKeepTheOriginalDates() throws IOException {
        var owner = signUp("Opening files");
        var books = new Books(owner);
        Fill.add(owner, "contacts.contact", Map.of("name", "Old shop", "kind", "ORGANISATION", "customer", true));
        Fill.add(owner, "contacts.contact", Map.of("name", "Tea garden", "kind", "ORGANISATION", "supplier", true));
        var files = Map.of("file", csv(TRIAL), "invoices", invoices("old shop", 100),
                "bills", csv("Contact,Number,Date,Due date,Amount\nTea garden,BILL-2,2025-12-20,2026-01-20,50\n"));
        var preview = owner.upload(OPENING + "false", files).ok().body();
        assertThat(preview.get("problem").isNull()).isTrue();
        assertThat(preview.get("entryId").isNull()).isTrue();
        assertThat(preview.get("lines").get(1).get("replaced").asBoolean()).isTrue();
        assertThat(preview.get("lines").get(4).get("reference").asString()).isEqualTo("INV-7");
        var mixed = owner.upload(OPENING + "false", Map.of("file", csv(TRIAL), "unpaid", csv("""
                Type,Contact,Number,Date,Due date,Amount
                Bill,Tea garden,BILL-2,2025-12-20,2026-01-20,50
                Invoice,Old shop,INV-7,2025-12-08,2026-01-08,100
                """))).ok().body();
        assertThat(mixed.get("problem").isNull()).isTrue();
        assertThat(mixed.get("lines").get(4).get("reference").asString()).isEqualTo("BILL-2");
        assertThat(mixed.get("lines").get(5).get("reference").asString()).isEqualTo("INV-7");
        var company = owner.companyId();
        var open = """
                SELECT number || ' ' || date || ' ' || due_on || ' ' || side AS document
                  FROM accounting.open_item WHERE company_id = ? ORDER BY number
                """;
        assertThat(everything().sql(open).param(company).query(String.class).list()).isEmpty();
        owner.upload(OPENING + "true", files).ok();
        assertThat(everything().sql(open).param(company).query(String.class).list())
                .containsExactly("BILL-2 2025-12-20 2026-01-20 SUPPLIER", "INV-7 2025-12-08 2026-01-08 CUSTOMER");
        assertThat(books.report("ageing", "side=CUSTOMER&on=2025-12-31").toString()).doesNotContain("Old shop");
        assertThat(books.report("ageing", "side=CUSTOMER&on=2026-01-01").toString()).contains("Old shop");
        books.check();
    }

    @Test
    void unknownContactsMismatchedTotalsAndClosedPeriodsStopTheSave() throws IOException {
        var owner = signUp("Check opening files");
        new Books(owner);
        Fill.add(signUp("Other books"), "contacts.contact", Map.of("name", "Old shop", "kind", "ORGANISATION", "customer", true));
        var trial = csv("Account code,Debit,Credit\n1020,900,\n1100,100,\n3000,,1000\n");
        var files = Map.of("file", trial, "invoices", invoices("Old shop", 100));
        var unknown = owner.upload(OPENING + "false", files).ok().body();
        assertThat(unknown.get("lines").get(3).get("problem").asString()).contains("contact");
        owner.upload(OPENING + "true", files).is(422);
        Fill.add(owner, "contacts.contact", Map.of("name", "Old shop", "kind", "ORGANISATION", "customer", true));
        var mismatched = owner.upload(OPENING + "false", Map.of("file", trial, "invoices", invoices("Old shop", 99))).ok().body();
        assertThat(mismatched.get("problem").asString()).contains("do not add up");
        everything().sql("UPDATE accounting.settings SET locked_until = DATE '2026-01-01' WHERE company_id = ?").param(owner.companyId()).update();
        owner.upload(OPENING + "true", files).is(422);
        assertThat(everything().sql("SELECT count(*) FROM accounting.entry WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single()).isZero();
    }

    private static Upload csv(String content) { return new Upload("opening.csv", content.getBytes(StandardCharsets.UTF_8)); }

    private static Upload invoices(String contact, int amount) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var book = new Workbook(out, "Modulyard", "1.0")) {
            var sheet = book.newWorksheet("Unpaid");
            var headers = new String[] {"Contact", "Number", "Date", "Due date", "Amount", "Currency"};
            for (int i = 0; i < headers.length; i++) sheet.value(0, i, headers[i]);
            sheet.value(1, 0, contact);
            sheet.value(1, 1, "INV-7");
            sheet.value(1, 2, LocalDate.parse("2025-12-08"));
            sheet.value(1, 3, LocalDate.parse("2026-01-08"));
            sheet.style(1, 2).format("yyyy-mm-dd").set();
            sheet.style(1, 3).format("yyyy-mm-dd").set();
            sheet.value(1, 4, amount);
            sheet.value(1, 5, "BDT");
        }
        return new Upload("invoices.xlsx", out.toByteArray());
    }
}
