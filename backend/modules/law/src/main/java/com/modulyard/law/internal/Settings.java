package com.modulyard.law.internal;

import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Component;

@Component
class Settings {
    record Values(int step, BigDecimal hourly, List<Integer> workDays, List<LocalDate> holidays) {}
    record Rate(BigDecimal hourly, UUID personId, UUID matterId, String field) {}
    record Goal(UUID personId, int weeklyMinutes) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Access access;
    Settings(DSLContext db, Company.Current companies, Access access) { this.db = db; this.companies = companies; this.access = access; }

    Values get() {
        var row = db.fetchOne("SELECT step, hourly, work_days, holidays FROM law.settings");
        return row == null ? new Values(6, BigDecimal.ZERO, List.of(1, 2, 3, 4, 5), List.of())
                : new Values(row.get(0, Integer.class), row.get(1, BigDecimal.class), Arrays.asList(row.get(2, Integer[].class)), Arrays.asList(row.get(3, LocalDate[].class)));
    }

    void save(Values form) {
        Actor.current().require(SETTINGS);
        if (form.step() < 1 || form.step() > 60) throw Problem.invalidField("step", "Enter a number from 1 to 60.");
        var hourly = money("hourly", form.hourly(), true);
        if (form.workDays() == null || form.workDays().isEmpty() || form.workDays().stream().anyMatch(d -> d == null || d < 1 || d > 7)) throw Problem.invalidField("workDays", "Choose working days from Monday to Sunday.");
        if (form.holidays() != null && (form.holidays().size() > 1000 || form.holidays().stream().anyMatch(d -> d == null))) throw Problem.invalidField("holidays", "Enter up to 1,000 holiday dates.");
        db.execute("""
                INSERT INTO law.settings VALUES (platform.current_company(), ?, ?, ?::int[], ?::date[])
                ON CONFLICT (company_id) DO UPDATE SET step = excluded.step, hourly = excluded.hourly, work_days = excluded.work_days, holidays = excluded.holidays
                """, form.step(), hourly, form.workDays().stream().distinct().toArray(Integer[]::new),
                form.holidays() == null ? new LocalDate[0] : form.holidays().stream().distinct().toArray(LocalDate[]::new));
    }

    List<Map<String, Object>> rates() { return db.fetch("SELECT id, hourly, person_id AS \"personId\", matter_id AS \"matterId\", field FROM law.rate ORDER BY field, id").map(Rows::plain); }
    List<Map<String, Object>> goals() { return db.fetch("SELECT person_id AS \"personId\", weekly_minutes AS \"weeklyMinutes\" FROM law.goal ORDER BY person_id").map(Rows::plain); }

    void rate(Rate form) {
        Actor.current().require(SETTINGS);
        var field = Access.text("field", form.field(), 100, false);
        int choices = (field == null ? 0 : 1) + (form.personId() == null ? 0 : 1) + (form.matterId() == null ? 0 : 1);
        if (choices != 1) throw Problem.invalidField("field", "Choose a person, a matter or a field of law.");
        if (form.personId() != null) access.member(form.personId(), "personId");
        if (form.matterId() != null) access.matter(form.matterId(), SETTINGS, true);
        db.execute("""
                INSERT INTO law.rate (company_id, person_id, matter_id, field, hourly)
                VALUES (platform.current_company(), ?::uuid, ?::uuid, lower(?), ?)
                ON CONFLICT (company_id, person_id, matter_id, field) DO UPDATE SET hourly = excluded.hourly
                """, form.personId(), form.matterId(), field, money("hourly", form.hourly(), true));
    }

    void goal(Goal form) {
        Actor.current().require(SETTINGS);
        var who = access.member(form.personId(), "personId");
        if (form.weeklyMinutes() < 0 || form.weeklyMinutes() > 10080) throw Problem.invalidField("weeklyMinutes", "Enter minutes from 0 to 10,080.");
        db.execute("INSERT INTO law.goal VALUES (platform.current_company(), ?::uuid, ?) ON CONFLICT (company_id, person_id) DO UPDATE SET weekly_minutes = excluded.weekly_minutes", who, form.weeklyMinutes());
    }

    BigDecimal rate(Record matter, UUID person) {
        var row = db.fetchOne("""
                SELECT hourly FROM law.rate WHERE matter_id = ?::uuid OR person_id = ?::uuid OR field = lower(?)
                ORDER BY matter_id IS NOT NULL DESC, person_id IS NOT NULL DESC LIMIT 1
                """, matter.get("id"), person, matter.get("field"));
        return row == null ? get().hourly() : row.get(0, BigDecimal.class);
    }

    BigDecimal money(String field, BigDecimal value, boolean zero) {
        if (value == null || value.signum() < 0 || !zero && value.signum() == 0 || value.compareTo(new BigDecimal("1000000000000")) >= 0)
            throw Problem.invalidField(field, zero ? "Enter an amount from zero up to one trillion." : "Enter an amount above zero and below one trillion.");
        if (round(value).compareTo(value) != 0) throw Problem.invalidField(field, "Use the decimal places of your currency.");
        return round(value);
    }

    BigDecimal round(BigDecimal value) { return value.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
}
