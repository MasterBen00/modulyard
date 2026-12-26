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
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tells a person when a figure crosses a limit they chose, or is far from what it usually is. */
@RestController
@RequestMapping("/api/figure-alerts")
class Alerts {

    static final String ALERT = "reports.alert";
    private static final int MOST = 50;
    private static final int WEEKS = 8;

    record View(UUID id, String figure, String title, Kind kind, String way, BigDecimal amount, String preset, boolean crossed, BigDecimal lastValue, LocalDate checkedOn, String problem) {}
    record Change(@NotNull(message = "Choose a figure.") String figure, @NotNull(message = "Choose when.") String way, BigDecimal amount, String preset) {}
    record Payload(UUID alert, LocalDate day) {}

    private final DSLContext db;
    private final Figures figures;
    private final Company.Current companies;

    Alerts(DSLContext db, Figures figures, Company.Current companies) {
        this.db = db;
        this.figures = figures;
        this.companies = companies;
    }

    /** Everybody sees only their own. */
    @GetMapping
    @Transactional(readOnly = true)
    public List<View> all() {
        Actor.current().requireCompany();
        return db.fetch("SELECT id, figure, way, amount, preset, crossed, last_value, checked_on, problem FROM reports.alert WHERE owner_id = ?::uuid ORDER BY id", Actor.current().userId()).map(r -> {
            var figure = figures.known(r.get(1, String.class));
            // The value was saved while the person still had the right to it.
            boolean allowed = figures.allowed(r.get(1, String.class));
            return new View(r.get(0, UUID.class), r.get(1, String.class), figure == null ? "A figure that is gone" : figure.title(), figure == null ? Kind.DECIMAL : figure.kind(), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, String.class),
                    r.get(5, Boolean.class), allowed ? r.get(6, BigDecimal.class) : null, r.get(7, LocalDate.class), allowed ? r.get(8, String.class) : "Your role does not include this figure any more.");
        });
    }

    @PostMapping
    @Transactional
    public Map<String, UUID> add(@Valid @RequestBody Change c) {
        var company = Actor.current().requireCompany();
        if (Actor.current().userId() == null) throw Problem.notAllowed("Alerts belong to a person.");
        var figure = figures.figure(c.figure());
        if (!List.of("ABOVE", "BELOW", "UNUSUAL").contains(c.way())) throw Problem.invalidField("way", "Choose when.");
        boolean unusual = c.way().equals("UNUSUAL");
        if (!unusual && c.amount() == null) throw Problem.invalidField("amount", "Enter the limit.");
        // Something that is so on a day has no period, and what is unusual always looks at 7 days.
        var preset = unusual ? "LAST_7" : figure.onDay() ? "TODAY" : c.preset() == null ? "THIS_MONTH" : c.preset();
        if (preset.equals("CUSTOM")) throw Problem.invalidField("preset", "Choose a period.");
        Periods.of(preset, null, null, companies.get());
        if (db.fetchSingle("SELECT count(*) FROM reports.alert WHERE owner_id = ?::uuid", Actor.current().userId()).get(0, Integer.class) >= MOST) throw Problem.conflict("You can have at most " + MOST + " alerts.");
        return Map.of("id", db.fetchSingle("INSERT INTO reports.alert (company_id, owner_id, figure, way, amount, preset) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?) RETURNING id", company, Actor.current().userId(), figure.key(), c.way(), unusual ? null : c.amount(), preset).get(0, UUID.class));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void remove(@PathVariable UUID id) {
        if (db.execute("DELETE FROM reports.alert WHERE id = ?::uuid AND owner_id = ?::uuid", id, Actor.current().userId()) == 0) throw Problem.notFound();
    }

    /** What the figure usually is: the 8 weeks before the last 7 days. Far away means more than 3 times the usual difference. */
    static String unusual(BigDecimal now, List<BigDecimal> before) {
        if (now == null || before.size() < WEEKS) return null;
        double middle = before.stream().mapToDouble(BigDecimal::doubleValue).average().orElseThrow();
        double usual = Math.sqrt(before.stream().mapToDouble(b -> Math.pow(b.doubleValue() - middle, 2)).sum() / (before.size() - 1));
        double away = now.doubleValue() - middle;
        // Weeks that are always equal would make every small change look strange, so a tenth is always normal.
        if (Math.abs(away) <= Math.max(3 * usual, Math.abs(middle) / 10)) return null;
        return away > 0 ? "higher" : "lower";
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
            for (var id : db.fetch("UPDATE reports.alert SET checked_on = ?::date, problem = NULL WHERE checked_on IS DISTINCT FROM ?::date RETURNING id", today, today).getValues(0, UUID.class)) jobs.add(Checker.KIND, new Payload(id, today));
        }
    }

    @Component
    static class Checker implements Jobs.Handler<Payload> {
        static final String KIND = "reports.alert";

        private record Task(UUID owner, String figure, String way, BigDecimal amount, String preset) {}

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final ActAs people;
        private final Figures figures;
        private final Careful careful;
        private final Company.Current companies;
        private final Notifications notifications;

        Checker(DSLContext db, TransactionTemplate transaction, ActAs people, Figures figures, Careful careful, Company.Current companies, Notifications notifications) {
            this.db = db;
            this.transaction = transaction;
            this.people = people;
            this.figures = figures;
            this.careful = careful;
            this.companies = companies;
            this.notifications = notifications;
        }

        @Override public String kind() { return KIND; }
        @Override public Class<Payload> payloadType() { return Payload.class; }

        @Override
        public void run(Payload payload) {
            var task = transaction.execute(s -> db.fetchOptional("SELECT owner_id, figure, way, amount, preset FROM reports.alert WHERE id = ?::uuid", payload.alert())
                    .map(r -> new Task(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, String.class))).orElse(null));
            if (task == null) return;
            try {
                // With the rights the person has today.
                people.member(task.owner(), () -> { check(payload.alert(), task); return null; });
            } catch (Problem e) {
                if (e.status() == 503 || e.status() == 429) throw e;
                transaction.executeWithoutResult(s -> db.execute("UPDATE reports.alert SET problem = ? WHERE id = ?::uuid", e.getMessage(), payload.alert()));
            }
        }

        private void check(UUID id, Task task) {
            var figure = figures.figure(task.figure());
            record Seen(BigDecimal value, String text) {}
            var seen = careful.read(() -> {
                var company = companies.get();
                if (!task.way().equals("UNUSUAL")) {
                    var value = figure.of(Periods.of(task.preset(), null, null, company).period());
                    int side = value == null ? 0 : value.compareTo(task.amount());
                    boolean crossed = task.way().equals("ABOVE") ? side > 0 : side < 0;
                    return new Seen(value, crossed ? figure.title() + " is " + shown(figure, value) + ", " + (side > 0 ? "above " : "below ") + shown(figure, task.amount()) + "." : null);
                }
                var last = company.today().minusDays(1);
                var value = figure.of(week(last));
                var before = new ArrayList<BigDecimal>();
                for (int i = 1; i <= WEEKS; i++) {
                    var one = figure.of(week(last.minusWeeks(i)));
                    if (one != null) before.add(one);
                }
                var way = unusual(value, before);
                return new Seen(value, way == null ? null : figure.title() + " is much " + way + " than usual: " + shown(figure, value) + " in the last 7 days.");
            });
            transaction.executeWithoutResult(s -> {
                var was = db.fetchOne("SELECT crossed FROM reports.alert WHERE id = ?::uuid FOR UPDATE", id);
                if (was == null) return;
                db.execute("UPDATE reports.alert SET crossed = ?, last_value = ? WHERE id = ?::uuid", seen.text() != null, seen.value(), id);
                if (seen.text() != null && !was.get(0, Boolean.class)) notifications.remind(Notifications.Kind.ALERT, List.of(task.owner()), seen.text(), ALERT, id);
            });
        }

        private static Period week(LocalDate last) { return new Period(last.minusDays(6), last); }

        private String shown(Figure figure, BigDecimal value) {
            return figure.kind() == Kind.MONEY ? companies.get().money(value) : value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
    }
}
