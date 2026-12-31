package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.internal.files.FileStore;
import com.modulyard.platform.internal.jobs.JobWorker;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;

@Import(ImportCheckTest.WithFiles.class)
class ImportCheckTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired FileStore store;
    @Autowired Effects effects;

    @Test
    void aCheckRunsTheRealCreateAndLeavesTheNextNumberAndSideEffectsAlone() {
        var assets = new AssetsDesk(signUp("Check assets"));
        var owner = assets.owner;
        var company = owner.companyId();
        var first = assets.asset("First lathe");
        var number = assets.text(AssetsDesk.ASSET, first, "number");
        owner.post("/api/automations", Map.of("name", "Tell outside", "type", AssetsDesk.ASSET, "startsWhen", "CREATED",
                "conditions", List.of(), "action", "WEBHOOK", "settings", Map.of("address", "http://127.0.0.1:1/hook"), "active", true)).ok();
        var tables = List.of("assets.asset", "assets.assignment", "platform.record_history", "platform.stored_file", "platform.job", "platform.automation_run");
        var before = tables.stream().map(t -> count(company, t)).toList();
        var desk = new MoveDesk(owner, worker);
        var file = desk.upload(AssetsDesk.ASSET, "Asset name,Asset category,Serial number\nPreview lathe,Tools,L-2\nBroken lathe,Missing,L-3\n");
        var checked = desk.check(file, Map.of());
        assertThat(checked.get("status").asString()).isEqualTo("checked");
        assertThat(checked.get("right").asInt()).isEqualTo(1);
        assertThat(checked.get("nextRow").asInt()).isEqualTo(2);
        assertThat(checked.get("problems").toString()).contains("Missing");
        assertThat(effects.created.get()).isEqualTo(1);
        assertThat(tables.stream().map(t -> count(company, t)).toList()).isEqualTo(before);
        var files = new AtomicInteger();
        store.each(company, ids -> { files.addAndGet(ids.size()); return true; });
        assertThat(files.get()).isZero();

        var other = signUp("Other company");
        var path = MoveDesk.path(file);
        other.get(path).is(404);
        other.post(path + "/import-right").is(404);
        var numberOfNext = number.substring(0, number.lastIndexOf('-') + 1) + "0002";
        owner.post(path + "/import-right").ok();
        worker.runLong();
        assertThat(owner.get(path).ok().body().get("added").asInt()).isEqualTo(1);
        assertThat(desk.one(AssetsDesk.ASSET, "Preview lathe").get("values").get("number").asString()).isEqualTo(numberOfNext);
        assertThat(count(company, "platform.stored_file")).isEqualTo(1);
    }

    @Test
    void checksReportDuplicatesAcrossBatchesAndUseTheSameRowsToFixAsAnImport() {
        var owner = signUp("Check items");
        var desk = new MoveDesk(owner, worker);
        var csv = new StringBuilder("Name,Internal Reference,Product Category,Unit of Measure,Sales Price\n");
        IntStream.range(0, 50).forEach(i -> csv.append("Item ").append(i).append(",REF-").append(i).append(",Tables,Each,10\n"));
        csv.append("Same code,ref-0,Tables,Each,10\nBad price,NEW,Unused,Each,wrong\n");
        var file = desk.upload("catalogue.item", csv.toString());
        var checked = desk.check(file, Map.of());
        assertThat(checked.get("right").asInt()).isEqualTo(50);
        assertThat(checked.get("problems")).hasSize(2);
        assertThat(checked.get("problems").get(0).get("message").asString()).contains("Another record already has this.");
        var path = MoveDesk.path(file);
        var fix = new String(owner.download("GET", path + "/problems.csv", null).body(), StandardCharsets.UTF_8);
        assertThat(fix).contains("What to fix", "Same code", "Bad price");
        var company = owner.companyId();
        assertThat(count(company, "catalogue.item")).isZero();
        assertThat(everything().sql("SELECT count(*) FROM catalogue.category WHERE company_id = ? AND name IN ('Tables', 'Unused')").param(company).query(Integer.class).single()).isZero();
        var imported = desk.bring(desk.upload("catalogue.item", csv.toString()), Map.of());
        assertThat(imported.get("problems").findValuesAsString("row")).isEqualTo(checked.get("problems").findValuesAsString("row"));
    }

    @Test
    void aRowMayNameAnyRowAboveIt() {
        var owner = signUp("Check people");
        var desk = new MoveDesk(owner, worker);
        var csv = new StringBuilder("Name,Kind,Works at\nNorth Mill,ORGANISATION,\n");
        IntStream.range(0, 60).forEach(i -> csv.append("Person ").append(i).append(",PERSON,North Mill\n"));
        csv.append("Lost one,PERSON,South Mill\n");
        var file = desk.upload("contacts.contact", csv.toString());
        var checked = desk.check(file, Map.of());
        assertThat(checked.get("problems")).as(checked.get("problems").toString()).hasSize(1);
        assertThat(checked.get("problems").get(0).get("message").asString()).contains("South Mill");
        owner.post(MoveDesk.path(file) + "/import-right").ok();
        worker.runLong();
        assertThat(owner.get(MoveDesk.path(file)).ok().body().get("added").asInt()).isEqualTo(61);
        assertThat(desk.one("contacts.contact", "Person 59").get("values").get("organisationId").isNull()).isFalse();
    }

    private int count(UUID company, String table) {
        var except = table.equals("platform.job") ? " AND kind <> 'long.import-check'" : "";
        return everything().sql("SELECT count(*) FROM " + table + " WHERE company_id = ?" + except).param(company).query(Integer.class).single();
    }

    @TestConfiguration
    static class WithFiles {
        @Bean Effects importCheckEffects(Records records, RecordFiles files, Jobs jobs) { return new Effects(records, files, jobs); }
    }

    record Effects(Records records, RecordFiles files, Jobs jobs, AtomicInteger created) {
        Effects(Records records, RecordFiles files, Jobs jobs) { this(records, files, jobs, new AtomicInteger()); }

        @EventListener
        void added(RecordChanged change) {
            if (!change.created() || !change.type().equals(AssetsDesk.ASSET) || !records.get(change.type(), change.id()).text("name").equals("Preview lathe")) return;
            created.incrementAndGet();
            files.add(change.type(), change.id(), "note.txt", "A note".getBytes(StandardCharsets.UTF_8));
            jobs.add(Email.KIND, new Email("keeper@example.test", "A new asset", "A lathe arrived."));
        }
    }
}
