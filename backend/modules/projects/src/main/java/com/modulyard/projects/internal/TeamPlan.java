package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.StaffFacts;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Who works on which project in which week, and who has room. */
@Configuration
class TeamPlan {

    record Part(UUID id, String project, BigDecimal hours) {}
    /** @param room the hours this person works in the week, without days away */
    record Week(BigDecimal room, BigDecimal booked, int away, List<Part> parts) {}
    record Person(UUID id, String name, String job, List<String> skills, List<Week> weeks) {}
    record Plan(LocalDate from, List<LocalDate> weeks, List<Person> people) {}
    private record Booked(UUID id, UUID user, String project, LocalDate from, LocalDate to, BigDecimal hours) {}

    private static final int WEEKS = 6;

    private final DSLContext db;
    private final ProjectTime time;
    private final Company.Current companies;
    private final Notifications notifications;
    private final ObjectProvider<StaffFacts> staff;

    TeamPlan(DSLContext db, ProjectTime time, Company.Current companies, Notifications notifications, ObjectProvider<StaffFacts> staff) {
        this.db = db;
        this.time = time;
        this.companies = companies;
        this.notifications = notifications;
        this.staff = staff;
    }

    @Bean
    RecordType projectBooking() {
        return new RecordType(BOOKING, "Booking of a person", "Team bookings", "projects.booking", "name", Field.text("name", "Name").asReadOnly().searchable().hiddenInList(), Field.link("userId", "Person", Field.MEMBER).asRequired(), Field.link("projectId", "Project", PROJECT).asRequired(),
                Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("endsOn", "Last day", Kind.DATE).asRequired(), Field.of("hours", "Hours a week", Kind.DECIMAL).asRequired(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).afterSave(this::saved);
    }

    private void check(Draft d) {
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the start.");
        if (d.number("hours") != null && (d.number("hours").signum() <= 0 || d.number("hours").compareTo(new BigDecimal(168)) > 0)) d.problem("hours", "Use more than 0 and at most 168.");
        if (!d.problems().isEmpty() || d.link("userId") == null || d.link("projectId") == null) return;
        d.set("name", db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.link("userId")).get(0) + ", " + db.fetchSingle("SELECT name FROM projects.project WHERE id = ?::uuid", d.link("projectId")).get(0));
    }
    private void saved(Rec r) {
        if (r.version() > 1) return;
        var c = companies.get();
        notifications.send(Notifications.Kind.TASK, List.of(r.link("userId")), "You are booked: " + r.text("name").substring(r.text("name").indexOf(", ") + 2) + ", " + c.number(r.number("hours")) + " hours a week from " + c.date(r.date("startsOn")) + " to " + c.date(r.date("endsOn")), BOOKING, r.id());
    }

    Plan plan(LocalDate day) {
        Actor.current().require(BOOKING + ".view");
        var from = (day == null ? companies.get().today() : day).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var weeks = from.datesUntil(from.plusWeeks(WEEKS), java.time.Period.ofWeeks(1)).toList();
        var until = from.plusWeeks(WEEKS).minusDays(1);
        var facts = staff.getIfAvailable();
        Map<UUID, StaffFacts.Facts> jobs = facts == null ? Map.of() : facts.all();
        Map<UUID, List<String>> skills = facts == null ? Map.of() : facts.skills(companies.get().today());
        Map<UUID, Set<LocalDate>> away = facts == null ? Map.of() : facts.away(from, until);
        var booked = db.resultQuery("SELECT b.id, b.user_id, p.name, b.starts_on, b.ends_on, b.hours FROM projects.booking b JOIN projects.project p ON p.id = b.project_id WHERE b.archived_at IS NULL AND b.starts_on <= ?::date AND b.ends_on >= ?::date ORDER BY b.starts_on, b.id", until, from)
                .fetch(r -> new Booked(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, BigDecimal.class)));
        var full = time.settings().weekHours();
        var people = new ArrayList<Person>();
        for (var u : db.fetch("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = ?::uuid ORDER BY u.name, u.id", Actor.current().requireCompany())) {
            var id = u.get(0, UUID.class);
            var off = away.getOrDefault(id, Set.of());
            var mine = new ArrayList<Week>();
            for (var week : weeks) {
                // Five working days in a week, as in the report Workload.
                var there = week.datesUntil(week.plusDays(5)).filter(d -> !off.contains(d)).toList();
                var parts = new ArrayList<Part>();
                for (var b : booked) if (b.user().equals(id)) {
                    var days = there.stream().filter(d -> !d.isBefore(b.from()) && !d.isAfter(b.to())).count();
                    if (days > 0) parts.add(new Part(b.id(), b.project(), share(b.hours(), days)));
                }
                mine.add(new Week(share(full, there.size()), parts.stream().map(Part::hours).reduce(BigDecimal.ZERO, BigDecimal::add), 5 - there.size(), parts));
            }
            people.add(new Person(id, u.get(1, String.class), jobs.get(id) == null ? null : jobs.get(id).job(), List.copyOf(new TreeSet<>(skills.getOrDefault(id, List.of()))), mine));
        }
        return new Plan(from, weeks, people);
    }
    private static BigDecimal share(BigDecimal week, long days) { return week.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(5), 1, RoundingMode.HALF_UP); }
}
