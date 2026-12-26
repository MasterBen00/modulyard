package com.modulyard.platform.reports;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * One report. Provide it as a Spring bean.
 *
 * @param key module and name, such as "accounting.trial_balance"
 * @param questions what to ask first. A date called "from" starts at the financial year, and "to" or "on" is today
 */
public record Report(String key, String title, String about, String permission, List<Field> questions, Function<Answers, Result> make) {

    public record Answers(Map<String, Object> values) {
        public LocalDate date(String name) { return (LocalDate) values.get(name); }
        public UUID link(String name) { return (UUID) values.get(name); }
        public String text(String name) { return (String) values.get(name); }
        public boolean yes(String name) { return Boolean.TRUE.equals(values.get(name)); }
    }

    public record Column(String title, Kind kind) {}
    public enum Look { NORMAL, HEADING, TOTAL }

    /**
     * @param indent how far the first column is moved in, 0 or more
     * @param link where the row's figures come from: "/r/type/id" or "/reports/key?..." , or null
     */
    public record Row(List<Object> values, Look look, int indent, String link) {}

    /** @param note a sentence under the title, or null; @param problem something is wrong with the figures, or null */
    public record Result(List<Column> columns, List<Row> rows, String note, String problem) {}

    /** Collects rows. Money left as null stays empty. */
    public static final class Sheet {
        private final List<Column> columns;
        private final List<Row> rows = new ArrayList<>();
        private String note;
        private String problem;

        private Sheet(Column... columns) { this.columns = List.of(columns); }

        public Sheet row(int indent, String link, Object... values) { rows.add(new Row(Arrays.asList(values), Look.NORMAL, indent, link)); return this; }
        public Sheet heading(String text) { rows.add(new Row(List.of(text), Look.HEADING, 0, null)); return this; }
        public Sheet total(Object... values) { rows.add(new Row(Arrays.asList(values), Look.TOTAL, 0, null)); return this; }
        public Sheet note(String text) { this.note = text; return this; }
        public Sheet problem(String text) { this.problem = text; return this; }
        public Result done() { return new Result(columns, rows, note, problem); }
    }

    public static Sheet sheet(Column... columns) { return new Sheet(columns); }
    public static Column text(String title) { return new Column(title, Kind.TEXT); }
    public static Column money(String title) { return new Column(title, Kind.MONEY); }
    public static Column number(String title) { return new Column(title, Kind.DECIMAL); }
    public static Column date(String title) { return new Column(title, Kind.DATE); }

    public static BigDecimal sum(BigDecimal a, BigDecimal b) { return a == null ? b : b == null ? a : a.add(b); }
}
