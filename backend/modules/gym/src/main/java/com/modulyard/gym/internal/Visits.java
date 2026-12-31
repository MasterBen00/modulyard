package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Who is here, who came when, and who comes less than before. Visits come from our desk, from doors that read membership cards, and from classes people arrived at. */
@Component
class Visits {

    static final String DESK = "gym.desk.work";
    private static final String ZONE = "(SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company())";
    /** Every time a member came in. The id is there only for visits that our desk wrote down. */
    static final String ALL = "(SELECT v.member_id, v.at, v.left_at, v.id FROM gym.visit v UNION ALL SELECT m.id, d.at, NULL, NULL FROM gym.member m JOIN subscriptions.visit d ON d.card_id = m.card_id AND d.refused IS NULL UNION ALL SELECT m.id, b.arrived_at, NULL, NULL FROM gym.member m JOIN bookings.booking b ON b.contact_id = m.contact_id AND b.arrived_at IS NOT NULL AND b.state <> 'CANCELLED')";
    /** The days on which a member was here. Twice a day counts once. */
    static final String DAYS = "(SELECT DISTINCT a.member_id, (a.at AT TIME ZONE " + ZONE + ")::date AS day FROM " + ALL + " a)";
    /** One line for each active member with the numbers that say who may leave. Add the day once. */
    static final String CARE = "(SELECT m.id, m.name, m.contact_id, m.trainer_id, m.joined_on, m.owner_id, x.last, coalesce(x.lately, 0) AS lately, coalesce(x.earlier, 0) AS earlier FROM gym.member m LEFT JOIN (SELECT d.member_id, max(d.day) FILTER (WHERE d.day <= n.day) AS last, count(*) FILTER (WHERE d.day > n.day - 28 AND d.day <= n.day) AS lately, count(*) FILTER (WHERE d.day > n.day - 56 AND d.day <= n.day - 28) AS earlier FROM " + DAYS + " d, (SELECT ?::date AS day) n GROUP BY d.member_id) x ON x.member_id = m.id WHERE m.state = 'ACTIVE' AND m.archived_at IS NULL)";

    record Here(UUID member, String name, UUID photo, String number, OffsetDateTime since, UUID visit) {}
    /** @param stop nobody comes in without somebody saying why */
    record Warning(String text, boolean stop) {}
    record In(boolean in, boolean again, List<Warning> warnings, UUID visit) {}
    /** @param why NEVER, AWAY or LESS */
    record Risk(UUID member, String name, String phone, String email, String why, LocalDate last, Integer days, int lately, int earlier, String trainer, LocalDate talkedOn, String talked, LocalDate nextOn) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final RunningBills bills;
    private final ObjectProvider<Records> records;

    Visits(DSLContext db, Company.Current companies, Settings settings, RunningBills bills, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.bills = bills;
        this.records = records;
    }

