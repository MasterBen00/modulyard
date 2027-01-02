package com.modulyard.platform.internal.insight;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.Company;
import com.modulyard.platform.Together;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.internal.records.Types;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Careful;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The morning summary, the health check and the undo page, made from what every module adds. */
@RestController
class InsightController {

    private static final Logger LOG = LoggerFactory.getLogger(InsightController.class);
    private static final int IN_SUMMARY = 5;

    /** @param more true when there are more than {@link Watch#MOST}; @param failed it could not be looked up, which is not the same as nothing wrong */
    record Result(String key, String module, String title, Watch.Kind kind, String why, int count, boolean more, boolean failed, List<Watch.Finding> findings) {}
    record Change(String type, String typeTitle, UUID id, String name, String did, OffsetDateTime at, String who, String action, String text, List<String> also) {}

    private final List<Insights> modules;
    private final Map<String, Undo> undos = new LinkedHashMap<>();
    private final Company.Current companies;
    private final Careful careful;
    private final DSLContext db;
    private final Types types;
    private final Records records;
    private final Together together;
    private final ActorLookup actors;

    InsightController(ObjectProvider<Insights> modules, Company.Current companies, Careful careful, DSLContext db, Types types, Records records, Together together, ActorLookup actors) {
        this.modules = modules.stream().toList();
        this.modules.forEach(m -> m.undos().forEach(u -> undos.put(u.type(), u)));
        this.companies = companies;
        this.careful = careful;
        this.db = db;
        this.types = types;
        this.records = records;
        this.together = together;
        this.actors = actors;
    }

    @GetMapping("/api/morning")
    List<Result> morning() { return look(false, IN_SUMMARY, Set.of()).stream().filter(r -> r.count() > 0 || r.failed()).toList(); }

    @GetMapping("/api/morning/focus")
    List<Result> focus(@RequestParam List<String> keys) {
        if (keys.isEmpty() || keys.size() > 12) throw Problem.invalid("Choose between one and twelve checks.");
        return look(false, Watch.MOST, Set.copyOf(keys));
    }

    record Assignment(UUID assigneeId, LocalDate dueOn) {}

    @PostMapping("/api/morning/focus/{key}/{id}/task")
    void assign(@PathVariable String key, @PathVariable UUID id, @RequestBody Assignment assignment) {
        var actor = Actor.current();
        var watch = modules.stream().flatMap(module -> module.watches().stream())
                .filter(candidate -> candidate.key().equals(key) && candidate.recordType() != null && candidate.kind() != Watch.Kind.CHECK)
                .findFirst().orElseThrow(Problem::notFound);
        actor.require(watch.permission());
        records.get(watch.recordType(), id);
        if (assignment.assigneeId() == null) throw Problem.invalidField("assigneeId", "Choose who will follow up.");
        if (assignment.dueOn() == null) throw Problem.invalidField("dueOn", "Choose a due date.");
        var active = careful.read(() -> watch.find().apply(companies.get().today()).stream().anyMatch(finding -> id.equals(finding.recordId())));
        if (!active) throw Problem.conflict("This exception is no longer in the queue. Refresh to see what changed.");
        actors.checkAssignee(records, watch.recordType(), id, assignment.assigneeId());
        together.followUp(watch.recordType(), id, key, watch.title(), assignment.assigneeId(), assignment.dueOn());
    }

    @GetMapping("/api/health-check")
    List<Result> health() { return look(true, Watch.MOST, Set.of()); }

    private List<Result> look(boolean checks, int most, Set<String> keys) {
        var actor = Actor.current();
        actor.requireCompany();
        var results = new ArrayList<Result>();
        // Once for all of them, and not once for each of nearly two hundred checks.
        var today = companies.get().today();
        for (var module : modules) for (var watch : module.watches()) {
            if (keys.isEmpty() ? watch.queueOnly() : !keys.contains(watch.key())) continue;
            var scope = actor.scopeOf(watch.permission()).orElse(null);
            boolean scopedQueue = !keys.isEmpty() && watch.recordType() != null;
            if ((watch.kind() == Watch.Kind.CHECK) != checks || scope == null || !scopedQueue && scope != Scope.ALL) continue;
            List<Watch.Finding> found = List.of();
            boolean failed = false;
            // Each on its own, so one that fails does not hide the others.
            try {
                found = scopedQueue ? careful.read(() -> attachFollowUps(watch, watch.find().apply(today))) : shared(actor.requireCompany(), watch, today);
            } catch (RuntimeException e) {
                LOG.warn("{} could not be looked up", watch.key(), e);
                failed = true;
            }
            results.add(new Result(watch.key(), module.module(), watch.title(), watch.kind(), watch.why(), found.size(), found.size() >= Watch.MOST, failed, found.subList(0, Math.min(most, found.size()))));
        }
        results.sort(java.util.Comparator.comparing(Result::kind));
        return results;
    }

