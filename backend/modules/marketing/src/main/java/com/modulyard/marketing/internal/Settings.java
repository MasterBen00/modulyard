package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class Settings {

    static final String TIME = "([01][0-9]|2[0-3]):[0-5][0-9]";

    /**
     * @param postalAddress written under every campaign mail; without it nothing is sent
     * @param perHour the most campaign mails in an hour, for the whole company
     * @param quietFrom no campaign mail leaves from this time until quietTo, in the company's time zone; or null
     * @param bouncePercent a campaign pauses when more than this part of its mail comes back
     * @param perPerson the most campaign mails one person gets in seven days, or null for no limit
     * @param credit which campaign an invoice belongs to when the customer used several: LAST, FIRST, EVEN or NEWER; null keeps LAST
     * @param creditDays how long before the invoice a link or form still counts; 0 means 30
     * @param approval whether another person has to approve each campaign before it starts
     */
    record All(String fromName, String replyTo, String postalAddress, int perHour, String quietFrom, String quietTo, int bouncePercent, Integer perPerson, boolean approval, String credit, int creditDays) {}

    private final DSLContext db;
    private final History history;
    private final Company.Current companies;

    Settings(DSLContext db, History history, Company.Current companies) {
        this.db = db;
        this.history = history;
        this.companies = companies;
    }

    All get() {
        var found = db.resultQuery("SELECT from_name, reply_to, postal_address, per_hour, quiet_from, quiet_to, bounce_percent, per_person, approval, credit, credit_days FROM marketing.settings")
                .fetchOne(r -> new All(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, String.class), r.get(5, String.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, Boolean.class), r.get(9, String.class), r.get(10, Integer.class)));
        return found != null ? found : new All(null, null, null, 500, null, null, 10, null, false, "LAST", 30);
    }

    void save(All s) {
        var problems = new LinkedHashMap<String, String>();
        String from = Texts.line(s.fromName()), reply = Texts.line(s.replyTo()), address = Texts.lines(s.postalAddress()), quietFrom = Texts.line(s.quietFrom()), quietTo = Texts.line(s.quietTo());
        if (from != null && (from.length() > 100 || from.matches(".*[<>\"@].*"))) problems.put("fromName", "Use at most 100 characters, without < > \" and @.");
        if (reply != null && !Texts.isEmail(reply)) problems.put("replyTo", "Enter a complete email address.");
        if (address != null && (address.length() < 10 || address.length() > 500)) problems.put("postalAddress", "Write the full postal address, with at most 500 characters.");
        if (s.perHour() < 1 || s.perHour() > 20_000) problems.put("perHour", "Use between 1 and 20,000.");
        if (s.bouncePercent() < 1 || s.bouncePercent() > 100) problems.put("bouncePercent", "Use between 1 and 100.");
        if (s.perPerson() != null && (s.perPerson() < 1 || s.perPerson() > 50)) problems.put("perPerson", "Use between 1 and 50, or leave it empty.");
        var credit = s.credit() == null ? "LAST" : s.credit();
        int days = s.creditDays() == 0 ? 30 : s.creditDays();
        if (!Income.WAYS.containsKey(credit)) problems.put("credit", "Choose one of the list.");
        if (days < 1 || days > 365) problems.put("creditDays", "Use between 1 and 365.");
        for (var time : new String[][] {{"quietFrom", quietFrom}, {"quietTo", quietTo}}) if (time[1] != null && !time[1].matches(TIME)) problems.put(time[0], "Write a time like 21:00.");
        if ((quietFrom == null) != (quietTo == null)) problems.put(quietFrom == null ? "quietFrom" : "quietTo", "Fill in both times, or none.");
        if (quietFrom != null && quietFrom.equals(quietTo)) problems.put("quietTo", "Choose another time than the first.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        db.execute("""
                INSERT INTO marketing.settings (company_id, from_name, reply_to, postal_address, per_hour, quiet_from, quiet_to, bounce_percent, per_person, approval, credit, credit_days) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET from_name = excluded.from_name, reply_to = excluded.reply_to, postal_address = excluded.postal_address, per_hour = excluded.per_hour,
                  quiet_from = excluded.quiet_from, quiet_to = excluded.quiet_to, bounce_percent = excluded.bounce_percent, per_person = excluded.per_person, approval = excluded.approval, credit = excluded.credit, credit_days = excluded.credit_days""",
                Actor.current().requireCompany(), from, reply == null ? null : reply.toLowerCase(Locale.ROOT), address, s.perHour(), quietFrom, quietTo, s.bouncePercent(), s.perPerson(), s.approval(), credit, days);
        history.add("company", Actor.current().companyId(), "changed marketing settings");
    }

    /** When the quiet hours that hold this moment end, or empty outside them. */
    Optional<OffsetDateTime> quietUntil(ZonedDateTime now) {
        var s = get();
        if (s.quietFrom() == null) return Optional.empty();
        var from = LocalTime.parse(s.quietFrom());
        var to = LocalTime.parse(s.quietTo());
        var time = now.toLocalTime();
        boolean overnight = from.isAfter(to), quiet = overnight ? !time.isBefore(from) || time.isBefore(to) : !time.isBefore(from) && time.isBefore(to);
        if (!quiet) return Optional.empty();
        var day = overnight && !time.isBefore(from) ? now.toLocalDate().plusDays(1) : now.toLocalDate();
        return Optional.of(day.atTime(to).atZone(now.getZone()).toOffsetDateTime());
    }

    /** Whether the company switched the module off. Nothing is sent then. */
    boolean off() {
        return db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'marketing' = ANY(modules_off) LIMIT 1") == null;
    }

    String fromName() {
        var name = get().fromName();
        return name == null ? companies.get().name() : name;
    }
}
