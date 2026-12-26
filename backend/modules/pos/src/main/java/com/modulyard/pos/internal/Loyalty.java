package com.modulyard.pos.internal;

import static com.modulyard.contacts.Contacts.CONTACT;
import static com.modulyard.pos.Pos.LOYALTY_LEVEL;
import static com.modulyard.pos.Pos.LOYALTY_REWARD;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Levels, rewards and points that end. Every change is a line, so the points always equal their history. */
@Configuration
class Loyalty implements Daily {

    static final String GIVE = "pos.points.give";

    record Level(String name, BigDecimal times, String benefit) {}
    record Move(LocalDate date, String about, String by, int points) {}
    record Reward(UUID id, String name, int points, String note) {}
    /** @param endsNext how many points end next, on endsOn @param toNext what is still to spend for the next level */
    record View(boolean on, int points, BigDecimal worth, BigDecimal spent, Level level, String next, BigDecimal toNext, int endsNext, LocalDate endsOn, List<Reward> rewards, List<Move> moves) {}

    private final DSLContext db;
    private final Company.Current companies;

    Loyalty(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    RecordType posLoyaltyLevel() {
        return RecordType.forSetUp(LOYALTY_LEVEL, "Loyalty level", "Loyalty levels", "pos.loyalty_level", "name", Field.text("name", "Name, such as Gold").asRequired().searchable(), Field.of("spent", "Spent at tills in 12 months, from", Kind.MONEY).asRequired(),
                Field.of("times", "Points are multiplied by", Kind.DECIMAL).startingWith("1"), Field.of("benefit", "What else they get", Kind.LONG_TEXT)).sortedBy("spent").beforeSave(d -> {
                    d.setIfEmpty("times", BigDecimal.ONE);
                    if (d.number("spent") != null && d.number("spent").signum() < 0) d.problem("spent", "This cannot be below zero.");
                    if (d.number("times").compareTo(BigDecimal.ONE) < 0 || d.number("times").compareTo(BigDecimal.TEN) > 0) d.problem("times", "Enter a number from 1 to 10.");
                });
    }

    @Bean
    RecordType posLoyaltyReward() {
        return RecordType.forSetUp(LOYALTY_REWARD, "Loyalty reward", "Loyalty rewards", "pos.loyalty_reward", "name", Field.text("name", "Name, such as Free coffee").asRequired().searchable(), Field.of("points", "Points it takes", Kind.WHOLE_NUMBER).asRequired(),
                Field.of("open", "Can be given", Kind.YES_NO).startingWith("true"), Field.of("note", "Note for the team", Kind.LONG_TEXT).hiddenInList()).sortedBy("points").beforeSave(d -> {
                    if (d.get("points") instanceof Number n && (n.longValue() < 1 || n.longValue() > 10_000_000)) d.problem("points", "Enter a number from 1 to 10,000,000.");
                });
    }

    private BigDecimal spent(UUID contact, LocalDate today, UUID without) {
        return db.fetchSingle("SELECT greatest(coalesce(sum(total), 0), 0) FROM pos.sale WHERE contact_id = ?::uuid AND date > ?::date AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid", contact, today.minusYears(1), without).get(0, BigDecimal.class);
    }

    /** The highest level this customer reached with what they spent in the last 12 months, or null. @param without a sale that does not count yet, or null */
    Level level(UUID contact, LocalDate today, UUID without) {
        if (db.fetchOne("SELECT 1 FROM pos.loyalty_level WHERE archived_at IS NULL LIMIT 1") == null) return null;
        var r = db.fetchOne("SELECT name, times, benefit FROM pos.loyalty_level WHERE archived_at IS NULL AND spent <= ? ORDER BY spent DESC, times DESC, id LIMIT 1", spent(contact, today, without));
        return r == null ? null : new Level(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, String.class));
    }

    /** Nobody else changes the points of this customer until we are done. */
    void hold(UUID contact) { db.execute("SELECT pg_advisory_xact_lock(hashtextextended('pos points ' || ?::text, 0))", contact); }

    int points(UUID contact) { return db.fetchSingle("SELECT coalesce(sum(earned - used), 0)::int FROM pos.point WHERE contact_id = ?::uuid", contact).get(0, Integer.class); }

    private void write(UUID contact, String kind, LocalDate date, int earned, int used, String about) {
        db.execute("INSERT INTO pos.point (company_id, contact_id, date, earned, used, kind, about, user_id) VALUES (?::uuid, ?::uuid, ?::date, ?, ?, ?, ?, ?::uuid)", Actor.current().requireCompany(), contact, date, earned, used, kind, about, Actor.current().userId());
    }

    /** The oldest points are used first. What is left of those older than the time allowed ends. */
    @Override
    public void run(LocalDate today) {
        var months = db.fetchOne("SELECT point_months FROM pos.settings WHERE point_months IS NOT NULL");
        if (months == null) return;
        var cut = today.minusMonths(months.get(0, Integer.class));
        for (var contact : db.fetch(OLD + " ORDER BY contact_id", cut, cut).getValues(0, UUID.class)) {
            hold(contact);
            var left = db.fetchOne("SELECT x.old FROM (" + OLD + ") x WHERE x.contact_id = ?::uuid", cut, cut, contact);
            if (left != null) write(contact, "EXPIRED", today, 0, left.get(0, Integer.class), "Not used in time");
        }
    }

