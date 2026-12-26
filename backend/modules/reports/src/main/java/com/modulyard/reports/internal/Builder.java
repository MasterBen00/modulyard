package com.modulyard.reports.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Formula;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.Records.By;
import com.modulyard.platform.records.Records.Filter;
import com.modulyard.platform.records.Records.Measure;
import com.modulyard.platform.records.Records.Query;
import com.modulyard.platform.records.Records.Total;
import com.modulyard.platform.reports.Careful;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.Report.Column;
import com.modulyard.platform.reports.Report.Look;
import com.modulyard.platform.reports.Report.Row;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Runs a report somebody put together, always with the rights of the person who looks at it. */
@Component
class Builder {

    private static final int MOST_RECORDS = 5_000;
    private static final int MOST_ACROSS = 24;

    /** @param field the date the period is about */
    record Span(String field, String preset, LocalDate from, LocalDate to) {}

    /**
     * @param source a record type
     * @param columns for a plain list of records
     * @param by for a report that adds up; @param across shows the last of them as columns
     * @param compare NONE, BEFORE or YEAR
     * @param sort a field for a list; for a report that adds up, the number of the measure to put the highest first
     * @param look one of LOOKS
     * @param extra columns worked out from the others, which are called a, b, c and so on
     */
    record Definition(String source, List<String> columns, List<By> by, boolean across, List<Measure> measures, List<Filter> filters, Span period, String compare, String sort, String look, List<Extra> extra) {
        Definition {
            columns = columns == null ? List.of() : columns;
            by = by == null ? List.of() : by;
            measures = measures == null ? List.of() : measures;
            filters = filters == null ? List.of() : filters;
            compare = compare == null ? "NONE" : compare;
            extra = extra == null ? List.of() : extra;
        }
        boolean adds() { return !measures.isEmpty(); }
        Definition during(String preset, LocalDate from, LocalDate to) {
            return period == null || preset == null ? this : new Definition(source, columns, by, across, measures, filters, new Span(period.field, preset, from, to), compare, sort, look, extra);
        }
    }

    static final List<String> LOOKS = List.of("TABLE", "BAR", "FUNNEL", "SHADES", "FLOW", "MAP");

    /** @param kind NUMBER, MONEY or PERCENT */
    record Extra(String title, String formula, String kind) {}

    /** Names as in "contactId>city" or "lines.itemId" that this report uses. */
    private static List<String> names(Definition d) {
        var all = new ArrayList<>(d.columns());
        d.by().forEach(b -> all.add(b.field()));
        d.measures().forEach(m -> all.add(m.field()));
        d.filters().forEach(f -> all.add(f.field()));
        if (d.sort() != null) all.add(d.sort().replaceFirst("^-", ""));
        all.removeIf(java.util.Objects::isNull);
        return all;
    }

    record Made(Report.Result result, LocalDate from, LocalDate to, boolean cut, OffsetDateTime madeAt) {}

    private final Records records;
    private final Company.Current companies;
    private final Careful careful;
    private final JsonMapper json;

    Builder(Records records, Company.Current companies, Careful careful, JsonMapper json) {
        this.records = records;
        this.companies = companies;
        this.careful = careful;
        this.json = json;
    }

    Made make(Definition d) {
        if (d.source() == null) throw Problem.invalidField("source", "Choose what the report is about.");
        try {
            records.type(d.source());
        } catch (Problem unknown) {
            throw Problem.invalidField("source", "Choose what the report is about.");
        }
        return careful.read(() -> new Run(d).make());
    }

    private final class Run {
        private final Definition d;
        private final RecordType type;
        private final List<Field> fields;
        private final Company company = companies.get();
        private final Periods.Span span;
        private final List<Formula> extras;

        Run(Definition d) {
            this.d = d;
            this.type = records.type(d.source());
            this.fields = records.fields(type.key(), names(d));
            this.extras = d.across() && d.adds() ? List.of() : d.extra().stream().map(this::extra).toList();
            this.span = d.period() == null || d.period().field() == null ? null : Periods.of(d.period().preset(), d.period().from(), d.period().to(), company);
            if (!List.of("NONE", "BEFORE", "YEAR").contains(d.compare())) throw Problem.invalid("This comparison is not known.");
        }

        Made make() {
            var result = !d.adds() ? list() : d.across() ? pivot() : sums();
            return new Made(result, span == null ? null : span.from(), span == null ? null : span.to(), false, com.modulyard.platform.reports.ReportsCopy.moment());
        }

