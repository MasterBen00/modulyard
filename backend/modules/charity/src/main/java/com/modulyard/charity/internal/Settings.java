package com.modulyard.charity.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this charity asks for gifts, thanks for them and helps. */
@Component
class Settings {

    /** @param howToPay for people who pay with their bank; @param amounts offered when an appeal has none of its own; @param accountId where gifts from saved cards arrive; @param callFrom gifts from this amount on wait for a personal thank you;
     *  @param taxPercent what the tax office adds to a gift, or null where it does not; @param twoPeople nobody agrees to help they wrote down themselves; @param somebodyId the contact for gifts without a name */
    record Values(boolean pageOpen, String note, String howToPay, List<Integer> amounts, UUID accountId, String thanks, BigDecimal callFrom, boolean remind, BigDecimal taxPercent, String taxText, boolean twoPeople, boolean helpOpen, boolean volunteersOpen, UUID somebodyId) {}

    static final Values USUAL = new Values(false, null, null, List.of(10, 25, 50, 100), null, null, null, true, null, null, true, false, false, null);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }

    Values get() {
        var r = db.fetchOne("SELECT page_open, note, how_to_pay, amounts, account_id, thanks, call_from, remind, tax_percent, tax_text, two_people, help_open, volunteers_open, somebody_id FROM charity.settings");
        return r == null ? USUAL : new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, String.class), List.of(r.get(3, Integer[].class)), r.get(4, UUID.class), r.get(5, String.class), r.get(6, BigDecimal.class), r.get(7, Boolean.class), r.get(8, BigDecimal.class), r.get(9, String.class),
                r.get(10, Boolean.class), r.get(11, Boolean.class), r.get(12, Boolean.class), r.get(13, UUID.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        var amounts = v.amounts() == null ? List.<Integer>of() : v.amounts();
        if (amounts.size() > 6 || amounts.stream().anyMatch(a -> a == null || a < 1 || a > 100_000_000)) wrong.put("amounts", "Use up to six whole amounts, with a comma between them.");
        if (v.callFrom() != null && v.callFrom().signum() <= 0) wrong.put("callFrom", "Enter an amount above zero, or leave it empty.");
        if (v.taxPercent() != null && (v.taxPercent().signum() <= 0 || v.taxPercent().compareTo(new BigDecimal(100)) > 0)) wrong.put("taxPercent", "Use a number up to 100, or leave it empty.");
        if (v.taxPercent() != null && blank(v.taxText()) == null) wrong.put("taxText", "Write what givers have to agree to.");
        if (v.accountId() != null && db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND archived_at IS NULL LIMIT 1", v.accountId()) == null) wrong.put("accountId", "Choose a bank account.");
        for (var text : Map.of("note", or(v.note()), "howToPay", or(v.howToPay()), "thanks", or(v.thanks()), "taxText", or(v.taxText())).entrySet()) if (text.getValue().length() > 4000) wrong.put(text.getKey(), "Use at most 4000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM charity.settings");
        db.execute("INSERT INTO charity.settings (company_id, page_open, note, how_to_pay, amounts, account_id, thanks, call_from, remind, tax_percent, tax_text, two_people, help_open, volunteers_open, somebody_id) VALUES (?::uuid, ?, ?, ?, ?::int[], ?::uuid, ?, ?::numeric, ?, ?::numeric, ?, ?, ?, ?, ?::uuid)",
                Actor.current().requireCompany(), v.pageOpen(), blank(v.note()), blank(v.howToPay()), amounts.stream().sorted().distinct().toArray(Integer[]::new), v.accountId(), blank(v.thanks()), v.callFrom(), v.remind(), v.taxPercent(), blank(v.taxText()), v.twoPeople(), v.helpOpen(), v.volunteersOpen(), v.somebodyId());
    }
    private static String or(String text) { return text == null ? "" : text; }
    void somebody(UUID contact) {
        var v = get();
        save(new Values(v.pageOpen(), v.note(), v.howToPay(), v.amounts(), v.accountId(), v.thanks(), v.callFrom(), v.remind(), v.taxPercent(), v.taxText(), v.twoPeople(), v.helpOpen(), v.volunteersOpen(), contact));
    }
}
