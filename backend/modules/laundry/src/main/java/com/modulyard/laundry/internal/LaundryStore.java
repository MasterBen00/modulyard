package com.modulyard.laundry.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class LaundryStore {

    record Made(UUID id) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    LaundryStore(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    static UUID company() { return Actor.current().requireCompany(); }
    LocalDate today() { return companies.get().today(); }
    Company companyDetails() { return companies.get(); }

    // Capacity, machine occupancy and multi-order work share a stable lock order.
    void gate() { db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "laundry:" + company()); }

    UUID make(String type, Object... fields) { return Actor.withModuleRights(() -> records.getObject().make(type, with(fields))); }
    Rec lock(String type, UUID id) {
        if (id == null) throw Problem.notFound();
        var r = records.getObject().lock(type, id);
        if (r.archived()) throw Problem.notFound();
        return r;
    }
    Rec get(String type, UUID id) {
        if (id == null) throw Problem.notFound();
        var r = records.getObject().get(type, id);
        if (r.archived()) throw Problem.notFound();
        return r;
    }
    void set(String type, UUID id, String action, Object... fields) { records.getObject().set(type, id, with(fields), action); }

    UUID request(String type, UUID key) {
        if (key == null) throw Problem.invalidField("requestId", "Refresh the page and try again.");
        var r = db.fetchOne("SELECT id FROM " + type + " WHERE request_id = ?::uuid", key);
        return r == null ? null : r.get(0, UUID.class);
    }
    void remember(String type, UUID id, UUID key) {
        db.execute("UPDATE " + type + " SET request_id = ?::uuid WHERE id = ?::uuid", key, id);
    }

    UUID customer(UUID id) {
        if (id == null || db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL AND customer AND NOT blocked LIMIT 1", id) == null)
            throw Problem.invalidField("contactId", "Choose a customer who can place orders.");
        return id;
    }

    BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    BigDecimal money(String field, BigDecimal amount, boolean positive) {
        if (amount == null || amount.signum() < (positive ? 1 : 0) || amount.compareTo(new BigDecimal("1000000000")) > 0 || round(amount).compareTo(amount) != 0)
            throw Problem.invalidField(field, positive ? "Enter a positive amount in the company currency." : "Enter a valid amount in the company currency.");
        return round(amount);
    }

    static BigDecimal quantity(String field, BigDecimal value, int scale, boolean positive) {
        if (value == null || value.signum() < (positive ? 1 : 0) || value.compareTo(BigDecimal.valueOf(10000)) > 0 || value.stripTrailingZeros().scale() > scale)
            throw Problem.invalidField(field, scale == 0 ? "Enter a whole number in range." : "Enter a quantity with up to three decimal places.");
        return value;
    }

    static String optional(String field, String value, int limit) {
        if (value == null || value.isBlank()) return null;
        var text = value.strip();
        if (text.length() > limit) throw Problem.invalidField(field, "Use at most " + limit + " characters.");
        return text;
    }
    static String required(String field, String value, int limit) {
        var text = optional(field, value, limit);
        if (text == null) throw Problem.invalidField(field, "Fill in this field.");
        return text;
    }
    static Map<String, Object> with(Object... fields) {
        var values = new LinkedHashMap<String, Object>();
        for (int i = 0; i < fields.length; i += 2) values.put((String) fields[i], fields[i + 1]);
        return values;
    }
}