        private Field field(String name) {
            var lines = Records.linesIn(name);
            int dot = lines == null ? -1 : lines.length();
            var within = dot < 0 ? fields : fields.stream().filter(f -> f.name().equals(lines)).findFirst().map(Field::lines).orElse(List.of());
            return within.stream().filter(f -> f.name().equals(name.substring(dot + 1))).findFirst()
                    .orElseThrow(() -> Problem.invalid("This report uses a field that you may not see, or that is gone: " + name + "."));
        }

        // ---- columns worked out from the others

        private Formula extra(Extra e) {
            if (d.extra().size() > 6) throw Problem.invalid("Use up to 6 worked out columns.");
            if (e.title() == null || e.title().isBlank() || e.title().length() > 80) throw Problem.invalid("Give the worked out column a name.");
            if (!List.of("NUMBER", "MONEY", "PERCENT").contains(String.valueOf(e.kind()))) throw Problem.invalid("This kind of column is not known.");
            long letters = d.adds() ? d.measures().size() : d.columns().stream().map(this::field).filter(this::counts).count();
            try {
                var formula = new Formula(e.formula());
                for (var name : formula.names()) if (name.length() != 1 || name.charAt(0) - 'a' >= letters || name.charAt(0) < 'a') throw Problem.invalid(e.title() + ": there is no column called " + name + "." + (letters == 0 ? " Choose a column with numbers first." : ""));
                return formula;
            } catch (Formula.Wrong wrong) {
                throw Problem.invalid(e.title() + ": " + wrong.getMessage());
            }
        }

        private boolean counts(Field f) { return List.of(Kind.MONEY, Kind.DECIMAL, Kind.WHOLE_NUMBER).contains(f.kind()); }

        private void extraColumns(List<Column> columns) {
            for (var e : d.extra()) if (!extras.isEmpty()) columns.add(new Column(e.title().strip() + (e.kind().equals("PERCENT") && !e.title().contains("%") ? " %" : ""), e.kind().equals("MONEY") ? Kind.MONEY : Kind.DECIMAL));
        }

        /** Empty when a number is missing or it cannot be worked out, such as a part of nothing. */
        private void extras(List<Object> values, List<BigDecimal> numbers) {
            for (int i = 0; i < extras.size(); i++) {
                BigDecimal result = null;
                try {
                    result = extras.get(i).value(name -> numbers.get(name.charAt(0) - 'a'));
                    if (result != null) result = result.setScale(d.extra().get(i).kind().equals("PERCENT") ? 1 : 2, RoundingMode.HALF_UP);
                } catch (Formula.Wrong nothing) { /* Then the cell stays empty. */ }
                values.add(result);
            }
        }

        private List<Filter> filters(Periods.Span span) {
            var all = new ArrayList<>(d.filters());
            if (span != null) all.addAll(days(d.period().field(), span.from(), span.to()));
            return all;
        }

        /** A date with a time counts on its day in the company. */
        private List<Filter> days(String name, LocalDate from, LocalDate to) {
            if (field(name).kind() == Kind.DATE) return List.of(new Filter(name, "at_least", from.toString()), new Filter(name, "at_most", to.toString()));
            if (field(name).kind() != Kind.MOMENT) throw Problem.invalid(field(name).title() + " is not a date.");
            var zone = company.timeZone();
            return List.of(new Filter(name, "at_least", from.atStartOfDay(zone).toOffsetDateTime().toString()), new Filter(name, "less", to.plusDays(1).atStartOfDay(zone).toOffsetDateTime().toString()));
        }

        private Query query(List<Filter> filters) { return new Query(null, filters, null, false, 0, 50); }

        private String link(List<Filter> filters) {
            return "/r/" + type.key() + "?filters=" + URLEncoder.encode(json.writeValueAsString(filters), StandardCharsets.UTF_8);
        }

        // ---- a plain list

