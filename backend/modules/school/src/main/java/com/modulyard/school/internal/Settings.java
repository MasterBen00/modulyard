package com.modulyard.school.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.HashMap;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this school works. */
@Component
class Settings {

    /**
     * @param applyOpen parents can apply for a place online; @param byLesson the register is taken in each lesson and not once a day; @param tellAbsent parents get an email when a child is missing without a word
     * @param showMarks families see marks that are published; @param showPlace report cards say which place in the class; @param autoCharge fees go on the bills by themselves; @param autoInvoice and become posted invoices
     * @param secondChild less for the second child of the same payer, in percent; @param thirdChild for the third and every other child
     */
    record Values(boolean applyOpen, String note, List<String> lessonDays, boolean byLesson, boolean tellAbsent, boolean showMarks, boolean showPlace, BigDecimal passPercent, int chargeDay, boolean autoCharge, boolean autoInvoice, BigDecimal secondChild, BigDecimal thirdChild, boolean texts) {}

    static final List<String> DAYS = java.util.Arrays.stream(DayOfWeek.values()).map(Enum::name).toList();
    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT apply_open, note, lesson_days, by_lesson, tell_absent, show_marks, show_place, pass_percent, charge_day, auto_charge, auto_invoice, second_child, third_child, texts FROM school.settings");
        if (r == null) return new Values(false, null, DAYS.subList(0, 5), false, true, true, false, BigDecimal.valueOf(40), 1, false, false, BigDecimal.ZERO, BigDecimal.ZERO, false);
        return new Values(r.get(0, Boolean.class), r.get(1, String.class), List.of(r.get(2, String.class).split(",")), r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, BigDecimal.class), r.get(8, Integer.class), r.get(9, Boolean.class), r.get(10, Boolean.class),
                r.get(11, BigDecimal.class), r.get(12, BigDecimal.class), r.get(13, Boolean.class));
    }

    private static boolean percent(BigDecimal n) { return n != null && n.signum() >= 0 && n.compareTo(BigDecimal.valueOf(100)) <= 0; }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.lessonDays() == null || v.lessonDays().isEmpty() || !DAYS.containsAll(v.lessonDays())) wrong.put("lessonDays", "Choose at least one day.");
        if (!percent(v.passPercent())) wrong.put("passPercent", "Use 0 to 100.");
        if (!percent(v.secondChild())) wrong.put("secondChild", "Use 0 to 100.");
        if (!percent(v.thirdChild())) wrong.put("thirdChild", "Use 0 to 100.");
        if (v.chargeDay() < 1 || v.chargeDay() > 28) wrong.put("chargeDay", "Use 1 to 28.");
        if (v.note() != null && v.note().length() > 5000) wrong.put("note", "Use up to 5,000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM school.settings");
        db.execute("INSERT INTO school.settings (company_id, apply_open, note, lesson_days, by_lesson, tell_absent, show_marks, show_place, pass_percent, charge_day, auto_charge, auto_invoice, second_child, third_child, texts) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Actor.current().requireCompany(),
                v.applyOpen(), v.note() == null || v.note().isBlank() ? null : v.note().strip(), String.join(",", DAYS.stream().filter(v.lessonDays()::contains).toList()), v.byLesson(), v.tellAbsent(), v.showMarks(), v.showPlace(), v.passPercent(), v.chargeDay(), v.autoCharge(), v.autoInvoice(), v.secondChild(), v.thirdChild(), v.texts());
    }
}