    /** Points that came before a day and were not used yet. */
    private static final String OLD = "SELECT contact_id, (coalesce(sum(earned) FILTER (WHERE earned > 0 AND date < ?::date), 0) - sum(used) + coalesce(sum(earned) FILTER (WHERE earned < 0), 0))::int AS old FROM pos.point GROUP BY contact_id"
            + " HAVING coalesce(sum(earned) FILTER (WHERE earned > 0 AND date < ?::date), 0) - sum(used) + coalesce(sum(earned) FILTER (WHERE earned < 0), 0) > 0";

    View view(UUID contact) {
        var today = companies.get().today();
        var set = db.fetchOne("SELECT points_per, point_value, point_months FROM pos.settings");
        int points = points(contact);
        var spent = spent(contact, today, null);
        var next = db.fetchOne("SELECT name, spent FROM pos.loyalty_level WHERE archived_at IS NULL AND spent > ? ORDER BY spent, id LIMIT 1", spent);
        int ends = 0;
        LocalDate endsOn = null;
        if (set != null && set.get(2) != null && points > 0) {
            // What was used so far is taken from the oldest days first. The first day with something left ends next.
            var r = db.fetchOne("""
                    WITH gone AS (SELECT sum(used) - coalesce(sum(earned) FILTER (WHERE earned < 0), 0) AS n FROM pos.point WHERE contact_id = ?::uuid),
                         days AS (SELECT date, sum(sum(earned)) OVER (ORDER BY date) AS upto FROM pos.point WHERE contact_id = ?::uuid AND earned > 0 GROUP BY date)
                    SELECT date, (upto - n)::int FROM days, gone WHERE upto > n ORDER BY date LIMIT 1""", contact, contact);
            if (r != null) {
                ends = Math.min(r.get(1, Integer.class), points);
                endsOn = r.get(0, LocalDate.class).plusMonths(set.get(2, Integer.class)).plusDays(1);
            }
        }
        return new View(set != null && set.get(0) != null, points, set == null || set.get(1) == null ? null : set.get(1, BigDecimal.class).multiply(BigDecimal.valueOf(points)), spent, level(contact, today, null),
                next == null ? null : next.get(0, String.class), next == null ? null : next.get(1, BigDecimal.class).subtract(spent), ends, endsOn,
                db.resultQuery("SELECT id, name, points, note FROM pos.loyalty_reward WHERE open AND archived_at IS NULL ORDER BY points, name LIMIT 100").fetch(r -> new Reward(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, String.class))),
                db.resultQuery("SELECT p.date, coalesce(p.about, 'Receipt ' || s.number), u.name, p.earned - p.used FROM pos.point p LEFT JOIN pos.sale s ON s.id = p.sale_id LEFT JOIN platform.app_user u ON u.id = p.user_id WHERE p.contact_id = ?::uuid ORDER BY p.at DESC, p.id DESC LIMIT 30", contact)
                        .fetch(r -> new Move(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class))));
    }

    void give(UUID contact, UUID reward) {
        var r = reward == null ? null : db.fetchOne("SELECT name, points FROM pos.loyalty_reward WHERE id = ?::uuid AND open AND archived_at IS NULL", reward);
        if (r == null) throw Problem.notFound();
        hold(contact);
        int has = points(contact), takes = r.get(1, Integer.class);
        if (has < takes) throw Problem.conflict("This takes " + takes + " points, and there are only " + has + ".");
        write(contact, "REWARD", companies.get().today(), 0, takes, r.get(0, String.class));
    }

    void correct(UUID contact, Integer points, String why) {
        if (points == null || points == 0 || Math.abs((long) points) > 1_000_000) throw Problem.invalidField("points", "Enter how many points to add, or below zero to take away.");
        if (why == null || why.isBlank() || why.length() > 200) throw Problem.invalidField("why", "Say why, in at most 200 characters.");
        hold(contact);
        if (points(contact) + points < 0) throw Problem.invalidField("points", "There are not so many points.");
        write(contact, "HAND", companies.get().today(), Math.max(points, 0), Math.max(-points, 0), why.strip());
    }

    @RestController
    static class Web {

        record Give(UUID reward) {}
        record Correct(Integer points, String why) {}

        private final Loyalty loyalty;
        private final Records records;

        Web(Loyalty loyalty, Records records) {
            this.loyalty = loyalty;
            this.records = records;
        }

        @GetMapping("/api/m/pos/points/{contact}") @Transactional(readOnly = true)
        public View loyaltyOf(@PathVariable UUID contact) {
            Actor.current().require(PosTypes.SELL);
            records.get(CONTACT, contact);
            return loyalty.view(contact);
        }

        @PostMapping("/api/m/pos/points/{contact}/reward") @Transactional
        public View giveReward(@PathVariable UUID contact, @RequestBody Give g) {
            Actor.current().require(GIVE);
            records.get(CONTACT, contact);
            loyalty.give(contact, g.reward());
            return loyalty.view(contact);
        }

        @PostMapping("/api/m/pos/points/{contact}/correct") @Transactional
        public View correctPoints(@PathVariable UUID contact, @RequestBody Correct c) {
            Actor.current().require(GIVE);
            records.get(CONTACT, contact);
            loyalty.correct(contact, c.points(), c.why());
            return loyalty.view(contact);
        }
    }
}