        private Report.Result list() {
            if (d.columns().isEmpty()) throw Problem.invalidField("columns", "Choose at least one column.");
            var columns = d.columns().stream().map(this::field).toList();
            if (columns.stream().anyMatch(f -> f.kind() == Kind.LINES)) throw Problem.invalid("Lines cannot be a column. Add up their amounts instead.");
            var rows = new ArrayList<Row>();
            var totals = new BigDecimal[columns.size() + extras.size()];
            var filters = filters(span);
            long all = 0;
            for (int page = 0; rows.size() < MOST_RECORDS; page++) {
                var found = records.find(type.key(), new Query(null, filters, d.sort(), false, page, 500), d.columns());
                all = found.total();
                for (var record : found.rows()) {
                    var values = new ArrayList<Object>();
                    for (int i = 0; i < columns.size(); i++) {
                        var f = columns.get(i);
                        var value = record.get(f.name());
                        values.add(readable(f, value, record.labels().get(f.name())));
                        if (f.kind() == Kind.MONEY && value != null) totals[i] = (totals[i] == null ? BigDecimal.ZERO : totals[i]).add((BigDecimal) value);
                    }
                    if (!extras.isEmpty()) {
                        extras(values, columns.stream().filter(this::counts).map(f -> record.get(f.name()) == null ? null : new BigDecimal(record.get(f.name()).toString())).toList());
                        for (int i = columns.size(); i < values.size(); i++) if (d.extra().get(i - columns.size()).kind().equals("MONEY") && values.get(i) != null) totals[i] = (totals[i] == null ? BigDecimal.ZERO : totals[i]).add((BigDecimal) values.get(i));
                    }
                    rows.add(new Row(values, Look.NORMAL, 0, "/r/" + type.key() + "/" + record.id()));
                }
                if (found.rows().size() < 500) break;
            }
            boolean cut = all > rows.size();
            if (!cut && Arrays.stream(totals).anyMatch(t -> t != null) && rows.size() > 1) {
                var last = new ArrayList<Object>(Arrays.asList(totals));
                if (last.getFirst() == null) last.set(0, "Total");
                rows.add(new Row(last, Look.TOTAL, 0, null));
            }
            var heads = new ArrayList<Column>(columns.stream().map(f -> new Column(f.title(), shown(f))).toList());
            extraColumns(heads);
            return new Report.Result(heads, rows,
                    cut ? "Only the first " + rows.size() + " of " + all + " are here. Add a filter to see fewer." : null, null);
        }

        private Kind shown(Field f) {
            return switch (f.kind()) { case MONEY, DATE, MOMENT -> f.kind(); case WHOLE_NUMBER, DECIMAL -> Kind.DECIMAL; default -> Kind.TEXT; };
        }

        private Object readable(Field f, Object value, String label) {
            if (value == null) return null;
            return switch (f.kind()) {
                case LINK -> label;
                case CHOICE -> f.choices().stream().filter(c -> c.value().equals(value)).map(Field.Choice::title).findFirst().orElse(String.valueOf(value));
                case YES_NO -> Boolean.TRUE.equals(value) ? "Yes" : "No";
                case TAGS -> value instanceof Object[] a ? Arrays.stream(a).map(String::valueOf).collect(Collectors.joining(", ")) : String.join(", ", ((java.util.Collection<?>) value).stream().map(String::valueOf).toList());
                default -> value;
            };
        }

        // ---- adding up

        private String title(Measure m) {
            if (m.how().equals("COUNT")) return "Number of " + type.pluralTitle().toLowerCase(Locale.ROOT);
            var name = field(m.field()).title();
            return switch (m.how()) { case "AVERAGE" -> "Average " + name.toLowerCase(Locale.ROOT); case "LOWEST" -> "Lowest " + name.toLowerCase(Locale.ROOT); case "HIGHEST" -> "Highest " + name.toLowerCase(Locale.ROOT); default -> name; };
        }

        private Column column(Measure m, String title) {
            return new Column(title, !m.how().equals("COUNT") && field(m.field()).kind() == Kind.MONEY ? Kind.MONEY : Kind.DECIMAL);
        }

