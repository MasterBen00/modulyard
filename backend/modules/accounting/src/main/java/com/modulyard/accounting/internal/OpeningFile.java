package com.modulyard.accounting.internal;

import com.modulyard.platform.Problem;
import com.modulyard.platform.Spreadsheet;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.web.multipart.MultipartFile;

record OpeningFile(List<OpeningFile.Row> rows, Map<String, Integer> columns) {

    record Row(int number, List<String> cells) {}

    static OpeningFile read(MultipartFile file) throws IOException {
        var rows = Spreadsheet.read(file.getOriginalFilename(), file.getBytes());
        if (rows.size() < 2) throw Problem.invalidField("file", "The file needs headings and at least one row.");
        var columns = new HashMap<String, Integer>();
        for (int i = 0; i < rows.getFirst().size(); i++) {
            columns.putIfAbsent(rows.getFirst().get(i).strip().toLowerCase(Locale.ROOT), i);
        }
        return new OpeningFile(IntStream.range(1, rows.size()).mapToObj(i -> new Row(i + 1, rows.get(i))).toList(), columns);
    }

    boolean has(String... headings) {
        for (var heading : headings) if (columns.containsKey(heading)) return true;
        return false;
    }

    String cell(Row row, String... headings) {
        for (var heading : headings) {
            var i = columns.get(heading);
            if (i != null && i < row.cells().size() && !row.cells().get(i).isBlank()) return row.cells().get(i).strip();
        }
        return null;
    }

    static BigDecimal amount(String text, boolean signed, List<String> problems) {
        if (text == null) return BigDecimal.ZERO;
        try {
            if (!text.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+|\\d{1,3}(,\\d{2,3})+(\\.\\d+)?)")) throw new NumberFormatException();
            var amount = new BigDecimal(text.replace(",", ""));
            if (!signed && amount.signum() < 0) problems.add("Use a positive amount.");
            if (amount.stripTrailingZeros().scale() > 2) problems.add("Use at most two digits after the point.");
            return amount;
        } catch (NumberFormatException e) {
            problems.add("\"" + text + "\" is not a number.");
            return BigDecimal.ZERO;
        }
    }

    static LocalDate date(String text, String heading, boolean required, List<String> problems) {
        if (text == null && !required) return null;
        if (text != null) try {
            var date = LocalDate.parse(text);
            if (date.getYear() >= 1800 && date.getYear() <= 2200) return date;
        } catch (DateTimeParseException ignored) {}
        problems.add("Write " + heading + " as year-month-day.");
        return null;
    }
}
