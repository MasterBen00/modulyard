package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** What the client of a project may see: the tasks and files somebody chose for them. They can approve work without an account. */
@RestController
class ClientPage {

    record Link(String url, String email, int tasks, int asked) {}
    record Send(boolean email) {}
    record File(UUID id, String name, long size, boolean shown) {}
    record Files(List<UUID> ids) {}
    /** @param ask null, ASKED, YES or CHANGES */
    record Task(UUID id, String name, String text, String state, LocalDate dueOn, boolean milestone, String ask, String note, List<File> files) {}
    record Page(String company, String project, LocalDate startsOn, LocalDate endsOn, List<Task> tasks) {}
    record Answer(String name, boolean yes, String note) {}

    private static final int LOOKS = 300, MOST = 300;

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final History history;
    private final Notifications notifications;
    private final FileContents contents;
    private final Throttle throttle;
    private final TransactionTemplate transaction;
    private final String webUrl;

    ClientPage(DSLContext db, Records records, Company.Current companies, Jobs jobs, History history, Notifications notifications, FileContents contents, Throttle throttle, TransactionTemplate transaction, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.history = history;
        this.notifications = notifications;
        this.contents = contents;
        this.throttle = throttle;
        this.transaction = transaction;
        this.webUrl = webUrl;
    }

    // ---- for staff

    private Link link(Rec project) {
        var key = db.fetchSingle("SELECT client_key FROM projects.project WHERE id = ?::uuid", project.id()).get(0, String.class);
        var n = db.fetchSingle("SELECT count(*)::integer, count(*) FILTER (WHERE client_answer = 'ASKED')::integer FROM projects.task WHERE project_id = ?::uuid AND client_sees AND archived_at IS NULL", project.id());
        return new Link(key == null ? null : address(key), email(project), n.get(0, Integer.class), n.get(1, Integer.class));
    }
    private String address(String key) { return webUrl + "/open/project/" + key; }
    private String email(Rec project) {
        var row = project.link("contactId") == null ? null : db.fetchOne("SELECT email FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL", project.link("contactId"));
        return row == null ? null : row.get(0, String.class);
    }
    private Rec mayShare(UUID id) {
        Actor.current().require(PROJECT + ".edit");
        var project = records.get(PROJECT, id);
        if (project.archived()) throw Problem.conflict("This project is archived.");
        return project;
    }

    @GetMapping("/api/projects/{id}/client")
    Link shown(@PathVariable UUID id) {
        return transaction.execute(t -> {
            Actor.current().require(PROJECT + ".edit");
            return link(records.get(PROJECT, id));
        });
    }

    /** Makes the address when there is none yet, and sends it when asked to. */
    @PostMapping("/api/projects/{id}/client")
    Link share(@PathVariable UUID id, @RequestBody Send send) {
        return transaction.execute(t -> {
            var project = mayShare(id);
            if (db.execute("UPDATE projects.project SET client_key = ? WHERE id = ?::uuid AND client_key IS NULL", Tokens.make(), id) == 1) history.add(PROJECT, id, "made a page for the client");
            var link = link(project);
            if (send.email()) {
                if (link.email() == null) throw Problem.conflict("The client of this project has no email address.");
                mail(link.email(), project.text("name"), "here you can follow our work on " + project.text("name") + ":", link.url());
                history.add(PROJECT, id, "sent the client their page");
            }
            return link;
        });
    }
    private void mail(String to, String project, String text, String url) {
        jobs.add(Email.KIND, new Email(to, project.replaceAll("\\s+", " "), "Hello,\n\n" + text + "\n\n" + url + "\n\n" + companies.get().name()));
    }

    @DeleteMapping("/api/projects/{id}/client")
    void stop(@PathVariable UUID id) {
        transaction.executeWithoutResult(t -> {
            mayShare(id);
            if (db.execute("UPDATE projects.project SET client_key = NULL WHERE id = ?::uuid AND client_key IS NOT NULL", id) == 1) history.add(PROJECT, id, "closed the page of the client");
        });
    }

    @GetMapping("/api/projects/tasks/{id}/client-files")
    List<File> files(@PathVariable UUID id) {
        return transaction.execute(t -> {
            records.get(TASK, id);
            return files(new UUID[] {id}, false).getOrDefault(id, List.of());
        });
    }

    @PutMapping("/api/projects/tasks/{id}/client-files")
    void choose(@PathVariable UUID id, @RequestBody Files files) {
        transaction.executeWithoutResult(t -> {
            Actor.current().require(TASK + ".edit");
            records.get(TASK, id);
            db.execute("DELETE FROM projects.client_file WHERE task_id = ?::uuid", id);
            var ids = files.ids() == null ? new UUID[0] : files.ids().toArray(UUID[]::new);
            db.execute("INSERT INTO projects.client_file (company_id, task_id, file_id) SELECT company_id, record_id, id FROM platform.stored_file WHERE record_type = ? AND record_id = ?::uuid AND id = ANY(?::uuid[])", TASK, id, ids);
            history.add(TASK, id, ids.length == 0 ? "shows the client no files" : "shows the client " + (ids.length == 1 ? "1 file" : ids.length + " files"));
        });
    }

    private Map<UUID, List<File>> files(UUID[] tasks, boolean onlyShown) {
        return db.fetch("SELECT f.record_id, f.id, f.name, f.size, c.file_id IS NOT NULL FROM platform.stored_file f LEFT JOIN projects.client_file c ON c.file_id = f.id AND c.task_id = f.record_id WHERE f.record_type = ? AND f.record_id = ANY(?::uuid[])" + (onlyShown ? " AND c.file_id IS NOT NULL" : "") + " ORDER BY f.name, f.id", TASK, tasks)
                .intoGroups(r -> r.get(0, UUID.class), r -> new File(r.get(1, UUID.class), r.get(2, String.class), r.get(3, Long.class), r.get(4, Boolean.class)));
    }

