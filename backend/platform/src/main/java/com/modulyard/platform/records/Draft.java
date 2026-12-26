package com.modulyard.platform.records;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A record about to be saved. Rules can read it, fill in read-only fields, and report problems by field. */
public final class Draft {

    private final Rec before;
    private final Map<String, Object> values;
    private final Map<String, String> problems = new LinkedHashMap<>();

    public Draft(Rec before, Map<String, Object> values) {
        this.before = before;
        this.values = values;
    }

    /** The stored version, or null for a new record. */
    public Rec before() { return before; }
    public boolean isNew() { return before == null; }
    public Map<String, Object> values() { return values; }
    public Map<String, String> problems() { return problems; }

    public Object get(String field) { return values.get(field); }
    public String text(String field) { return (String) values.get(field); }
    public UUID link(String field) { return (UUID) values.get(field); }
    public BigDecimal number(String field) { return (BigDecimal) values.get(field); }
    public LocalDate date(String field) { return (LocalDate) values.get(field); }
    public boolean yes(String field) { return Boolean.TRUE.equals(values.get(field)); }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> lines(String field) {
        return (List<Map<String, Object>>) values.getOrDefault(field, List.of());
    }

    public void set(String field, Object value) { values.put(field, value); }

    public void setIfEmpty(String field, Object value) {
        if (values.get(field) == null) values.put(field, value);
    }

    public void problem(String field, String message) { problems.putIfAbsent(field, message); }
}
