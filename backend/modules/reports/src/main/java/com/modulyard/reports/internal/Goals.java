package com.modulyard.reports.internal;

import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Period;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Careful;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Goals: a figure, what it should become, by when, and the person who looks after it. */
@RestController
@RequestMapping("/api/goals")
class Goals {

    static final String GOAL = "reports.goal";
    private static final int MOST = 100;

    enum State { LATER, ON_TRACK, BEHIND, REACHED, MISSED, UNKNOWN }

    record Goal(UUID id, String name, String figure, String way, BigDecimal amount, LocalDate from, LocalDate to, BigDecimal start, UUID ownerId, String owner, String note, OffsetDateTime notedAt, BigDecimal lastValue, String problem) {}
    /** @param percent how far it is from the start to the goal, or null when that has no meaning; @param expected where it should be today at an even speed */
    record View(UUID id, String name, String figure, String title, Kind kind, String way, BigDecimal amount, LocalDate from, LocalDate to, UUID ownerId, String owner, boolean mine, String note, OffsetDateTime notedAt,
            BigDecimal value, BigDecimal expected, Integer percent, State state, String problem) {}
    record Change(String name, String figure, String way, BigDecimal amount, LocalDate from, LocalDate to, UUID ownerId) {}
    record Note(String note) {}
    record Standing(BigDecimal value, BigDecimal expected, Integer percent, State state) {}
    record Payload(UUID goal, LocalDate day) {}

    private final DSLContext db;
    private final Figures figures;
    private final Company.Current companies;
    private final Careful careful;
    private final TransactionTemplate transaction;

    Goals(DSLContext db, Figures figures, Company.Current companies, Careful careful, TransactionTemplate transaction) {
        this.db = db;
        this.figures = figures;
        this.companies = companies;
        this.careful = careful;
        this.transaction = transaction;
    }

    /** Everybody sees the goals whose figure their role includes, and their own. */
    @GetMapping
    List<View> all() {
        Actor.current().requireCompany();
        var me = Actor.current().userId();
        return careful.read(() -> {
            var today = companies.get().today();
            return goals(null).stream().filter(g -> figures.allowed(g.figure()) || g.ownerId().equals(me)).map(g -> {
                var figure = figures.known(g.figure());
                boolean allowed = figures.allowed(g.figure());
                var now = allowed ? standing(figure, g, today) : new Standing(null, null, null, State.UNKNOWN);
                return new View(g.id(), g.name(), g.figure(), figure == null ? "A figure that is gone" : figure.title(), figure == null ? Kind.DECIMAL : figure.kind(), g.way(), g.amount(), g.from(), g.to(), g.ownerId(), g.owner(),
                        g.ownerId().equals(me), g.note(), g.notedAt(), now.value(), now.expected(), now.percent(), now.state(), allowed ? null : "Your role does not include this figure any more.");
            }).toList();
        });
    }

    @PostMapping
    Map<String, UUID> add(@RequestBody Change c) {
        Actor.current().require(ReportsModule.TARGETS);
        var figure = checked(c);
        var start = start(figure, c.from());
        return transaction.execute(s -> {
            if (db.fetchSingle("SELECT count(*)::int FROM reports.goal WHERE to_day >= current_date").get(0, Integer.class) >= MOST) throw Problem.conflict("There can be at most " + MOST + " goals at once.");
            return Map.of("id", db.fetchSingle("INSERT INTO reports.goal (company_id, name, figure, way, amount, from_day, to_day, start_value, owner_id) VALUES (?::uuid, ?, ?, ?, ?, ?::date, ?::date, ?, ?::uuid) RETURNING id",
                    Actor.current().requireCompany(), c.name().strip(), c.figure(), c.way(), c.amount(), c.from(), c.to(), start, c.ownerId()).get(0, UUID.class));
        });
    }

    @PutMapping("/{id}")
    void change(@PathVariable UUID id, @RequestBody Change c) {
        Actor.current().require(ReportsModule.TARGETS);
        var start = start(checked(c), c.from());
        transaction.executeWithoutResult(s -> {
            if (db.execute("UPDATE reports.goal SET name = ?, figure = ?, way = ?, amount = ?, from_day = ?::date, to_day = ?::date, start_value = ?, owner_id = ?::uuid, state = NULL WHERE id = ?::uuid",
                    c.name().strip(), c.figure(), c.way(), c.amount(), c.from(), c.to(), start, c.ownerId(), id) == 0) throw Problem.notFound();
        });
    }