    /** The action "Ask the client to approve". */
    static Map<String, Object> asking() {
        var values = new HashMap<String, Object>(Map.of("clientSees", true, "clientAnswer", "ASKED"));
        values.put("clientNote", null);
        return values;
    }
    static void ask(DSLContext db, Records records, Jobs jobs, Company.Current companies, String webUrl, Rec task) {
        var p = db.fetchSingle("SELECT p.name, p.client_key, c.email FROM projects.project p LEFT JOIN contacts.contact c ON c.id = p.contact_id AND c.archived_at IS NULL WHERE p.id = ?::uuid", task.link("projectId"));
        if (p.get(1) == null) throw Problem.conflict("Make a page for the client first. You find it on the project.");
        records.set(TASK, task.id(), asking(), "asked the client to approve");
        if (p.get(2) != null) jobs.add(Email.KIND, new Email(p.get(2, String.class), "Please look at: " + task.text("name").replaceAll("\\s+", " "), "Hello,\n\nplease look at \"" + task.text("name") + "\" of " + p.get(0) + ", and tell us whether it is good:\n\n" + webUrl + "/open/project/" + p.get(1) + "\n\n" + companies.get().name()));
    }

    // ---- for the client

    private <T> T inside(String token, String action, HttpServletRequest request, Function<Rec, T> work) {
        throttle.use("projects " + action, request.getRemoteAddr(), LOOKS);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return transaction.execute(t -> {
                var row = db.fetchOne("SELECT id FROM projects.project WHERE client_key = ? AND archived_at IS NULL AND EXISTS (SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'projects' = ANY(modules_off))", token);
                if (row == null) throw Problem.notFound();
                return work.apply(records.get(PROJECT, row.get(0, UUID.class)));
            });
        }
    }

    @GetMapping("/api/open/projects/{token}")
    ResponseEntity<Page> page(@PathVariable String token, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").body(inside(token, "look", request, project -> {
            var rows = db.fetch("SELECT id, name, client_text, state, due_on, milestone, client_answer, client_note FROM projects.task WHERE project_id = ?::uuid AND client_sees AND archived_at IS NULL ORDER BY client_answer = 'ASKED' DESC NULLS LAST, state = 'DONE', due_on NULLS LAST, id LIMIT ?", project.id(), MOST);
            var files = files(rows.getValues(0, UUID.class).toArray(UUID[]::new), true);
            return new Page(companies.get().name(), project.text("name"), project.date("startsOn"), project.date("endsOn"), rows.map(r -> new Task(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                    r.get(4, LocalDate.class), r.get(5, Boolean.class), r.get(6, String.class), r.get(7, String.class), files.getOrDefault(r.get(0, UUID.class), List.of()))));
        }));
    }

    @PostMapping("/api/open/projects/{token}/tasks/{id}")
    void answer(@PathVariable String token, @PathVariable UUID id, @RequestBody Answer answer, HttpServletRequest request) {
        inside(token, "answer", request, project -> {
            var name = answer.name() == null ? "" : answer.name().strip().replaceAll("\\s+", " ");
            var note = answer.note() == null || answer.note().isBlank() ? null : answer.note().strip();
            if (name.isEmpty() || name.length() > 100) throw Problem.invalidField("name", "Enter your name.");
            if (!answer.yes() && note == null) throw Problem.invalidField("note", "Say what has to change.");
            if (note != null && note.length() > 5000) throw Problem.invalidField("note", "Use at most 5,000 characters.");
            // Two people may answer at once: the first one counts.
            if (db.fetchOne("SELECT 1 FROM projects.task WHERE id = ?::uuid AND project_id = ?::uuid AND client_sees AND archived_at IS NULL FOR UPDATE", id, project.id()) == null) throw Problem.notFound();
            var task = records.get(TASK, id);
            if (!task.is("clientAnswer", "ASKED")) throw Problem.conflict("This was answered already. Load the page again.");
            var values = new HashMap<String, Object>(Map.of("clientAnswer", answer.yes() ? "YES" : "CHANGES"));
            values.put("clientNote", note);
            records.set(TASK, id, values, (answer.yes() ? "approved by the client, " : "the client asks for changes, ") + name);
            var people = new ArrayList<>(task.lines("people").stream().map(p -> (UUID) p.get("userId")).toList());
            if (project.link("managerId") != null && !people.contains(project.link("managerId"))) people.add(project.link("managerId"));
            if (!people.isEmpty()) notifications.send(Notifications.Kind.ALERT, people, name + (answer.yes() ? " approved \"" : " asks for changes in \"") + task.text("name") + "\"", TASK, id);
            return null;
        });
    }

    @GetMapping("/api/open/projects/{token}/files/{id}")
    ResponseEntity<InputStreamResource> file(@PathVariable String token, @PathVariable UUID id, HttpServletRequest request) {
        return inside(token, "file", request, project -> {
            var f = db.fetchOne("SELECT f.name, f.size, f.company_id FROM platform.stored_file f JOIN projects.client_file c ON c.file_id = f.id AND c.task_id = f.record_id JOIN projects.task t ON t.id = f.record_id WHERE f.id = ?::uuid AND t.project_id = ?::uuid AND t.client_sees AND t.archived_at IS NULL", id, project.id());
            if (f == null) throw Problem.notFound();
            // Always saved, never opened in the page, whatever kind of file it is.
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(f.get(1, Long.class)).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.get(0, String.class), StandardCharsets.UTF_8).build().toString()).body(new InputStreamResource(contents.open(f.get(2, UUID.class), id)));
        });
    }
}