    List<Here> inside() {
        return db.fetch("SELECT m.id, m.name, m.photo, m.number, x.at, x.id FROM (SELECT DISTINCT ON (a.member_id) a.* FROM " + ALL + " a WHERE a.at > now() - make_interval(mins => ?::int) AND a.at <= now() ORDER BY a.member_id, a.at DESC) x JOIN gym.member m ON m.id = x.member_id WHERE x.left_at IS NULL AND m.archived_at IS NULL ORDER BY x.at DESC LIMIT 500", settings.get().stayMinutes())
                .map(r -> new Here(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, UUID.class)));
    }

    /** What the desk should know before somebody walks in. */
    List<Warning> warnings(Rec m) {
        var all = new ArrayList<Warning>();
        var today = companies.get().today();
        if (m.archived() || m.is("state", "LEFT")) all.add(new Warning("Is not a member any more.", true));
        var s = m.link("subscriptionId") == null ? null : db.fetchOne("SELECT state, unpaid FROM subscriptions.subscription WHERE id = ?::uuid", m.link("subscriptionId"));
        var state = s == null ? "" : s.get(0, String.class);
        if (!state.equals("ACTIVE") && !state.equals("TRIAL")) {
            // Somebody with a class today may come in for it.
            var booked = db.fetchOne("SELECT v.name, b.time FROM bookings.booking b JOIN bookings.service v ON v.id = b.service_id WHERE b.contact_id = ?::uuid AND b.date = ?::date AND b.state IN ('BOOKED', 'ARRIVED') ORDER BY b.time LIMIT 1", m.link("contactId"), today);
            var why = switch (state) { case "PAUSED" -> "The membership is paused."; case "ENDED" -> "The membership has ended."; case "" -> "There is no membership."; default -> "The membership has not started yet."; };
            all.add(booked == null ? new Warning(why, true) : new Warning(why + " Booked today: " + booked.get(0) + " at " + booked.get(1) + ".", false));
        } else if (s.get(1, Boolean.class)) all.add(new Warning("A payment of the membership is late.", false));
        if (m.is("healthState", "ASK")) all.add(new Warning("A doctor has to say yes before they train.", true));
        else if (m.is("healthState", "NONE") && settings.get().needHealth()) all.add(new Warning("The health questions are not answered yet.", false));
        var owes = bills.charged(MEMBER, m.id()).subtract(bills.paid(MEMBER, m.id()));
        if (owes.signum() > 0) all.add(new Warning("Still to pay on the bill: " + companies.get().currencyCode() + " " + companies.get().money(owes) + ".", false));
        if (db.fetchOne("SELECT 1 FROM gym.rent WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL AND last_day < ?::date LIMIT 1", m.id(), today) != null) all.add(new Warning("The time of the locker is over.", false));
        var born = m.date("born");
        if (born != null && born.getMonth() == today.getMonth() && born.getDayOfMonth() == today.getDayOfMonth()) all.add(new Warning("It is their birthday.", false));
        return all;
    }

    /** @param why let them in although something speaks against it */
    In enter(UUID member, String why) {
        Actor.current().require(DESK);
        // One after the other, so two presses make one visit.
        if (db.fetchOne("SELECT 1 FROM gym.member WHERE id = ?::uuid FOR UPDATE", member) == null) throw Problem.notFound();
        var m = records.getObject().get(MEMBER, member);
        var warnings = warnings(m);
        var here = db.fetchOne("SELECT id FROM gym.visit WHERE member_id = ?::uuid AND left_at IS NULL AND at > now() - make_interval(mins => ?::int) ORDER BY at DESC LIMIT 1", member, settings.get().stayMinutes());
        if (here != null) return new In(true, true, warnings, here.get(0, UUID.class));
        var reason = Members.blank(why);
        if (reason == null && warnings.stream().anyMatch(Warning::stop)) return new In(false, false, warnings, null);
        return new In(true, false, warnings, db.fetchSingle("INSERT INTO gym.visit (company_id, member_id, by_id, why) VALUES (?::uuid, ?::uuid, ?::uuid, ?) RETURNING id", Actor.current().requireCompany(), member, Actor.current().userId(), reason == null ? null : reason.substring(0, Math.min(300, reason.length()))).get(0, UUID.class));
    }
    void leave(UUID visit) {
        Actor.current().require(DESK);
        if (db.execute("UPDATE gym.visit SET left_at = now() WHERE id = ?::uuid AND left_at IS NULL", visit) == 0
                // Somebody at another desk, or the door, was faster.
                && db.fetchOne("SELECT 1 FROM gym.visit WHERE id = ?::uuid LIMIT 1", visit) == null) throw Problem.notFound();
    }
    /** For a visit written down by mistake, on the same day only. */
    void remove(UUID visit) {
        Actor.current().require(DESK);
        if (db.execute("DELETE FROM gym.visit WHERE id = ?::uuid AND at > now() - interval '1 day'", visit) == 0) throw Problem.conflict("Only visits of the last day can be removed.");
    }

    /** How many people came in each hour, on an average day of the last eight weeks. A line for each weekday from Monday. */
    BigDecimal[][] busy() {
        var table = new BigDecimal[7][24];
        for (var line : table) java.util.Arrays.fill(line, BigDecimal.ZERO);
        for (var r : db.fetch("SELECT extract(isodow FROM x.t)::int, extract(hour FROM x.t)::int, round(count(*) / 8.0, 1) FROM (SELECT a.at AT TIME ZONE " + ZONE + " AS t FROM " + ALL + " a WHERE a.at > now() - interval '56 days') x GROUP BY 1, 2")) table[r.get(0, Integer.class) - 1][r.get(1, Integer.class)] = r.get(2, BigDecimal.class);
        return table;
    }

    /** People who never came, stay away, or come half as often as before, unless we agreed to talk later. */
    List<Risk> risks(LocalDate today, UUID trainer) {
        int most = settings.get().riskDays();
        return db.fetch("SELECT c.id, c.name, p.phone, p.email, CASE WHEN c.last IS NULL THEN 'NEVER' WHEN c.last < ?::date - ?::int THEN 'AWAY' ELSE 'LESS' END, c.last, ?::date - c.last, c.lately, c.earlier, u.name, t.date, t.result, t.next_on FROM " + CARE
                        + " c JOIN contacts.contact p ON p.id = c.contact_id LEFT JOIN platform.app_user u ON u.id = c.trainer_id LEFT JOIN LATERAL (SELECT k.date, k.result, k.next_on, k.done FROM gym.care k WHERE k.member_id = c.id AND k.archived_at IS NULL ORDER BY k.date DESC, k.id DESC LIMIT 1) t ON true"
                        + " WHERE (?::uuid IS NULL OR c.trainer_id = ?::uuid) AND (c.last IS NULL AND c.joined_on < ?::date - 7 OR c.last < ?::date - ?::int OR c.earlier >= 4 AND c.lately * 2 <= c.earlier) AND (t.next_on IS NULL OR t.done OR t.next_on <= ?::date) ORDER BY t.date NULLS FIRST, c.earlier DESC, c.last NULLS LAST, c.name LIMIT 300",
                today, most, today, today, trainer, trainer, today, today, most, today)
                .map(r -> new Risk(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, String.class), r.get(10, LocalDate.class), r.get(11, String.class), r.get(12, LocalDate.class)));
    }

    int count(UUID member, LocalDate from, LocalDate to) { return db.fetchSingle("SELECT count(*)::int FROM " + DAYS + " d WHERE d.member_id = ?::uuid AND d.day BETWEEN ?::date AND ?::date", member, from, to).get(0, Integer.class); }
    /** Weeks in a row with a visit, up to this week. A week that has just begun does not break it. */
    int weeks(UUID member, LocalDate today) {
        var seen = new java.util.HashSet<>(db.fetch("SELECT DISTINCT date_trunc('week', d.day)::date FROM " + DAYS + " d WHERE d.member_id = ?::uuid AND d.day > ?::date - 800 AND d.day <= ?::date", member, today, today).getValues(0, LocalDate.class));
        var week = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        int n = 0;
        if (!seen.contains(week)) week = week.minusWeeks(1);
        for (; seen.contains(week); week = week.minusWeeks(1)) n++;
        return n;
    }
}
