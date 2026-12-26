package com.modulyard.platform.internal.trials;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.records.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.exception.DataAccessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Makes, compares and removes copies of the current company. Only for its owners. */
@Service
class Trials {

    record Copy(UUID id, String name, OffsetDateTime madeAt) {}
    record Line(String key, String module, String title, String about, Field.Kind kind, Figure.Better better, BigDecimal real, BigDecimal copy) {}
    static final int MOST = 3;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Insights> insights;
    private final ActorLookup people;
    private final Jobs jobs;
    private final History history;

    Trials(DSLContext db, TransactionTemplate transaction, ObjectProvider<Insights> insights, ActorLookup people, Jobs jobs, History history) {
        this.db = db;
        this.transaction = transaction;
        this.insights = insights;
        this.people = people;
        this.jobs = jobs;
        this.history = history;
    }

    private static Actor owner() {
        var actor = Actor.current();
        actor.requireCompany();
        if (!actor.everything() || actor.userId() == null) throw Problem.notAllowed("Only an owner can try things in a copy of the company.");
        return actor;
    }

    List<Copy> all() {
        var me = owner();
        return transaction.execute(t -> db.resultQuery("SELECT id, name, trial_at FROM platform.company WHERE trial_of = ?::uuid AND trial_by = ?::uuid ORDER BY trial_at DESC", me.companyId(), me.userId())
                .fetch(r -> new Copy(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class))));
    }

    UUID make(String name) {
        var me = owner();
        if (name == null || name.isBlank() || name.strip().length() > 100) throw Problem.invalidField("name", "Give the copy a name of at most 100 characters.");
        var target = UUID.randomUUID();
        try {
            // Everything is read as it was at one moment, while others go on working.
            var moment = new TransactionTemplate(java.util.Objects.requireNonNull(transaction.getTransactionManager()));
            moment.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            moment.executeWithoutResult(t -> {
                var real = db.fetchSingle("SELECT trial_of, now() FROM platform.company WHERE id = ?::uuid FOR NO KEY UPDATE", me.companyId());
                if (real.get(0) != null) throw Problem.conflict("This is a copy already. Go back to the real company first.");
                if (all().size() >= MOST) throw Problem.conflict("You have " + MOST + " copies already. Remove one first.");
                db.execute("SELECT platform.copy_company(?::uuid, ?, ?::uuid)", target, name.strip(), me.userId());
                history.add("company", me.companyId(), "copied to try something");
                jobs.add(CopyFiles.KIND, new CopyFiles.Payload(target));
            });
        } catch (DataAccessException e) {
            throw busy(e);
        }
        return target;
    }

    void remove(UUID id) {
        var me = owner();
        mine(id);
        try {
            transaction.executeWithoutResult(t -> {
                db.execute("SELECT platform.remove_trial(?::uuid, ?::uuid)", id, me.userId());
                jobs.add(RemoveFiles.KIND, new RemoveFiles.Payload(id));
            });
        } catch (DataAccessException e) {
            throw busy(e);
        }
    }

    /** Somebody was writing for longer than we want to wait. */
    private static RuntimeException busy(DataAccessException e) {
        return List.of("55P03", "40P01", "40001").contains(e.sqlState()) ? Problem.conflict("Others are working in the app right now. Please try again in a moment.") : e;
    }

    private Copy mine(UUID id) { return all().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow(Problem::notFound); }

    /** The same figures for the same days, in the real company and in the copy. */
    List<Line> compare(UUID id, LocalDate from, LocalDate to) {
        var me = owner();
        mine(id);
        if (from == null || to == null || to.isBefore(from) || from.plusYears(5).isBefore(to)) throw Problem.invalidField("to", "Choose at most five years, with the first day before the last.");
        var period = new Figure.Period(from, to);
        var real = values(period);
        Map<String, BigDecimal> copy;
        try (var ignored = Actor.enter(people.actor(me.userId(), id, me.sessionId()))) {
            copy = values(period);
        }
        var lines = new ArrayList<Line>();
        insights.stream().forEach(i -> i.figures().forEach(f -> {
            if (real.containsKey(f.key()) || copy.containsKey(f.key())) lines.add(new Line(f.key(), i.module(), f.title(), f.about(), f.kind(), f.better(), real.get(f.key()), copy.get(f.key())));
        }));
        return lines;
    }

    private Map<String, BigDecimal> values(Figure.Period period) {
        return transaction.execute(t -> {
            var found = new LinkedHashMap<String, BigDecimal>();
            var off = Actor.current().modulesOff();
            insights.stream().filter(i -> !off.contains(i.module())).forEach(i -> i.figures().forEach(f -> { if (Actor.current().can(f.permission())) found.put(f.key(), f.of(period)); }));
            return found;
        });
    }
}
