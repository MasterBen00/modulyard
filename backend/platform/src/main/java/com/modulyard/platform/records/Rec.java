package com.modulyard.platform.records;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One stored record.
 *
 * @param values field name to value; custom fields use "custom." plus their key; lines are lists of maps
 * @param labels readable text for links, by field name
 */
public record Rec(UUID id, int version, boolean archived, Map<String, Object> values, Map<String, String> labels) {

    public Object get(String field) { return values.get(field); }
    /** Whether a choice or text has this value. */
    public boolean is(String field, String value) {
        return value.equals(get(field));
    }

    public String text(String field) { return (String) values.get(field); }
    public UUID link(String field) { return (UUID) values.get(field); }
    public BigDecimal number(String field) { return (BigDecimal) values.get(field); }
    public LocalDate date(String field) { return (LocalDate) values.get(field); }
    public boolean yes(String field) { return Boolean.TRUE.equals(values.get(field)); }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> lines(String field) {
        return (List<Map<String, Object>>) values.getOrDefault(field, List.of());
    }
}
