package com.modulyard.property.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Every reason why somebody has to pay, one row each. Nothing is changed afterwards: a correction is a row too. */
@Component
class Charges {

    /** One part of the calculation, such as "120 kWh at 5.26". */
    record Step(String text, BigDecimal amount) {}
    /** @param tax a tax group, or null; amounts include the tax */
    record New(UUID property, UUID unit, UUID lease, UUID contact, String kind, String text, LocalDate from, LocalDate to, BigDecimal amount, List<Step> steps, String reason, UUID tax, UUID reading, UUID cost, boolean correction) {}

    private final DSLContext db;
    private final JsonMapper json;

    Charges(DSLContext db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    UUID add(New c) {
        return db.fetchSingle("""
                INSERT INTO property.charge (company_id, property_id, unit_id, lease_id, contact_id, kind, text, from_date, to_date, amount, steps, reason, tax_group_id, reading_id, cost_id, correction, made_by)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::date, ?::date, ?, ?::jsonb, ?, ?::uuid, ?::uuid, ?::uuid, ?, ?::uuid) RETURNING id""",
                Actor.current().requireCompany(), c.property(), c.unit(), c.lease(), c.contact(), c.kind(), c.text(), c.from(), c.to(), c.amount(), json.writeValueAsString(c.steps()), c.reason(), c.tax(), c.reading(), c.cost(), c.correction(), Actor.current().userId()).get(0, UUID.class);
    }

    /** Takes a charge back with a second row. When the first is on an invoice already, the next one corrects it. */
    void undo(UUID charge, String reason) {
        int done = db.execute("""
                INSERT INTO property.charge (company_id, property_id, unit_id, lease_id, contact_id, kind, text, from_date, to_date, amount, reason, tax_group_id, reading_id, cost_id, undoes_id, made_by)
                SELECT company_id, property_id, unit_id, lease_id, contact_id, kind, text, from_date, to_date, -amount, ?, tax_group_id, reading_id, cost_id, id, ?::uuid FROM property.charge WHERE id = ?::uuid AND undoes_id IS NULL
                ON CONFLICT (company_id, undoes_id) DO NOTHING""", reason, Actor.current().userId(), charge);
        if (done == 0) throw Problem.conflict("This was taken back already.");
    }
}
