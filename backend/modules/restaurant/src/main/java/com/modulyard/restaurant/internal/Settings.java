package com.modulyard.restaurant.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.HashMap;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this restaurant works. Without a saved row the usual values count. */
@Component
class Settings {

    /**
     * @param mostOnline larger parties have to call; @param noticeMinutes how long before the time guests can still book
     * @param lateMinutes after this a party that did not come is shown as late; @param depositFrom from so many people a deposit is asked, or null for never
     * @param cancelHours cancelling later than this counts as late
     */
    record Values(boolean online, boolean menuOnline, String note, int mostOnline, int noticeMinutes, int windowDays, int lateMinutes, Integer depositFrom, BigDecimal depositEach, int cancelHours, boolean remind, boolean askFeedback, boolean texts) {}

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT online, menu_online, note, most_online, notice_minutes, window_days, late_minutes, deposit_from, deposit_each, cancel_hours, remind, ask_feedback, texts FROM restaurant.settings");
        return r == null ? new Values(false, false, null, 8, 60, 60, 15, null, null, 24, true, true, false)
                : new Values(r.get(0, Boolean.class), r.get(1, Boolean.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, BigDecimal.class), r.get(9, Integer.class), r.get(10, Boolean.class), r.get(11, Boolean.class), r.get(12, Boolean.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.mostOnline() < 1 || v.mostOnline() > 1000) wrong.put("mostOnline", "Use 1 to 1,000.");
        if (v.noticeMinutes() < 0 || v.noticeMinutes() > 43200) wrong.put("noticeMinutes", "Use 0 to 43,200, which is 30 days.");
        if (v.windowDays() < 1 || v.windowDays() > 730) wrong.put("windowDays", "Use 1 to 730.");
        if (v.lateMinutes() < 5 || v.lateMinutes() > 240) wrong.put("lateMinutes", "Use 5 to 240.");
        if (v.cancelHours() < 0 || v.cancelHours() > 720) wrong.put("cancelHours", "Use 0 to 720.");
        if (v.depositFrom() != null && (v.depositFrom() < 1 || v.depositFrom() > 1000)) wrong.put("depositFrom", "Use 1 to 1,000.");
        if (v.depositFrom() != null && (v.depositEach() == null || v.depositEach().signum() <= 0)) wrong.put("depositEach", "Enter an amount above zero.");
        if (v.note() != null && v.note().length() > 2000) wrong.put("note", "Use up to 2,000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("""
                INSERT INTO restaurant.settings (company_id, online, menu_online, note, most_online, notice_minutes, window_days, late_minutes, deposit_from, deposit_each, cancel_hours, remind, ask_feedback, texts) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?::int, ?::numeric, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET online = excluded.online, menu_online = excluded.menu_online, note = excluded.note, most_online = excluded.most_online, notice_minutes = excluded.notice_minutes, window_days = excluded.window_days, late_minutes = excluded.late_minutes,
                    deposit_from = excluded.deposit_from, deposit_each = excluded.deposit_each, cancel_hours = excluded.cancel_hours, remind = excluded.remind, ask_feedback = excluded.ask_feedback, texts = excluded.texts""",
                Actor.current().requireCompany(), v.online(), v.menuOnline(), v.note() == null || v.note().isBlank() ? null : v.note().strip(), v.mostOnline(), v.noticeMinutes(), v.windowDays(), v.lateMinutes(), v.depositFrom(), v.depositFrom() == null ? null : v.depositEach(), v.cancelHours(), v.remind(), v.askFeedback(), v.texts());
    }
}
