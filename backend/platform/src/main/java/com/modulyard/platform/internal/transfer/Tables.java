package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Problem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.reader.CellType;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.ReadingOptions;

/** Reads and writes CSV and Excel files. */
public final class Tables {

    static final int MAX_ROWS = 20_000;
    static final int MAX_COLUMNS = 200;
    private static final Pattern FORMAT_LITERALS = Pattern.compile("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.|[_*].");
    private static final Pattern DATE_PART = Pattern.compile("[dy]", Pattern.CASE_INSENSITIVE);

    private Tables() {}

    public static List<List<String>> read(String name, byte[] content) {
        var rows = new ArrayList<List<String>>();
        try {
            if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".xlsx")) {
                try (var book = new ReadableWorkbook(new ByteArrayInputStream(content), new ReadingOptions(true, false)); var sheet = book.getFirstSheet().openStream()) {
                    var all = sheet.iterator();
                    while (all.hasNext()) {
                        var row = new ArrayList<String>();
                        for (var cell : all.next()) row.add(cell == null || cell.getType() == CellType.EMPTY ? "" : text(cell));
                        add(rows, row);
                    }
                }
            } else {
                var text = new InputStreamReader(new ByteArrayInputStream(content), StandardCharsets.UTF_8);
                try (var csv = CSVFormat.DEFAULT.parse(text)) {
                    for (var record : csv) add(rows, new ArrayList<>(record.toList()));
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof Problem p) throw p;
            throw Problem.invalidField("file", "This file could not be read. Save it as .csv or .xlsx and try again.");
        }
        if (!rows.isEmpty() && !rows.getFirst().isEmpty()) rows.getFirst().set(0, rows.getFirst().getFirst().replace("\uFEFF", ""));
        return rows;
    }

    private static String text(org.dhatim.fastexcel.reader.Cell cell) {
        if (cell.getType() == CellType.NUMBER) {
            var id = cell.getDataFormatId();
            var format = cell.getDataFormatString();
            if (id != null && (id >= 14 && id <= 17 || id == 22) || format != null && DATE_PART.matcher(FORMAT_LITERALS.matcher(format).replaceAll("")).find()) {
                return cell.asDate().toLocalDate().toString();
            }
            return cell.asNumber().stripTrailingZeros().toPlainString();
        }
        return cell.getType() == CellType.BOOLEAN ? cell.asBoolean().toString() : cell.getText();
    }

    private static void add(List<List<String>> rows, List<String> row) {
        if (row.stream().allMatch(String::isBlank)) return;
        if (rows.size() > MAX_ROWS) throw Problem.invalidField("file", "Import at most 20,000 rows at a time.");
        if (row.size() > MAX_COLUMNS) throw Problem.invalidField("file", "Use at most 200 columns.");
        rows.add(row);
    }

    public interface Rows {
        /** @return the next group of rows, or an empty list at the end */
        List<List<Object>> next();
    }

    public static void write(boolean excel, List<String> headers, Rows rows, OutputStream out) throws IOException {
        if (excel) {
            try (var book = new Workbook(out, "Modulyard", "1.0")) {
                var sheet = book.newWorksheet("Export");
                for (int c = 0; c < headers.size(); c++) {
                    sheet.value(0, c, headers.get(c));
                    sheet.style(0, c).bold().set();
                }
                int number = 1;
                for (var group = rows.next(); !group.isEmpty(); group = rows.next()) for (var row : group) {
                    for (int c = 0; c < row.size(); c++) switch (row.get(c)) {
                        case null -> {}
                        case java.math.BigDecimal n -> sheet.value(number, c, n);
                        case Integer n -> sheet.value(number, c, n);
                        case java.time.LocalDate d -> {
                            sheet.value(number, c, d);
                            sheet.style(number, c).format("yyyy-mm-dd").set();
                        }
                        case String[] tags -> sheet.value(number, c, String.join(", ", tags));
                        case Object o -> sheet.value(number, c, o.toString());
                    }
                    number++;
                }
            }
            return;
        }
        var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        // Excel needs this mark to read a CSV file as UTF-8.
        writer.write('\uFEFF');
        var csv = CSVFormat.DEFAULT.print(writer);
        csv.printRecord(headers.stream().map(Tables::safe).toList());
        for (var group = rows.next(); !group.isEmpty(); group = rows.next()) {
            for (var row : group) csv.printRecord(row.stream().map(Tables::safe).toList());
        }
        csv.flush();
    }

    /** Stops a spreadsheet program from running text that looks like a formula. */
    private static Object safe(Object value) {
        return value instanceof String s && !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 && !s.matches("[+-]?[0-9 ()./-]+") ? "'" + s : value;
    }
}
