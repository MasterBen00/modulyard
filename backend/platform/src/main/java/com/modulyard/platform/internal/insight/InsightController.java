package com.modulyard.platform.internal.insight;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.Company;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.internal.records.Types;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Careful;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    InsightController(ObjectProvider<Insights> modules, Company.Current companies, Careful careful, DSLContext db, Types types, Records records) {
        this.modules = modules.stream().toList();
        this.modules.forEach(m -> m.undos().forEach(u -> undos.put(u.type(), u)));
        this.companies = companies;
        this.careful = careful;
        this.db = db;
        this.types = types;
        this.records = records;
    }

    @GetMapping("/api/morning")
    List<Result> morning() { return look(false, IN_SUMMARY).stream().filter(r -> r.count() > 0 || r.failed()).toList(); }

    @GetMapping("/api/health-check")
    List<Result> health() { return look(true, Watch.MOST); }

    private List<Result> look(boolean checks, int most) {
        var actor = Actor.current();
        actor.requireCompany();
        var results = new ArrayList<Result>();
        for (var module : modules) for (var watch : module.watches()) {
            if ((watch.kind() == Watch.Kind.CHECK) != checks || !actor.scopeOf(watch.permission()).equals(java.util.Optional.of(Scope.ALL))) continue;
            List<Watch.Finding> found = List.of();
            boolean failed = false;
            // Each on its own, so one that fails does not hide the others.
            try {
                found = careful.read(() -> watch.find().apply(companies.get().today()));
            } catch (RuntimeException e) {
                LOG.warn("{} could not be looked up", watch.key(), e);
                failed = true;
            }
            results.add(new Result(watch.key(), module.module(), watch.title(), watch.kind(), watch.why(), found.size(), found.size() >= Watch.MOST, failed, found.subList(0, Math.min(most, found.size()))));
        }
        results.sort(java.util.Comparator.comparing(Result::kind));
        return results;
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