        private String name(By by, Object value, String label) {
            if (value == null) return "None";
            if (by.step() == null) return String.valueOf(value instanceof LocalDate day ? company.date(day) : readable(field(by.field()), value, label));
            var day = (LocalDate) value;
            return switch (by.step()) {
                case "WEEK" -> "Week of " + company.date(day);
                case "MONTH" -> day.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK));
                case "QUARTER" -> "Q" + ((day.getMonthValue() + 2) / 3) + " " + day.getYear();
                case "YEAR" -> String.valueOf(day.getYear());
                default -> company.date(day);
            };
        }

        /** The records behind one group. */
        private List<Filter> behind(List<By> by, Total total) {
            var all = new ArrayList<>(filters(span));
            for (int i = 0; i < by.size(); i++) {
                var name = by.get(i).field();
                var value = total.values().get(i);
                if (value == null) all.add(new Filter(name, "empty", null));
                else if (value instanceof LocalDate day) {
                    var step = by.get(i).step() == null ? "DAY" : by.get(i).step();
                    all.addAll(days(name, day, Periods.next(step, day).minusDays(1)));
                } else all.add(new Filter(name, "is", String.valueOf(value)));
            }
            return all;
        }

        private List<Total> sorted(List<Total> totals, List<By> by) {
            var order = Comparator.<Total>comparingInt(t -> 0);
            if (d.sort() != null && d.sort().matches("[0-7]") && Integer.parseInt(d.sort()) < d.measures().size()) {
                int m = Integer.parseInt(d.sort());
                order = order.thenComparing(t -> t.amounts().get(m), Comparator.nullsLast(Comparator.reverseOrder()));
            }
            for (int i = 0; i < by.size(); i++) {
                int n = i;
                order = order.thenComparing((a, b) -> {
                    Object x = a.values().get(n), y = b.values().get(n);
                    if (x == null || y == null) return x == y ? 0 : x == null ? 1 : -1;
                    if (x instanceof LocalDate p && y instanceof LocalDate q) return p.compareTo(q);
                    if (x instanceof BigDecimal p && y instanceof BigDecimal q) return p.compareTo(q);
                    // Choices keep the order in which they were set up.
                    if (field(by.get(n).field()).kind() == Kind.CHOICE) {
                        var choices = field(by.get(n).field()).choices().stream().map(Field.Choice::value).toList();
                        return Integer.compare(choices.indexOf(x), choices.indexOf(y));
                    }
                    return name(by.get(n), x, a.labels().get(n)).compareToIgnoreCase(name(by.get(n), y, b.labels().get(n)));
                });
            }
            return totals.stream().sorted(order).toList();
        }

        private static final String TOO_MANY = "There are too many groups to show them all. Add a filter, or group by something with fewer values.";

        private Report.Result sums() {
            var compared = span == null || d.compare().equals("NONE") ? null : d.compare().equals("YEAR") ? span.yearBefore() : span.before();
            var columns = new ArrayList<Column>();
            d.by().forEach(b -> columns.add(new Column(field(b.field()).title(), Kind.TEXT)));
            if (d.by().isEmpty()) columns.add(new Column("All", Kind.TEXT));
            for (var m : d.measures()) {
                columns.add(column(m, title(m)));
                if (compared != null) {
                    columns.add(column(m, d.compare().equals("YEAR") ? "A year before" : "Before"));
                    columns.add(new Column("Change %", Kind.DECIMAL));
                }
            }
            extraColumns(columns);
            var now = records.totals(type.key(), query(filters(span)), d.by(), d.measures());
            var earlier = new HashMap<List<Object>, Total>();
            if (compared != null) for (var t : records.totals(type.key(), query(filters(compared)), d.by(), d.measures())) earlier.put(moved(t, compared), t);
            var rows = new ArrayList<Row>();
            boolean full = now.size() == Records.MOST_TOTALS;
            var all = new ArrayList<>(now);
            // What was there before and is gone now belongs in the comparison too.
            var here = now.stream().map(Total::values).collect(Collectors.toSet());
            var none = java.util.Collections.<BigDecimal>nCopies(d.measures().size(), null);
            earlier.forEach((key, t) -> { if (!here.contains(key)) all.add(new Total(key, t.labels(), none)); });
            for (var t : sorted(all, d.by())) {
                var values = new ArrayList<Object>();
                for (int i = 0; i < d.by().size(); i++) values.add(name(d.by().get(i), t.values().get(i), t.labels().get(i)));
                if (d.by().isEmpty()) values.add("Total");
                amounts(values, t.amounts(), compared == null ? null : earlier.get(t.values()));
                rows.add(new Row(values, d.by().isEmpty() ? Look.TOTAL : Look.NORMAL, 0, link(behind(d.by(), t))));
            }
            if (!d.by().isEmpty() && rows.size() > 1) {
                var values = new ArrayList<Object>(java.util.Collections.nCopies(d.by().size(), null));
                values.set(0, "Total");
                amounts(values, whole(span), compared == null ? null : new Total(List.of(), List.of(), whole(compared)));
                rows.add(new Row(values, Look.TOTAL, 0, null));
            }
            var note = compared == null ? null : "Compared with " + company.date(compared.from()) + " to " + company.date(compared.to()) + ".";
            return new Report.Result(columns, rows, full ? TOO_MANY : note, null);
        }

        /** Asked again instead of added up, because averages and counts of one record in two groups cannot be added. */
        private List<BigDecimal> whole(Periods.Span span) {
            return records.totals(type.key(), query(filters(span)), List.of(), d.measures()).getFirst().amounts();
        }

        private List<Object> moved(Total total, Periods.Span earlier) {
            var key = new ArrayList<Object>(total.values());
            for (int i = 0; i < key.size(); i++) {
                if (key.get(i) instanceof LocalDate day && d.by().get(i).field().equals(d.period().field())) key.set(i, Periods.start(d.by().get(i).step() == null ? "DAY" : d.by().get(i).step(), earlier.forward(day)));
            }
            return key;
        }

        private void amounts(List<Object> values, List<BigDecimal> now, Total before) {
            for (int i = 0; i < now.size(); i++) {
                var a = now.get(i);
                values.add(round(d.measures().get(i), a));
                if (d.compare().equals("NONE") || span == null) continue;
                var b = before == null ? null : before.amounts().get(i);
                values.add(round(d.measures().get(i), b));
                values.add(b == null || b.signum() == 0 ? null : (a == null ? BigDecimal.ZERO : a).subtract(b).multiply(BigDecimal.valueOf(100)).divide(b.abs(), 1, RoundingMode.HALF_UP));
            }
            extras(values, now);
        }

        private BigDecimal round(Measure m, BigDecimal amount) {
            return amount == null || !m.how().equals("AVERAGE") ? amount : amount.setScale(Math.max(2, 0), RoundingMode.HALF_UP).stripTrailingZeros();
        }

        // ---- one group as columns

        private Report.Result pivot() {
            if (d.by().size() < 2) throw Problem.invalid("Choose at least two groups: one for the rows and one for the columns.");
            var measure = d.measures().getFirst();
            var down = d.by().subList(0, d.by().size() - 1);
            var last = d.by().getLast();
            var cells = records.totals(type.key(), query(filters(span)), d.by(), List.of(measure));
            var heads = new LinkedHashMap<Object, String>();
            var across = sorted(records.totals(type.key(), query(filters(span)), List.of(last), List.of(measure)), List.of(last));
            if (across.size() > MOST_ACROSS) throw Problem.invalid(field(last.field()).title() + " has " + across.size() + " different values, which is too many for columns. Put it in the rows, or add a filter.");
            across.forEach(t -> heads.put(t.values().getFirst(), name(last, t.values().getFirst(), t.labels().getFirst())));
            var columns = new ArrayList<Column>();
            down.forEach(b -> columns.add(new Column(field(b.field()).title(), Kind.TEXT)));
            heads.values().forEach(h -> columns.add(column(measure, h)));
            columns.add(column(measure, "All"));
            var found = new HashMap<List<Object>, Map<Object, BigDecimal>>();
            for (var c : cells) found.computeIfAbsent(c.values().subList(0, down.size()), k -> new HashMap<>()).put(c.values().getLast(), c.amounts().getFirst());
            var rows = new ArrayList<Row>();
            for (var t : sorted(records.totals(type.key(), query(filters(span)), down, List.of(measure)), down)) {
                var values = new ArrayList<Object>();
                for (int i = 0; i < down.size(); i++) values.add(name(down.get(i), t.values().get(i), t.labels().get(i)));
                heads.keySet().forEach(h -> values.add(round(measure, found.getOrDefault(t.values(), Map.of()).get(h))));
                values.add(round(measure, t.amounts().getFirst()));
                rows.add(new Row(values, Look.NORMAL, 0, link(behind(down, t))));
            }
            var values = new ArrayList<Object>(java.util.Collections.nCopies(down.size(), null));
            values.set(0, "Total");
            across.forEach(t -> values.add(round(measure, t.amounts().getFirst())));
            values.add(round(measure, whole(span).getFirst()));
            if (!rows.isEmpty()) rows.add(new Row(values, Look.TOTAL, 0, null));
            return new Report.Result(columns, rows, cells.size() == Records.MOST_TOTALS ? TOO_MANY : title(measure) + ", for each " + field(last.field()).title().toLowerCase(Locale.ROOT) + ".", null);
        }
    }
}
