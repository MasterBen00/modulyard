package com.modulyard.hotel.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this hotel works. */
@Component
class Settings {

    /**
     * @param comes from when rooms are ready; @param weekend the nights with the weekend price; @param taxEach the tax of the town for one adult and night, or null; @param taxNights after so many nights there is no more tax
     * @param inspect a cleaned room needs a second look before a guest gets it; @param keepCards registration cards are removed so many days after the guest left; @param remindDays before arrival, 0 for never
     */
    record Values(boolean online, String note, String terms, String houseRules, String comes, String leaves, int windowDays, int mostRooms, List<String> weekend, String taxName, BigDecimal taxEach, Integer taxNights, boolean taxChildren, boolean inspect, boolean autoClose, boolean register, int keepCards, int remindDays, boolean texts) {
        Set<DayOfWeek> weekendDays() { return weekend.stream().map(DayOfWeek::valueOf).collect(Collectors.toSet()); }
    }

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT online, note, terms, house_rules, comes, leaves, window_days, most_rooms, weekend, tax_name, tax_each, tax_nights, tax_children, inspect, auto_close, register, keep_cards, remind_days, texts FROM hotel.settings");
        if (r == null) return new Values(false, null, null, null, "15:00", "11:00", 365, 5, List.of("FRIDAY", "SATURDAY"), "City tax", null, null, false, false, true, true, 365, 2, false);
        var weekend = r.get(8, String.class);
        return new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, Integer.class), r.get(7, Integer.class), weekend.isEmpty() ? List.of() : List.of(weekend.split(",")), r.get(9, String.class), r.get(10, BigDecimal.class), r.get(11, Integer.class),
                r.get(12, Boolean.class), r.get(13, Boolean.class), r.get(14, Boolean.class), r.get(15, Boolean.class), r.get(16, Integer.class), r.get(17, Integer.class), r.get(18, Boolean.class));
    }

    static boolean isTime(String text) { return text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]"); }
    private static String text(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (!isTime(v.comes())) wrong.put("comes", "Enter a time such as 15:00.");
        if (!isTime(v.leaves())) wrong.put("leaves", "Enter a time such as 11:00.");
        if (v.windowDays() < 1 || v.windowDays() > 1000) wrong.put("windowDays", "Use 1 to 1,000.");
        if (v.mostRooms() < 1 || v.mostRooms() > 100) wrong.put("mostRooms", "Use 1 to 100.");
        var days = java.util.Arrays.stream(DayOfWeek.values()).map(Enum::name).toList();
        if (v.weekend() == null || !days.containsAll(v.weekend())) wrong.put("weekend", "Choose days of the week.");
        if (v.taxEach() != null && v.taxEach().signum() <= 0) wrong.put("taxEach", "Enter an amount above zero, or leave it empty.");
        if (v.taxNights() != null && (v.taxNights() < 1 || v.taxNights() > 365)) wrong.put("taxNights", "Use 1 to 365, or leave it empty.");
        if (text(v.taxName()) == null || v.taxName().length() > 100) wrong.put("taxName", "Give the tax a name.");
        if (v.keepCards() < 1 || v.keepCards() > 3650) wrong.put("keepCards", "Use 1 to 3,650.");
        if (v.remindDays() < 0 || v.remindDays() > 30) wrong.put("remindDays", "Use 0 to 30.");
        if (v.note() != null && v.note().length() > 2000) wrong.put("note", "Use up to 2,000 characters.");
        if (v.terms() != null && v.terms().length() > 50_000) wrong.put("terms", "Use up to 50,000 characters.");
        if (v.houseRules() != null && v.houseRules().length() > 5000) wrong.put("houseRules", "Use up to 5,000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM hotel.settings");
        db.execute("""
                INSERT INTO hotel.settings (company_id, online, note, terms, house_rules, comes, leaves, window_days, most_rooms, weekend, tax_name, tax_each, tax_nights, tax_children, inspect, auto_close, register, keep_cards, remind_days, texts)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::numeric, ?::int, ?, ?, ?, ?, ?, ?, ?)""", Actor.current().requireCompany(), v.online(), text(v.note()), text(v.terms()), text(v.houseRules()), v.comes(), v.leaves(), v.windowDays(), v.mostRooms(), String.join(",", new java.util.LinkedHashSet<>(v.weekend())),
                text(v.taxName()), v.taxEach(), v.taxNights(), v.taxChildren(), v.inspect(), v.autoClose(), v.register(), v.keepCards(), v.remindDays(), v.texts());
    }
}
