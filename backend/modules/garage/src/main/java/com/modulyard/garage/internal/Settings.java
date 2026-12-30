package com.modulyard.garage.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this workshop plans, reminds and measures. */
@Component
class Settings {

    /** @param days open days, 1 is Monday; @param closed single days off; @param leadHours people book at least this long ahead; @param onlineADay cars booked online for one day, or null for as many as fit; @param leastMinutes the shortest time on a lift; @param offerCar people may ask for a courtesy car;
     *  @param dueDays a mail goes out so many days ahead; @param laterMonths when we ask again about work that was put off; @param tyreRed millimetres, below which tyres must go; @param carTerms signed with a courtesy car */
    record Values(boolean pageOpen, String note, LocalTime opens, LocalTime closes, List<Integer> days, List<LocalDate> closed, int leadHours, int aheadDays, Integer onlineADay, int leastMinutes, boolean offerCar, boolean dueMail, int dueDays, int laterMonths, BigDecimal tyreRed, BigDecimal tyreAmber, String carTerms) {}

    static final Values USUAL = new Values(false, null, LocalTime.of(8, 0), LocalTime.of(17, 0), List.of(1, 2, 3, 4, 5), List.of(), 24, 60, null, 60, false, false, 30, 3, new BigDecimal("1.6"), new BigDecimal(3), null);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }

    Values get() {
        var r = db.fetchOne("SELECT page_open, note, opens, closes, days, closed, lead_hours, ahead_days, online_a_day, least_minutes, offer_car, due_mail, due_days, later_months, tyre_red, tyre_amber, car_terms FROM garage.settings");
        return r == null ? USUAL : new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, LocalTime.class), r.get(3, LocalTime.class), List.of(r.get(4, Integer[].class)), List.of(r.get(5, LocalDate[].class)), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, Integer.class),
                r.get(10, Boolean.class), r.get(11, Boolean.class), r.get(12, Integer.class), r.get(13, Integer.class), r.get(14, BigDecimal.class), r.get(15, BigDecimal.class), r.get(16, String.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.opens() == null) wrong.put("opens", "Choose a time.");
        if (v.closes() == null || v.opens() != null && !v.closes().isAfter(v.opens())) wrong.put("closes", "Choose a time after you open.");
        if (v.days() == null || v.days().isEmpty() || v.days().stream().anyMatch(d -> d == null || d < 1 || d > 7)) wrong.put("days", "Choose at least one day.");
        if (v.closed() != null && v.closed().size() > 400) wrong.put("closed", "Use at most 400 days.");
        if (v.leadHours() < 0 || v.leadHours() > 720) wrong.put("leadHours", "Use 0 to 720.");
        if (v.aheadDays() < 1 || v.aheadDays() > 365) wrong.put("aheadDays", "Use 1 to 365.");
        if (v.onlineADay() != null && v.onlineADay() < 1) wrong.put("onlineADay", "Use 1 or more, or leave it empty.");
        if (v.leastMinutes() < 15 || v.leastMinutes() > 480) wrong.put("leastMinutes", "Use 15 to 480.");
        if (v.dueDays() < 1 || v.dueDays() > 180) wrong.put("dueDays", "Use 1 to 180.");
        if (v.laterMonths() < 1 || v.laterMonths() > 36) wrong.put("laterMonths", "Use 1 to 36.");
        if (v.tyreRed() == null || v.tyreRed().signum() < 0) wrong.put("tyreRed", "Use 0 or more.");
        if (v.tyreAmber() == null || v.tyreRed() != null && v.tyreAmber().compareTo(v.tyreRed()) < 0) wrong.put("tyreAmber", "Use at least the lowest depth.");
        if (v.note() != null && v.note().length() > 4000) wrong.put("note", "Use at most 4000 characters.");
        if (v.carTerms() != null && v.carTerms().length() > 10_000) wrong.put("carTerms", "Use at most 10000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM garage.settings");
        db.execute("INSERT INTO garage.settings (company_id, page_open, note, opens, closes, days, closed, lead_hours, ahead_days, online_a_day, least_minutes, offer_car, due_mail, due_days, later_months, tyre_red, tyre_amber, car_terms) VALUES (?::uuid, ?, ?, ?::time, ?::time, ?::int[], ?::date[], ?, ?, ?::int, ?, ?, ?, ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), v.pageOpen(), blank(v.note()), v.opens(), v.closes(), v.days().stream().sorted().distinct().toArray(Integer[]::new), (v.closed() == null ? List.<LocalDate>of() : v.closed()).stream().sorted().distinct().toArray(LocalDate[]::new), v.leadHours(), v.aheadDays(), v.onlineADay(), v.leastMinutes(), v.offerCar(), v.dueMail(), v.dueDays(), v.laterMonths(), v.tyreRed(), v.tyreAmber(), blank(v.carTerms()));
    }
}
