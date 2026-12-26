package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Pipelines, their stages, and what a deal needs before it may enter one. */
@Component
class Pipelines {

    /** @param column in crm.stage; @param field in a deal */
    record Need(String column, String field, String title) {}

    static final List<Need> NEEDS = List.of(new Need("needs_value", "value", "Value"), new Need("needs_expected_on", "expectedOn", "Expected on"), new Need("needs_person", "personId", "Person to talk to"),
            new Need("needs_next_step", "nextStep", "Next step"), new Need("needs_competitors", "competitors", "Competitors"), new Need("needs_interest", "interestId", "Interested in"));

    record Stage(UUID id, UUID pipeline, String label, int position, BigDecimal chance, boolean archived, List<Need> needs) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;

    Pipelines(DSLContext db, ObjectProvider<Records> records) {
        this.db = db;
        this.records = records;
    }

    private static final String STAGES = "SELECT s.id, s.pipeline_id, s.label, s.position, s.chance, s.archived_at IS NOT NULL OR p.archived_at IS NOT NULL, "
            + String.join(", ", NEEDS.stream().map(n -> "s." + n.column()).toList()) + " FROM crm.stage s JOIN crm.pipeline p ON p.id = s.pipeline_id WHERE ";

    private static Stage stage(org.jooq.Record r) {
        var needs = new ArrayList<Need>();
        for (int i = 0; i < NEEDS.size(); i++) if (r.get(6 + i, Boolean.class)) needs.add(NEEDS.get(i));
        return new Stage(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, BigDecimal.class), r.get(5, Boolean.class), needs);
    }

    /** @return null when it does not exist */
    Stage stage(UUID id) {
        return db.resultQuery(STAGES + "s.id = ?::uuid", id).fetchOne(Pipelines::stage);
    }

    /** The stages in use, first to last. */
    List<Stage> stages(UUID pipeline) {
        return db.resultQuery(STAGES + "s.pipeline_id = ?::uuid AND s.archived_at IS NULL ORDER BY s.position, s.id", pipeline).fetch(Pipelines::stage);
    }

    /** Everything asked for on the way to a stage, so skipping one does not skip its questions. */
    List<Need> needsUpTo(Stage stage) {
        return stages(stage.pipeline()).stream().filter(s -> s.position() < stage.position() || s.id().equals(stage.id())).flatMap(s -> s.needs().stream()).distinct().toList();
    }

    /** @param pipeline or null for the company's first one, which is made when there is none yet */
    Stage first(UUID pipeline) {
        if (pipeline == null) start();
        var found = db.resultQuery(STAGES + "s.archived_at IS NULL AND p.archived_at IS NULL AND (?::uuid IS NULL OR p.id = ?::uuid) ORDER BY p.position, p.id, s.position, s.id LIMIT 1", pipeline, pipeline).fetchOne(Pipelines::stage);
        if (found == null) throw Problem.invalidField("stageId", "Add a pipeline with stages first.");
        return found;
    }

    /** A pipeline, sources and reasons to begin with. Does nothing once there is a pipeline, even an archived one. */
    void start() {
        if (db.fetchOne("SELECT 1 FROM crm.pipeline LIMIT 1") != null) return;
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('crm.start ' || ?::text, 0))", Actor.current().requireCompany().toString());
        if (db.fetchOne("SELECT 1 FROM crm.pipeline LIMIT 1") != null) return;
        Actor.withModuleRights(() -> {
            var all = records.getObject();
            var pipeline = all.create(PIPELINE, Map.of("name", "Sales"));
            all.create(STAGE, Map.of("pipelineId", pipeline, "label", "New", "chance", 10));
            all.create(STAGE, Map.of("pipelineId", pipeline, "label", "Talking", "chance", 30));
            all.create(STAGE, Map.of("pipelineId", pipeline, "label", "Offer sent", "chance", 60, "needsValue", true, "needsExpectedOn", true));
            all.create(STAGE, Map.of("pipelineId", pipeline, "label", "Agreeing", "chance", 80, "needsNextStep", true));
            for (var name : List.of("Website", "Email", "Referral", "Phone call", "Event")) all.create(SOURCE, Map.of("name", name));
            for (var name : List.of("Best price", "Best fit", "Trusted us")) all.create(REASON, Map.of("name", name, "kind", "WON"));
            for (var name : List.of("Too expensive", "Chose a competitor", "No budget", "No answer", "Duplicate")) all.create(REASON, Map.of("name", name, "kind", "LOST"));
            return null;
        });
    }

    void checkPipeline(Draft draft) {
        if (draft.get("position") == null) draft.set("position", db.fetchSingle("SELECT coalesce(max(position), 0) + 1 FROM crm.pipeline").get(0, Integer.class));
        draft.setIfEmpty("idleDays", 14);
        int days = (Integer) draft.get("idleDays");
        if (days < 0 || days > 365) draft.problem("idleDays", "Use between 0 and 365. With 0 nobody is told.");
    }

    /** The full name of each stage starts with its pipeline. */
    void renameStages(Rec pipeline) {
        for (var id : db.fetch("SELECT id FROM crm.stage WHERE pipeline_id = ?::uuid AND name <> ? || ' / ' || label ORDER BY id", pipeline.id(), pipeline.text("name")).getValues(0, UUID.class)) {
            var stage = db.fetchSingle("SELECT label FROM crm.stage WHERE id = ?::uuid", id).get(0, String.class);
            records.getObject().set(STAGE, id, Map.of("name", pipeline.text("name") + " / " + stage), "pipeline renamed");
        }
    }

    void checkStage(Draft draft) {
        if (draft.link("pipelineId") == null) return;
        var pipeline = db.fetchOne("SELECT name FROM crm.pipeline WHERE id = ?::uuid", draft.link("pipelineId"));
        if (pipeline == null) return;
        if (!draft.isNew() && !draft.before().get("pipelineId").equals(draft.get("pipelineId"))) draft.problem("pipelineId", "A stage stays in its pipeline. Add a new stage to the other one.");
        draft.set("name", pipeline.get(0) + " / " + draft.text("label"));
        if (draft.get("position") == null) draft.set("position", db.fetchSingle("SELECT coalesce(max(position), 0) + 1 FROM crm.stage WHERE pipeline_id = ?::uuid", draft.link("pipelineId")).get(0, Integer.class));
        draft.setIfEmpty("chance", BigDecimal.ZERO);
        percent(draft, "chance");
    }

    static void percent(Draft draft, String field) {
        var value = draft.number(field);
        if (value != null && (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0)) draft.problem(field, "Use between 0 and 100.");
    }

    void archiveStage(Rec stage) { refuseWithOpenDeals("stage_id", stage.id(), "this stage"); }
    void archivePipeline(Rec pipeline) { refuseWithOpenDeals("pipeline_id", pipeline.id(), "this pipeline"); }

    private void refuseWithOpenDeals(String column, UUID id, String what) {
        int open = db.fetchSingle("SELECT count(*) FROM crm.deal WHERE " + column + " = ?::uuid AND state = 'OPEN'", id).get(0, Integer.class);
        if (open > 0) throw Problem.conflict("There " + (open == 1 ? "is 1 open deal" : "are " + open + " open deals") + " in " + what + ". Move or close them first.");
    }

    void order(UUID pipeline, List<UUID> ids) {
        var now = stages(pipeline);
        if (ids == null || ids.size() != now.size() || !java.util.Set.copyOf(now.stream().map(Stage::id).toList()).equals(java.util.Set.copyOf(ids))) throw Problem.conflict("The stages changed meanwhile. Reload and try again.");
        var values = new LinkedHashMap<UUID, Integer>();
        for (int i = 0; i < ids.size(); i++) values.put(ids.get(i), i + 1);
        values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> records.getObject().set(STAGE, e.getKey(), Map.of("position", e.getValue()), "changed"));
    }
}
