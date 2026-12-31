package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
class TransferController {

    record Export(List<String> fields, Records.Query query, boolean excel) {}
    record Uploaded(UUID id, List<String> headers, List<List<String>> firstRows, int rowCount, Map<String, String> suggested, String source, Map<String, String> fixed, boolean together, List<String> extra) {}
    /**
     * @param mapping  column number to field name
     * @param source   the software the file comes from, see {@link com.modulyard.platform.MoveIn}
     * @param fixed    field name to what every row gets
     * @param together whether all rows make one record
     */
    record Start(Map<Integer, String> mapping, String source, Map<String, String> fixed, boolean together) {}
    record Status(UUID id, String recordType, String fileName, String status, int rowCount, int nextRow, int added, int right, JsonNode problems) {}

    private final Records records;
    private final RecordFields fields;
    private final DSLContext db;
    private final JsonMapper json;
    private final Jobs jobs;
    private final Importer importer;
    private final MoveIns moves;

    TransferController(Records records, RecordFields fields, DSLContext db, JsonMapper json, Jobs jobs, Importer importer, MoveIns moves) {
        this.moves = moves;
        this.records = records;
        this.fields = fields;
        this.db = db;
        this.json = json;
        this.jobs = jobs;
        this.importer = importer;
    }

    @PostMapping("/api/records/{type}/export")
    void export(@PathVariable String type, @RequestBody Export export, jakarta.servlet.http.HttpServletResponse response) throws IOException {
        Actor.current().require(type + ".export");
        var visible = fields.visible(type);
        var chosen = export.fields() == null || export.fields().isEmpty() ? visible.stream().filter(Field::inList).toList()
                : export.fields().stream().map(name -> visible.stream().filter(f -> f.name().equals(name) && f.kind() != Field.Kind.LINES).findFirst()
                        .orElseThrow(() -> Problem.invalid("This list has no field called " + name + "."))).toList();
        var q = export.query() == null ? Records.Query.all() : export.query();
        var wanted = new Records.Query(q.search(), q.filters() == null ? List.of() : q.filters(), q.sort(), q.archived(), 0, 1);
        if (records.find(type, wanted).total() > 200_000) throw Problem.invalid("Export at most 200,000 rows at a time. Add a filter first.");
        // Written here first. Somebody with a slow line does not hold the database, and a problem on the way is an answer and not half a file.
        var file = Files.createTempFile("export", null);
        try {
            try (var out = new java.io.BufferedOutputStream(Files.newOutputStream(file))) {
                records.groupsOf(type, wanted, groups -> {
                    try {
                        Tables.write(export.excel(), chosen.stream().map(Field::title).toList(), () -> groups.hasNext() ? groups.next().stream().map(row -> cells(chosen, row)).toList() : List.of(), out);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
            }
            response.setContentType(export.excel() ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv;charset=UTF-8");
            response.setContentLengthLong(Files.size(file));
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(type.replace('.', '-') + (export.excel() ? ".xlsx" : ".csv")).build().toString());
            Files.copy(file, response.getOutputStream());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static List<Object> cells(List<Field> chosen, com.modulyard.platform.records.Rec row) {
        var cells = new java.util.ArrayList<Object>();
        for (var f : chosen) cells.add(f.kind() == Field.Kind.LINK ? row.labels().get(f.name())
                : f.kind() == Field.Kind.YES_NO && row.get(f.name()) != null ? (row.yes(f.name()) ? "Yes" : "No") : row.get(f.name()));
        return cells;
    }

    @PostMapping("/api/imports/{type}")
    @Transactional
    public Uploaded upload(@PathVariable String type, @RequestParam MultipartFile file, @RequestParam(required = false) String source) throws IOException {
        var actor = Actor.current();
        actor.require(type + ".create");
        if (!fields.type(type).creatable()) throw Problem.notAllowed("These records are created by the system.");
        var name = String.valueOf(file.getOriginalFilename());
        var rows = Tables.read(name, file.getBytes());
        if (rows.size() < 2) throw Problem.invalidField("file", "The file needs a heading row and at least one more row.");
        var headers = rows.getFirst().stream().map(String::strip).toList();
        var data = rows.subList(1, rows.size());
        var id = db.fetchSingle("""
                INSERT INTO platform.import_run (company_id, user_id, record_type, file_name, headers, rows, row_count)
                VALUES (?::uuid, ?::uuid, ?, ?, ?::text[], ?::jsonb, ?) RETURNING id
                """, actor.companyId(), actor.userId(), type, name, headers.toArray(String[]::new), json.writeValueAsString(data), data.size()).get(0, UUID.class);
        var suggested = new LinkedHashMap<String, String>();
        var used = new HashSet<String>();
        var titles = importable(type);
        for (int i = 0; i < headers.size(); i++) for (var field : titles.entrySet()) {
            if (plain(field.getValue()).equals(plain(headers.get(i))) && !suggested.containsKey(String.valueOf(i)) && used.add(field.getKey())) suggested.put(String.valueOf(i), field.getKey());
        }
        var from = source == null || source.isEmpty() ? moves.guess(type, headers, titles.keySet(), suggested.size()) : moves.from(type, source);
        return new Uploaded(id, headers, data.subList(0, Math.min(5, data.size())), data.size(), from.map(f -> MoveIns.match(f, headers, titles.keySet())).orElse(suggested),
                from.map(com.modulyard.platform.MoveIn.From::key).orElse(null), from.map(com.modulyard.platform.MoveIn.From::fixed).orElse(Map.of()), from.map(com.modulyard.platform.MoveIn.From::together).orElse(false),
                extra(type).stream().filter(titles::containsKey).toList());
    }

    /** An empty file with the headings we know, to fill in with a spreadsheet program. */
    @GetMapping("/api/imports/{type}/empty.xlsx")
    @Transactional(readOnly = true)
    public void empty(@PathVariable String type, jakarta.servlet.http.HttpServletResponse response) throws IOException {
        Actor.current().require(type + ".create");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + type.replace('.', '-') + "-to-fill-in.xlsx\"");
        Tables.write(true, List.copyOf(new java.util.LinkedHashSet<>(importable(type).values())), List::of, response.getOutputStream());
    }

    /** Names to titles. Fields inside lines are called "lines.quantity". */
    private Map<String, String> importable(String type) {
        var all = new LinkedHashMap<String, String>();
        var visible = fields.visible(type).stream().toList();
        var extra = extra(type);
        visible.stream().filter(f -> (!f.readOnly() || extra.contains(f.name())) && f.kind() != Field.Kind.LINES).forEach(f -> all.put(f.name(), f.title()));
        var lists = visible.stream().filter(f -> !f.readOnly() && f.kind() == Field.Kind.LINES).toList();
        for (var list : lists) for (var f : list.lines()) if (!f.readOnly() && (f.viewPermission() == null || Actor.current().can(f.viewPermission()))) all.put(list.name() + "." + f.name(), f.title());
        if (!lists.isEmpty()) all.put(Importer.SAME, "Number");
        return all;
    }

    private java.util.Set<String> extra(String type) {
        return moves.extra(type).map(com.modulyard.platform.MoveIn.Extra::fields).orElseGet(java.util.Set::of);
    }

    private static String plain(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    @PostMapping("/api/imports/run/{id}/start")
    @Transactional
    public void start(@PathVariable UUID id, @RequestBody Start body) {
        prepare(id, body, "running", Importer.KIND);
    }

    @PostMapping("/api/imports/run/{id}/check")
    @Transactional
    public void check(@PathVariable UUID id, @RequestBody Start body) {
        prepare(id, body, "checking", CheckImport.KIND);
    }

    @PostMapping("/api/imports/run/{id}/import-right")
    @Transactional
    public void importRight(@PathVariable UUID id) {
        var run = importer.lock(id);
        Actor.current().require(run.type() + ".create");
        if (!run.status().equals("checked")) throw Problem.conflict("Check the file first.");
        db.execute("UPDATE platform.import_run SET status = 'running', next_row = 0 WHERE id = ?::uuid", id);
        jobs.add(Importer.KIND, new Importer.Payload(id));
    }

    private void prepare(UUID id, Start body, String status, String job) {
        var run = importer.lock(id);
        Actor.current().require(run.type() + ".create");
        if (!run.status().equals("uploaded")) throw Problem.conflict("This import has already started.");
        var names = importable(run.type()).keySet();
        var fixed = body.fixed() == null ? Map.<String, String>of() : body.fixed();
        if (fixed.containsKey(Importer.SAME) || !names.containsAll(fixed.keySet())) throw Problem.invalid("This list does not have one of these fields.");
        if (body.together() && !names.contains(Importer.SAME)) throw Problem.invalid("Only records with lines can be made from many rows.");
        if (body.mapping() == null || body.mapping().isEmpty()) throw Problem.invalid("Match at least one column.");
        if (!names.containsAll(body.mapping().values()) || new HashSet<>(body.mapping().values()).size() != body.mapping().size()) {
            throw Problem.invalid("Match each field to one column only.");
        }
        if (body.mapping().keySet().stream().anyMatch(column -> column < 0 || column >= run.columns())) throw Problem.invalid("Match columns from this file.");
        db.execute("UPDATE platform.import_run SET status = ?, mapping = ?::jsonb, source = ?, fixed = ?::jsonb, together = ? WHERE id = ?::uuid",
                status, json.writeValueAsString(body.mapping()), body.source(), json.writeValueAsString(fixed), body.together(), id);
        jobs.add(job, new Importer.Payload(id));
    }

    @GetMapping("/api/imports/run/{id}")
    @Transactional(readOnly = true)
    public Status status(@PathVariable UUID id) {
        var status = db.resultQuery("""
                SELECT id, record_type, file_name,
                       CASE WHEN status = 'checking' AND EXISTS (
                           SELECT 1 FROM platform.job j WHERE j.company_id = i.company_id AND j.user_id = i.user_id
                             AND j.kind = ? AND j.status = 'failed' AND j.payload->>'runId' = i.id::text
                       ) THEN 'check_failed' ELSE status END,
                       row_count, next_row, cardinality(created_ids), greatest(0, next_row - jsonb_array_length(problems)), problems::text
                  FROM platform.import_run i WHERE id = ?::uuid AND user_id = ?::uuid
                """, CheckImport.KIND, id, Actor.current().userId()).fetchOne(r -> new Status(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                        r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, Integer.class), json.readTree(r.get(8, String.class))));
        if (status == null) throw Problem.notFound();
        return status;
    }

    /** The rows that were not added, with the reason, ready to correct and import again. */
    @GetMapping("/api/imports/run/{id}/problems.csv")
    void problems(@PathVariable UUID id, jakarta.servlet.http.HttpServletResponse response) throws IOException {
        var rows = importer.problemRows(id);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"rows-to-fix.csv\"");
        var waiting = new java.util.concurrent.atomic.AtomicReference<>(rows.subList(1, rows.size()));
        Tables.write(false, rows.getFirst().stream().map(String::valueOf).toList(), () -> waiting.getAndSet(List.of()), response.getOutputStream());
    }

    @PostMapping("/api/imports/run/{id}/undo")
    Map<String, Integer> undo(@PathVariable UUID id) {
        return Map.of("kept", importer.undo(id));
    }
}
