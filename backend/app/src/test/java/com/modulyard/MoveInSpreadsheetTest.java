package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Spreadsheet;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.junit.jupiter.api.Test;

class MoveInSpreadsheetTest {

    @Test
    void workbookDatesBecomeDatesAndFormattedMoneyStaysNumeric() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var book = new Workbook(out, "Modulyard", "1.0")) {
            var sheet = book.newWorksheet("Unpaid invoices");
            sheet.value(0, 0, "Date");
            sheet.value(0, 1, "Amount");
            sheet.value(1, 0, LocalDate.parse("2025-12-08"));
            sheet.style(1, 0).format("yyyy-mm-dd").set();
            sheet.value(1, 1, 500);
            sheet.style(1, 1).format("\"BDT\" #,##0.00").set();
        }
        assertThat(Spreadsheet.read("unpaid.xlsx", out.toByteArray())).containsExactly(List.of("Date", "Amount"), List.of("2025-12-08", "500"));
    }
}
