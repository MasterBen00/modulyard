package com.modulyard.platform.reports;

import static org.springframework.web.util.HtmlUtils.htmlEscape;

import com.modulyard.platform.Company;
import com.modulyard.platform.internal.print.Letterhead;
import com.modulyard.platform.internal.print.PdfMaker;
import com.modulyard.platform.internal.transfer.Tables;
import com.modulyard.platform.records.Field.Kind;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Writes the rows of a report as a PDF or a spreadsheet. */
@Component
public class ReportFiles {

    private final Company.Current companies;
    private final TransactionTemplate transaction;
    private final Letterhead letterhead;
    private final PdfMaker pdf;

    ReportFiles(Company.Current companies, TransactionTemplate transaction, Letterhead letterhead, PdfMaker pdf) {
        this.companies = companies;
        this.transaction = transaction;
        this.letterhead = letterhead;
        this.pdf = pdf;
    }

    /** @param dates written under the title, such as the first and last day */
    public byte[] pdf(String title, List<LocalDate> dates, Report.Result result) {
        return pdf.make(html(title, dates, result));
    }

    /** @param excel false for CSV */
    public byte[] table(Report.Result result, boolean excel) {
        var rows = new ArrayList<List<Object>>();
        for (var row : result.rows()) {
            var values = new ArrayList<>(row.values());
            if (row.indent() > 0) values.set(0, "   ".repeat(row.indent()) + values.getFirst());
            rows.add(values);
        }
        var out = new ByteArrayOutputStream();
        var all = List.of(rows).iterator();
        try {
            Tables.write(excel, result.columns().stream().map(Report.Column::title).toList(), () -> all.hasNext() ? all.next() : List.of(), out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private String html(String title, List<LocalDate> dates, Report.Result result) {
        var c = companies.get();
        var out = new StringBuilder(transaction.execute(s -> letterhead.top(c, title, String.join(" to ", dates.stream().map(c::date).toList()))));
        for (var text : new String[] {result.problem(), result.note()}) if (text != null) out.append("<p>").append(htmlEscape(text)).append("</p>");
        out.append("<table><thead><tr>");
        for (var column : result.columns()) out.append("<th").append(right(column)).append(">").append(htmlEscape(column.title())).append("</th>");
        out.append("</tr></thead><tbody>");
        for (var row : result.rows()) {
            out.append("<tr class=\"").append(switch (row.look()) { case HEADING -> "head"; case TOTAL -> "total"; default -> ""; }).append("\">");
            for (int i = 0; i < result.columns().size(); i++) {
                var column = result.columns().get(i);
                out.append("<td").append(right(column));
                if (i == 0 && row.indent() > 0) out.append(" style=\"padding-left:").append(2 + row.indent() * 5).append("mm\"");
                out.append(">").append(i < row.values().size() ? htmlEscape(text(c, column, row.values().get(i))) : "").append("</td>");
            }
            out.append("</tr>");
        }
        return out.append("</tbody></table>").append(letterhead.bottom(c)).toString();
    }

    private static String right(Report.Column column) {
        return column.kind() == Kind.MONEY || column.kind() == Kind.DECIMAL ? " class=\"right\"" : "";
    }

    private static String text(Company c, Report.Column column, Object value) {
        return switch (value) {
            case null -> "";
            case BigDecimal n -> column.kind() == Kind.MONEY ? c.money(n) : c.number(n);
            case LocalDate d -> c.date(d);
            default -> value.toString();
        };
    }
}
