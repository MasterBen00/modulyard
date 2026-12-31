package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Gatherers;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Component
class CheckImport implements Jobs.Handler<Importer.Payload> {

    static final String KIND = "long.import-check";
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final TransactionTemplate row;
    private final JsonMapper json;
    private final Importer importer;
    private final RecordFields fields;
    private final Records records;

    CheckImport(DSLContext db, TransactionTemplate transaction, JsonMapper json, Importer importer, RecordFields fields, Records records) {
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.importer = importer;
        this.fields = fields;
        this.records = records;
        this.row = new TransactionTemplate(transaction.getTransactionManager());
        this.row.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Importer.Payload> payloadType() { return Importer.Payload.class; }

    @Override
    public void run(Importer.Payload payload) {
        var id = payload.runId();
        var worker = UUID.randomUUID();
        var run = transaction.execute(s -> {
            var waiting = importer.lock(id);
            if (!waiting.status().equals("checking")) return null;
            db.execute("UPDATE platform.import_run SET check_worker = ?::uuid, next_row = 0, problems = '[]' WHERE id = ?::uuid", worker, id);
            return waiting;
        });
        if (run == null) return;
        var kinds = importer.kinds(run.type());
        var keys = transaction.execute(s -> new ImportKeys(db, fields.type(run.type()).table(), kinds));
        var nameField = fields.type(run.type()).nameField();
        var seen = new HashSet<ImportKeys.Key>();
        var numbers = new HashMap<ImportCheck.Series, Long>();
        var names = new HashSet<String>();
        var batches = Importer.groups(run).entrySet().stream().gather(Gatherers.windowFixed(50)).iterator();
        while (batches.hasNext()) {
            var batch = batches.next();
            var problems = new ArrayList<Map<String, Object>>();
            var called = new ArrayList<String>();
            transaction.executeWithoutResult(outer -> {
                outer.setRollbackOnly();
                for (var group : batch) {
                    var check = new ImportCheck(numbers, names);
                    try {
                        seen.addAll(row.execute(s -> check.during(() -> {
                            var created = importer.create(run, group.getValue(), kinds);
                            var found = keys.of(created);
                            for (var key : found) if (seen.contains(key)) throw keys.repeated(key);
                            var record = records.get(run.type(), created);
                            called.clear();
                            for (var field : List.of(nameField, "code")) {
                                if (record.get(field) instanceof String text) called.add(ImportCheck.name(run.type(), text));
                            }
                            return found;
                        })));
                        check.keepNumbers();
                        names.addAll(called);
                    } catch (Problem problem) {
                        problems.addAll(Importer.problems(group.getValue(), problem, kinds));
                    }
                }
            });
            boolean last = !batches.hasNext();
            int next = last ? run.rows().size() : batch.getLast().getKey() + 1;
            int saved = transaction.execute(s -> db.execute("""
                    UPDATE platform.import_run SET next_row = ?, problems = problems || ?::jsonb, status = ?
                     WHERE id = ?::uuid AND check_worker = ?::uuid AND status = 'checking'
                    """, next, json.writeValueAsString(problems), last ? "checked" : "checking", id, worker));
            if (saved == 0) return;
        }
    }
}
