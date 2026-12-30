package com.modulyard.laundry.internal;

import static com.modulyard.laundry.internal.LaundryStore.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class LaundrySettings {

    record Values(List<Integer> days, List<LocalDate> closed, int piecesADay, int leadDays, BigDecimal expressPercent, List<String> steps,
                  boolean bookingOpen, int reminderDays, String storageText, boolean texts) {
        boolean open(LocalDate day) { return days.contains(day.getDayOfWeek().getValue()) && !closed.contains(day); }
    }
    static final Values USUAL = new Values(List.of(1, 2, 3, 4, 5, 6), List.of(), 100, 2, BigDecimal.valueOf(50), List.of("Sorted", "Washed", "Dried", "Ironed", "Checked", "Packed"), false, 7, null, false);

    private final DSLContext db;
    private final LaundryStore store;

    LaundrySettings(DSLContext db, LaundryStore store) {
        this.db = db;
        this.store = store;
    }

    Values get() {
        var r = db.fetchOne("SELECT days, closed, pieces_a_day, lead_days, express_percent, steps, booking_open, reminder_days, storage_text, texts FROM laundry.settings");
        return r == null ? USUAL : new Values(List.of(r.get(0, Integer[].class)), List.of(r.get(1, LocalDate[].class)), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, BigDecimal.class),
                List.of(r.get(5, String[].class)), r.get(6, Boolean.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, Boolean.class));
    }

    void ensure() { db.execute("INSERT INTO laundry.settings (company_id) VALUES (?::uuid) ON CONFLICT DO NOTHING", company()); }

    void save(Values v) {
        var errors = new HashMap<String, String>();
        if (v.days() == null || v.days().isEmpty() || v.days().stream().anyMatch(d -> d == null || d < 1 || d > 7)) errors.put("days", "Choose at least one open day.");
        if (v.closed() == null || v.closed().size() > 366 || v.closed().stream().anyMatch(java.util.Objects::isNull)) errors.put("closed", "Enter up to 366 dates.");
        if (v.piecesADay() < 1 || v.piecesADay() > 10000) errors.put("piecesADay", "Enter 1 to 10000.");
        if (v.leadDays() < 0 || v.leadDays() > 30) errors.put("leadDays", "Enter 0 to 30.");
        if (v.expressPercent() == null || v.expressPercent().signum() < 0 || v.expressPercent().compareTo(BigDecimal.valueOf(1000)) > 0 || v.expressPercent().stripTrailingZeros().scale() > 2) errors.put("expressPercent", "Enter 0 to 1000 with up to two decimal places.");
        if (v.steps() == null || v.steps().isEmpty() || v.steps().size() > 16 || v.steps().stream().anyMatch(s -> s == null || s.isBlank() || s.strip().length() > 40))
            errors.put("steps", "Enter 1 to 16 steps with up to 40 characters each.");
        else if (v.steps().stream().map(s -> s.strip().toLowerCase(Locale.ROOT)).distinct().count() != v.steps().size()) errors.put("steps", "Give each step a different name.");
        if (v.reminderDays() < 1 || v.reminderDays() > 180) errors.put("reminderDays", "Enter 1 to 180 days.");
        if (!errors.isEmpty()) throw Problem.invalidFields(errors);

        store.gate();
        ensure();
        db.execute("UPDATE laundry.settings SET days = ?::int[], closed = ?::date[], pieces_a_day = ?, lead_days = ?, express_percent = ?, steps = ?::text[], booking_open = ?, reminder_days = ?, storage_text = ?, texts = ?",
                v.days().stream().distinct().sorted().toArray(Integer[]::new), v.closed().stream().distinct().sorted().toArray(LocalDate[]::new), v.piecesADay(), v.leadDays(), v.expressPercent(),
                v.steps().stream().map(String::strip).toArray(String[]::new), v.bookingOpen(), v.reminderDays(), optional("storageText", v.storageText(), 1000), v.texts());
    }

    UUID bookingKey() {
        var row = db.fetchOne("SELECT booking_key FROM laundry.settings WHERE booking_open");
        return row == null ? null : row.get(0, UUID.class);
    }

    UUID walkIn() {
        ensure();
        var old = db.fetchSingle("SELECT walk_in_id FROM laundry.settings FOR UPDATE").get(0, UUID.class);
        if (old != null) return store.customer(old);
        var made = store.make(Contacts.CONTACT, "name", "Laundry walk-in", "kind", "PERSON", "customer", true);
        db.execute("UPDATE laundry.settings SET walk_in_id = ?::uuid", made);
        return made;
    }
}
