package com.modulyard.platform.reports;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The same report of several companies, side by side with their total. */
final class Combined {

    /** @param rate what one unit of its money is in ours */
    record Part(String company, BigDecimal rate, Report.Result result) {}

    private static final class Line {
        final Report.Row first;
        final BigDecimal[] amounts;

        Line(Report.Row first, int companies) {
            this.first = first;
            this.amounts = new BigDecimal[companies];
        }
    }

    private Combined() {}

    private static boolean counts(Report.Column c) { return c.kind() == Kind.MONEY || c.kind() == Kind.DECIMAL || c.kind() == Kind.WHOLE_NUMBER; }

    /** @param column the title of the column to compare, or null for the last one with money */
    static Report.Result of(List<Part> parts, String column, int decimals) {
        var columns = parts.getFirst().result().columns();
        int chosen = -1;
        for (int i = 0; i < columns.size(); i++) if (column == null ? columns.get(i).kind() == Kind.MONEY : columns.get(i).title().equals(column) && counts(columns.get(i))) chosen = i;
        if (chosen < 0) throw Problem.invalidField("column", column == null ? "This report has no column with money. Choose another one." : "This report has no such column with numbers.");
        var lines = new ArrayList<Line>();
        for (int at = 0; at < parts.size(); at++) {
            var part = parts.get(at);
            var known = new HashMap<String, Line>();
            String heading = "";
            for (var line : lines) {
                if (line.first.look() == Report.Look.HEADING) heading = String.valueOf(line.first.values().getFirst());
                known.putIfAbsent(key(heading, line.first, columns), line);
            }
            heading = "";
            int after = 0;
            int own = column(part.result().columns(), columns.get(chosen).title());
            for (var row : part.result().rows()) {
                if (row.look() == Report.Look.HEADING) heading = String.valueOf(row.values().getFirst());
                var key = key(heading, row, part.result().columns());
                var line = known.get(key);
                if (line == null) {
                    // It stands where it stood in its own report: right after the row before it.
                    line = new Line(row, parts.size());
                    lines.add(after, line);
                    known.put(key, line);
                }
                after = lines.indexOf(line) + 1;
                if (row.look() != Report.Look.HEADING && own >= 0 && own < row.values().size() && row.values().get(own) instanceof Number n) {
                    var amount = n instanceof BigDecimal b ? b : new BigDecimal(n.toString());
                    if (columns.get(chosen).kind() == Kind.MONEY) amount = amount.multiply(part.rate());
                    line.amounts[at] = Report.sum(line.amounts[at], amount);
                }
            }
        }
        var titles = new ArrayList<Report.Column>();
        for (var c : columns) if (c.kind() == Kind.TEXT) titles.add(c);
        int words = titles.size();
        var kind = columns.get(chosen).kind() == Kind.MONEY ? Kind.MONEY : Kind.DECIMAL;
        for (var p : parts) titles.add(new Report.Column(p.company(), kind));
        titles.add(new Report.Column("Together", kind));
        var rows = lines.stream().map(line -> {
            if (line.first.look() == Report.Look.HEADING) return line.first;
            var values = new ArrayList<Object>();
            for (int i = 0; i < columns.size(); i++) if (columns.get(i).kind() == Kind.TEXT) values.add(i < line.first.values().size() ? line.first.values().get(i) : null);
            while (values.size() < words) values.add(null);
            BigDecimal total = null;
            for (var amount : line.amounts) {
                var shown = amount == null || kind != Kind.MONEY ? amount : amount.setScale(decimals, java.math.RoundingMode.HALF_UP);
                values.add(shown);
                total = Report.sum(total, shown);
            }
            values.add(total);
            // A link would open the record in the wrong company.
            return new Report.Row(values, line.first.look(), line.first.indent(), null);
        }).toList();
        var problems = parts.stream().filter(p -> p.result().problem() != null).map(p -> p.company() + ": " + p.result().problem()).toList();
        return new Report.Result(titles, rows, columns.get(chosen).title() + " of each company. What the companies sold to or owe each other is still in it.", problems.isEmpty() ? null : String.join(" ", problems));
    }

    private static int column(List<Report.Column> columns, String title) {
        for (int i = columns.size() - 1; i >= 0; i--) if (columns.get(i).title().equals(title)) return i;
        return -1;
    }

    private static String key(String heading, Report.Row row, List<Report.Column> columns) {
        var key = new StringBuilder(heading).append('\n').append(row.look()).append(row.indent());
        for (int i = 0; i < columns.size() && i < row.values().size(); i++) if (columns.get(i).kind() == Kind.TEXT) key.append('\n').append(row.values().get(i));
        return key.toString();
    }

    /** "id:rate,id:rate" */
    static Map<String, BigDecimal> rates(String text) {
        var rates = new HashMap<String, BigDecimal>();
        if (text == null || text.isBlank()) return rates;
        for (var one : text.split(",")) {
            try {
                var rate = new BigDecimal(one.substring(one.indexOf(':') + 1).strip());
                if (rate.signum() <= 0 || rate.precision() > 20) throw new NumberFormatException();
                rates.put(one.substring(0, Math.max(one.indexOf(':'), 0)).strip(), rate);
            } catch (NumberFormatException e) {
                throw Problem.invalidField("rates", "Enter each rate as a number above 0.");
            }
        }
        return rates;
    }
}