    /** What the owner says about it: what goes well, what is in the way. */
    @PutMapping("/{id}/note")
    @Transactional
    public void note(@PathVariable UUID id, @RequestBody Note wish) {
        var note = wish.note() == null || wish.note().isBlank() ? null : wish.note().strip();
        if (note != null && note.length() > 1000) throw Problem.invalidField("note", "Use at most 1,000 characters.");
        var row = db.fetchOne("SELECT owner_id FROM reports.goal WHERE id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        if (!row.get(0, UUID.class).equals(Actor.current().userId())) Actor.current().require(ReportsModule.TARGETS);
        db.execute("UPDATE reports.goal SET note = ?, noted_at = now() WHERE id = ?::uuid", note, id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void remove(@PathVariable UUID id) {
        Actor.current().require(ReportsModule.TARGETS);
        if (db.execute("DELETE FROM reports.goal WHERE id = ?::uuid", id) == 0) throw Problem.notFound();
    }

    private Figure checked(Change c) {
        var problems = new LinkedHashMap<String, String>();
        if (c.name() == null || c.name().isBlank()) problems.put("name", "Fill this in.");
        else if (c.name().strip().length() > 200) problems.put("name", "Use at most 200 characters.");
        if (c.figure() == null) problems.put("figure", "Choose a figure.");
        if (!"AT_LEAST".equals(c.way()) && !"AT_MOST".equals(c.way())) problems.put("way", "Choose one.");
        if (c.amount() == null) problems.put("amount", "Enter the goal.");
        if (c.from() == null) problems.put("from", "Choose a day.");
        if (c.to() == null) problems.put("to", "Choose a day.");
        else if (c.from() != null && (!c.to().isAfter(c.from()) || c.to().isAfter(c.from().plusYears(5)))) problems.put("to", "Choose a later day, within five years.");
        if (c.ownerId() == null) problems.put("ownerId", "Choose a person.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        boolean member = transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", c.ownerId()) != null);
        if (!member) throw Problem.invalidField("ownerId", "Choose somebody of your company.");
        return figures.figure(c.figure());
    }

    /** Sums start at nothing. Something that is so on a day, or an average, starts where it stands. */
    private BigDecimal start(Figure figure, LocalDate from) {
        if (sum(figure)) return null;
        return careful.read(() -> {
            var today = companies.get().today();
            var day = from.isAfter(today) ? today : from;
            return figure.of(figure.onDay() ? new Period(day, day) : new Period(day.minusDays(30), day.minusDays(1)));
        });
    }

    private static boolean sum(Figure figure) { return !figure.onDay() && !figure.average(); }

    List<Goal> goals(UUID one) {
        return db.fetch("""
                SELECT g.id, g.name, g.figure, g.way, g.amount, g.from_day, g.to_day, g.start_value, g.owner_id, u.name, g.note, g.noted_at, g.last_value, g.problem
                  FROM reports.goal g JOIN platform.app_user u ON u.id = g.owner_id WHERE ?::uuid IS NULL OR g.id = ?::uuid ORDER BY g.to_day DESC, g.name LIMIT 200""", one, one)
                .map(r -> new Goal(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class), r.get(7, BigDecimal.class),
                        r.get(8, UUID.class), r.get(9, String.class), r.get(10, String.class), r.get(11, OffsetDateTime.class), r.get(12, BigDecimal.class), r.get(13, String.class)));
    }

    static Standing standing(Figure figure, Goal g, LocalDate today) {
        if (today.isBefore(g.from())) return new Standing(null, null, null, State.LATER);
        var last = today.isAfter(g.to()) ? g.to() : today;
        return judge(figure.of(new Period(g.from(), last)), g, sum(figure), today);
    }

    /** At an even speed from the start to the goal. */
    static Standing judge(BigDecimal value, Goal g, boolean sum, LocalDate today) {
        if (value == null) return new Standing(null, null, null, State.UNKNOWN);
        boolean least = g.way().equals("AT_LEAST"), over = today.isAfter(g.to());
        long days = ChronoUnit.DAYS.between(g.from(), g.to()) + 1, gone = over ? days : ChronoUnit.DAYS.between(g.from(), today) + 1;
        var share = BigDecimal.valueOf(gone).divide(BigDecimal.valueOf(days), MathContext.DECIMAL64);
        var start = sum ? BigDecimal.ZERO : g.start();
        var way = start == null ? null : g.amount().subtract(start);
        var expected = way == null ? null : start.add(way.multiply(share)).setScale(2, RoundingMode.HALF_UP);
        Integer percent = way == null || way.signum() == 0 ? null
                : value.subtract(start).multiply(BigDecimal.valueOf(100)).divide(way, 0, RoundingMode.DOWN).max(BigDecimal.ZERO).min(BigDecimal.valueOf(999)).intValue();
        boolean met = least ? value.compareTo(g.amount()) >= 0 : value.compareTo(g.amount()) <= 0;
        State state;
        if (over) state = met ? State.REACHED : State.MISSED;
        // What only grows and has to stay under a limit is safe only when the time is over, and lost once it is above.
        else if (sum && !least) state = !met ? State.MISSED : value.compareTo(expected) <= 0 ? State.ON_TRACK : State.BEHIND;
        else if (met) state = State.REACHED;
        // A goal that lies behind the start, such as "stay above 90": it is not met now.
        else if (expected == null || (least ? way.signum() <= 0 : way.signum() >= 0)) state = State.BEHIND;
        else state = (least ? value.compareTo(expected) >= 0 : value.compareTo(expected) <= 0) ? State.ON_TRACK : State.BEHIND;
        return new Standing(value, expected, percent, state);
    }

    @Component
    static class Morning implements Daily {
        private final DSLContext db;
        private final Jobs jobs;

        Morning(DSLContext db, Jobs jobs) {
            this.db = db;
            this.jobs = jobs;
        }

        @Override
        public void run(LocalDate today) {
            for (var id : db.fetch("UPDATE reports.goal SET checked_on = ?::date, problem = NULL WHERE checked_on IS DISTINCT FROM ?::date AND from_day <= ?::date AND to_day >= ?::date - 7 RETURNING id", today, today, today, today).getValues(0, UUID.class))
                jobs.add(Checker.KIND, new Payload(id, today));
        }
    }

    /** Tells the owner when a goal falls behind, is reached or is missed. */
    @Component
    static class Checker implements Jobs.Handler<Payload> {
        static final String KIND = "reports.goal";

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final ActAs people;
        private final Goals goals;
        private final Figures figures;
        private final Careful careful;
        private final Notifications notifications;

        Checker(DSLContext db, TransactionTemplate transaction, ActAs people, Goals goals, Figures figures, Careful careful, Notifications notifications) {
            this.db = db;
            this.transaction = transaction;
            this.people = people;
            this.goals = goals;
            this.figures = figures;
            this.careful = careful;
            this.notifications = notifications;
        }

        @Override public String kind() { return KIND; }
        @Override public Class<Payload> payloadType() { return Payload.class; }

        @Override
        public void run(Payload payload) {
            var found = transaction.execute(s -> goals.goals(payload.goal()));
            if (found.isEmpty()) return;
            var goal = found.getFirst();
            try {
                people.member(goal.ownerId(), () -> {
                    var figure = figures.figure(goal.figure());
                    var now = careful.read(() -> standing(figure, goal, payload.day()));
                    transaction.executeWithoutResult(s -> {
                        var was = db.fetchOne("SELECT state FROM reports.goal WHERE id = ?::uuid FOR UPDATE", goal.id());
                        if (was == null) return;
                        db.execute("UPDATE reports.goal SET state = ?, last_value = ? WHERE id = ?::uuid", now.state().name(), now.value(), goal.id());
                        var text = now.state().name().equals(was.get(0)) ? null : switch (now.state()) {
                            case BEHIND -> "Your goal \"" + goal.name() + "\" is behind.";
                            case REACHED -> "Your goal \"" + goal.name() + "\" is reached.";
                            case MISSED -> "Your goal \"" + goal.name() + "\" was missed.";
                            default -> null;
                        };
                        if (text != null) notifications.remind(Notifications.Kind.ALERT, List.of(goal.ownerId()), text, GOAL, goal.id());
                    });
                    return null;
                });
            } catch (Problem e) {
                if (e.status() == 503 || e.status() == 429) throw e;
                transaction.executeWithoutResult(s -> db.execute("UPDATE reports.goal SET problem = ? WHERE id = ?::uuid", e.getMessage(), goal.id()));
            }
        }
    }
}
