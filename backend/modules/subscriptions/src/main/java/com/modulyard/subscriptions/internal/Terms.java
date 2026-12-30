package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;
import static com.modulyard.subscriptions.Subscriptions.TERM;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Contracts for a longer time. Cancelling gives notice, and the subscription goes on until the contract ends. */
@Configuration
class Terms implements Daily {

    /** @param noticeBy the last day to say that it ends on its last day; @param leavesOn when somebody gave notice; @param wouldEnd when it ends if they give notice today; @param moreOn the next day the price grows */
    record View(UUID id, String number, LocalDate until, LocalDate noticeBy, LocalDate leavesOn, LocalDate wouldEnd, int renewMonths, BigDecimal leastUsage, BigDecimal increase, LocalDate moreOn) {}

    static final String OVER = "The contract ended";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Life> lives;
    private final Company.Current companies;
    private final Numbers numbers;

    Terms(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Life> lives, Company.Current companies, Numbers numbers) {
        this.db = db;
        this.records = records;
        this.lives = lives;
        this.companies = companies;
        this.numbers = numbers;
    }

    @Bean static NumberSeries termNumbers() { return new NumberSeries("TERM", "Contracts of subscriptions"); }

    @Bean
    RecordType subscriptionsTerm() {
        return new RecordType(TERM, "Contract", "Contracts", "subscriptions.term", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("subscriptionId", "Subscription", SUBSCRIPTION).asRequired(), Field.of("startsOn", "From", Kind.DATE).asRequired().startingWith("TODAY"),
                Field.of("endsOn", "Until", Kind.DATE).asRequired(), Field.of("renewMonths", "Then it goes on for so many months each time. 0 for without a fixed time", Kind.WHOLE_NUMBER).startingWith("12").hiddenInList(),
                Field.of("noticeDays", "Days before the end to give notice", Kind.WHOLE_NUMBER).startingWith("30").hiddenInList(), Field.of("leastUsage", "Usage costs at least this in each period, before tax", Kind.MONEY).hiddenInList(),
                Field.of("increase", "Prices grow each year by, in %", Kind.DECIMAL), Field.choice("state", "State", "DRAFT", "Draft", "ACTIVE", "In force", "ENDED", "Ended").asReadOnly().startingWith("DRAFT"),
                Field.of("leavesOn", "Notice given, ends on", Kind.DATE).asReadOnly(), Field.of("note", "What else was agreed", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("endsOn").beforeSave(this::check)
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This contract is agreed. Make a new one to change it."))
                .beforeArchive(r -> { if (r.is("state", "ACTIVE")) throw Problem.conflict("End this contract first."); })
                .action(new Action("agree", "It is signed", TERM + ".edit", true, r -> r.is("state", "DRAFT"), this::agree))
                .action(new Action("notice", "Give notice", TERM + ".edit", true, r -> r.is("state", "ACTIVE") && r.date("leavesOn") == null, r -> set(r.id(), Map.of("leavesOn", leaves(r, today(r))), "notice given")))
                .action(new Action("back", "Take notice back", TERM + ".edit", true, r -> r.is("state", "ACTIVE") && r.date("leavesOn") != null, this::back))
                .action(new Action("end", "End contract now", TERM + ".edit", true, r -> r.is("state", "ACTIVE"), r -> set(r.id(), Map.of("state", "ENDED"), "ended. The subscription goes on without it, with the prices of its plan")));
    }

    private void set(UUID id, Map<String, Object> values, String what) { records.getObject().set(TERM, id, values, what); }

    private LocalDate today(Rec term) {
        var sub = records.getObject().get(SUBSCRIPTION, term.link("subscriptionId"));
        return sub.yes("test") && sub.date("clockOn") != null ? sub.date("clockOn") : companies.get().today();
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("TERM", companies.get().today()));
        for (var f : java.util.List.of("renewMonths", "noticeDays")) d.setIfEmpty(f, 0);
        int renew = ((Number) d.get("renewMonths")).intValue(), notice = ((Number) d.get("noticeDays")).intValue();
        if (renew < 0 || renew > 120) d.problem("renewMonths", "Enter 0 to 120.");
        if (notice < 0 || notice > 730) d.problem("noticeDays", "Enter 0 to 730.");
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "Choose a day on or after the first.");
        if (d.number("leastUsage") != null && d.number("leastUsage").signum() <= 0) d.problem("leastUsage", "Enter more than 0, or nothing.");
        if (d.number("increase") != null && (d.number("increase").signum() <= 0 || d.number("increase").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("increase", "Enter more than 0, up to 100, or nothing.");
        if (d.link("subscriptionId") == null) return;
        if (records.getObject().get(SUBSCRIPTION, d.link("subscriptionId")).is("state", "ENDED")) d.problem("subscriptionId", "This subscription has ended.");
        if (d.number("leastUsage") != null && db.fetchOne("SELECT 1 FROM subscriptions.subscription s JOIN subscriptions.price p ON p.id = s.price_id OR p.id IN (SELECT a.price_id FROM subscriptions.subscription_add_on a WHERE a.parent_id = s.id) WHERE s.id = ?::uuid AND p.kind = 'USAGE' LIMIT 1", d.link("subscriptionId")) == null)
            d.problem("leastUsage", "Nothing of this subscription is paid by usage.");
    }

    private void agree(Rec r) {
        lives.getObject().lock(r.link("subscriptionId"), null);
        if (db.fetchOne("SELECT 1 FROM subscriptions.term WHERE subscription_id = ?::uuid AND state = 'ACTIVE' LIMIT 1", r.link("subscriptionId")) != null) throw Problem.conflict("This subscription has a contract already. End that one first.");
        if (r.date("endsOn").isBefore(today(r))) throw Problem.conflict("Its last day has passed.");
        set(r.id(), Map.of("state", "ACTIVE"), "signed");
    }

    /** Notice in time ends it on its last day. After that it ends one round later. */
    private static LocalDate leaves(Rec r, LocalDate today) {
        LocalDate until = r.date("endsOn"), earliest = today.plusDays(((Number) r.get("noticeDays")).longValue());
        int renew = ((Number) r.get("renewMonths")).intValue();
        if (!earliest.isAfter(until)) return until;
        if (renew == 0) return earliest;
        int rounds = 1;
        while (earliest.isAfter(until.plusMonths((long) renew * rounds))) rounds++;
        return until.plusMonths((long) renew * rounds);
    }

    /** @return the contract in force, or null */
    private Rec running(UUID subscription) {
        var id = db.fetchOne("SELECT id FROM subscriptions.term WHERE subscription_id = ?::uuid AND state = 'ACTIVE'", subscription);
        return id == null ? null : records.getObject().get(TERM, id.get(0, UUID.class));
    }

    View view(Sub s) {
        var r = Actor.withModuleRights(() -> running(s.id()));
        if (r == null) return null;
        var until = r.date("endsOn");
        var by = until.minusDays(((Number) r.get("noticeDays")).longValue());
        return new View(r.id(), r.text("number"), until, by.isBefore(s.today()) ? null : by, r.date("leavesOn"), leaves(r, s.today()), ((Number) r.get("renewMonths")).intValue(), r.number("leastUsage"), r.number("increase"),
                r.number("increase") == null ? null : r.date("startsOn").plusYears(Math.max(0, ChronoUnit.YEARS.between(r.date("startsOn"), s.today())) + 1));
    }

    /** Whether the customer is bound for longer than the period that is paid. */
    boolean binds(Sub s) {
        var v = view(s);
        return v != null && s.is("TRIAL", "ACTIVE", "PAUSED", "PLANNED") && (v.renewMonths() > 0 || v.until().isAfter(s.end() == null ? s.today() : s.end()));
    }

    /** The customer cancels: the contract gets their notice, and the subscription ends with it. @return false without a contract, then it ends as always */
    boolean cancel(Sub s, String reason) {
        if (!binds(s)) return false;
        Actor.withModuleRights(() -> {
            var r = running(s.id());
            if (r.date("leavesOn") != null) throw Problem.conflict("You gave notice already.");
            set(r.id(), Map.of("leavesOn", leaves(r, s.today())), "notice given by the customer");
            db.execute("UPDATE subscriptions.subscription SET end_reason = ? WHERE id = ?::uuid", reason, s.id());
            settle(s);
            return null;
        });
        return true;
    }

    private void back(Rec r) {
        set(r.id(), new HashMap<>(java.util.Collections.singletonMap("leavesOn", null)), "notice taken back");
        var life = lives.getObject();
        var s = life.lock(r.link("subscriptionId"), null);
        if (s.is("TRIAL", "ACTIVE") && s.atEnd().equals("END")) life.keep(s);
    }

    /** When it keeps going after all, the notice is gone too. */
    void kept(UUID subscription) { db.execute("UPDATE subscriptions.term SET leaves_on = NULL WHERE subscription_id = ?::uuid AND state = 'ACTIVE'", subscription); }

    /** The last paid period is the one with the last day of the contract in it. */
    private void settle(Sub s) {
        var r = running(s.id());
        if (r == null) return;
        if (s.is("ENDED")) {
            set(r.id(), Map.of("state", "ENDED"), "the subscription ended");
            return;
        }
        var leaves = r.date("leavesOn");
        if (leaves != null) {
            boolean last = s.end() == null ? !leaves.isAfter(s.today()) : !leaves.isAfter(s.end());
            if (last && !Objects.equals(s.atEnd(), "END")) lives.getObject().stop(s, true, false, null, reason(s));
            return;
        }
        int renew = ((Number) r.get("renewMonths")).intValue();
        var until = r.date("endsOn");
        if (renew == 0 || !until.isBefore(s.today())) return;
        int rounds = 1;
        while (until.plusMonths((long) renew * rounds).isBefore(s.today())) rounds++;
        set(r.id(), Map.of("endsOn", until.plusMonths((long) renew * rounds)), "goes on for " + renew * rounds + " more months");
    }

    private String reason(Sub s) {
        var known = db.fetchSingle("SELECT end_reason FROM subscriptions.subscription WHERE id = ?::uuid", s.id()).get(0, String.class);
        return known == null ? OVER : known;
    }

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("""
                SELECT s.id FROM subscriptions.term t JOIN subscriptions.subscription s ON s.id = t.subscription_id WHERE t.state = 'ACTIVE' AND NOT s.test AND s.archived_at IS NULL
                   AND (s.state = 'ENDED' OR t.leaves_on IS NOT NULL AND s.at_end <> 'END' AND t.leaves_on <= coalesce(s.period_end, ?::date) OR t.leaves_on IS NULL AND t.renew_months > 0 AND t.ends_on < ?::date) ORDER BY s.id""", today, today).getValues(0, UUID.class)) settle(lives.getObject().lock(id, null));
    }
}