    /**
     * Everybody who may see all records gets the same answer. When a whole company starts its day at the same moment, each check is made once
     * and not once for every person, who would otherwise wait for each other. Nothing is kept: who asks after the answer is there gets a new one.
     */
    private List<Watch.Finding> shared(UUID company, Watch watch, LocalDate today) {
        var mine = new CompletableFuture<List<Watch.Finding>>();
        var key = new Asked(company, watch.key(), today);
        var theirs = asked.putIfAbsent(key, mine);
        if (theirs != null) {
            try {
                return theirs.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException known ? known : e;
            }
        }
        try {
            var found = careful.read(() -> watch.find().apply(today));
            mine.complete(found);
            return found;
        } catch (Throwable e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            asked.remove(key, mine);
        }
    }

    private record Asked(UUID company, String watch, LocalDate today) {}
    private final Map<Asked, CompletableFuture<List<Watch.Finding>>> asked = new ConcurrentHashMap<>();

    private List<Watch.Finding> attachFollowUps(Watch watch, List<Watch.Finding> findings) {
        if (findings.isEmpty()) return findings;
        var ids = findings.stream().map(Watch.Finding::recordId).toArray(UUID[]::new);
        var tasks = db.fetch("""
                SELECT t.record_id, t.id, u.name, t.due_on
                  FROM platform.record_task t JOIN platform.app_user u ON u.id = t.assignee_id
                 WHERE t.record_type = ? AND t.followup_key = ? AND t.done_at IS NULL AND t.record_id = ANY(?::uuid[])
                """, watch.recordType(), watch.key(), ids).intoMap(r -> r.get(0, UUID.class),
                r -> new Watch.FollowUp(r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class)));
        return findings.stream().map(f -> new Watch.Finding(f.text(), f.link(), f.recordId(), tasks.get(f.recordId()))).toList();
    }

    /** What was done to records in the last two weeks and how it can be taken back. @param mine only what this person did */
    @GetMapping("/api/undo")
    @Transactional(readOnly = true)
    public List<Change> undo(@RequestParam(defaultValue = "true") boolean mine) {
        var actor = Actor.current();
        actor.requireCompany();
        var changes = new ArrayList<Change>();
        for (var row : db.fetch("""
                SELECT * FROM (SELECT DISTINCT ON (h.record_type, h.record_id) h.record_type, h.record_id, h.action, h.created_at, u.name FROM platform.record_history h LEFT JOIN platform.app_user u ON u.id = h.user_id
                 WHERE h.created_at > now() - interval '14 days' AND (NOT ? OR h.user_id = ?::uuid) ORDER BY h.record_type, h.record_id, h.id DESC) x ORDER BY created_at DESC LIMIT 300""", mine, actor.userId())) {
            var key = row.get(0, String.class);
            var type = types.all().stream().filter(t -> t.key().equals(key)).findFirst().orElse(null);
            if (type == null || !actor.can(key + ".view")) continue;
            var step = step(type, row.get(1, UUID.class));
            if (step == null) continue;
            changes.add(new Change(key, type.title(), row.get(1, UUID.class), step.name, row.get(2, String.class), row.get(3, OffsetDateTime.class), row.get(4, String.class), step.step.action(), step.step.text(), step.step.also()));
            if (changes.size() == 60) break;
        }
        return changes;
    }

    private record Named(String name, Undo.Step step) {}

    /** Null when there is nothing to take back, such as for a draft. */
    private Named step(RecordType type, UUID id) {
        com.modulyard.platform.records.Rec record;
        try {
            record = records.get(type.key(), id);
        } catch (Problem e) {
            return null;
        }
        var name = String.valueOf(record.get(type.nameField()));
        if (record.archived()) return new Named(name, Actor.current().can(type.key() + ".archive") ? Undo.Step.by("restore", "It was archived. It comes back as it was.") : Undo.Step.never("It was archived. Ask someone who may restore it."));
        var undo = undos.get(type.key());
        var step = undo == null ? null : undo.step().apply(record);
        if (step == null || step.action() == null) return step == null ? null : new Named(name, step);
        var action = type.actions().stream().filter(a -> a.key().equals(step.action())).findFirst().orElseThrow();
        if (!action.available().test(record)) return null;
        return new Named(name, Actor.current().can(action.permission()) ? step : Undo.Step.never("Your role does not include this. Ask someone who may do it."));
    }

    @PostMapping("/api/undo/{type}/{id}")
    @Transactional
    public void undo(@PathVariable String type, @PathVariable UUID id) {
        var step = step(types.get(type), id);
        if (step == null || step.step.action() == null) throw Problem.conflict(step == null ? "There is nothing to undo here any more. Reload to see what changed." : step.step.text());
        if (step.step.action().equals("restore")) records.archive(type, id, false);
        else records.act(type, id, step.step.action());
    }
}
