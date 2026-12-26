package com.modulyard.reports.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Dashboard.Widget;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.reports.ReportRunner;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** One ready-made dashboard for each module, and the ones people make. */
@RestController
@RequestMapping("/api/dashboards")
class Dashboards {

    /** @param key the module's name, or the id; @param ready made by a module, so it cannot be changed, only copied */
    record View(String key, String name, boolean ready, boolean mine, String owner, boolean shared, int version, List<Widget> widgets) {}
    record Change(@NotBlank(message = "Enter a name.") @Size(max = 80, message = "Use at most 80 characters.") String name, boolean shared, @NotNull @Size(max = 24, message = "Use at most 24 parts.") List<Widget> widgets, int version) {}

    private final List<Insights> modules;
    private final ReportRunner reports;
    private final Figures figures;
    private final DSLContext db;
    private final JsonMapper json;

    Dashboards(ObjectProvider<Insights> modules, ReportRunner reports, Figures figures, DSLContext db, JsonMapper json) {
        this.modules = modules.stream().filter(m -> m.dashboard() != null).toList();
        this.reports = reports;
        this.figures = figures;
        this.db = db;
        this.json = json;
    }

    /** The ready-made ones leave out what this person may not see. */
    @GetMapping
    @Transactional(readOnly = true)
    public List<View> all() {
        var me = Actor.current().userId();
        Actor.current().requireCompany();
        var allowed = reports.all().stream().map(ReportRunner.View::key).collect(Collectors.toSet());
        var all = new ArrayList<View>();
        for (var m : modules) {
            var widgets = m.dashboard().widgets().stream().filter(w -> w.kind().equals("REPORT") ? allowed.contains(w.report()) : figures.allowed(w.figure())).toList();
            if (!widgets.isEmpty()) all.add(new View(m.module(), m.dashboard().title(), true, false, null, true, 0, widgets));
        }
        db.fetch("SELECT d.id, d.name, d.owner_id, u.name, d.shared, d.version, d.widgets::text FROM reports.dashboard d JOIN platform.app_user u ON u.id = d.owner_id WHERE d.owner_id = ?::uuid OR d.shared ORDER BY lower(d.name), d.id", me)
                .forEach(r -> all.add(new View(r.get(0).toString(), r.get(1, String.class), false, r.get(2, UUID.class).equals(me), r.get(3, String.class), r.get(4, Boolean.class), r.get(5, Integer.class), List.of(json.readValue(r.get(6, String.class), Widget[].class)))));
        return all;
    }

    private View one(UUID id) { return all().stream().filter(v -> v.key().equals(id.toString())).findFirst().orElseThrow(Problem::notFound); }

    @PostMapping
    @Transactional
    public View add(@Valid @RequestBody Change change) {
        check(change);
        return one(db.fetchSingle("INSERT INTO reports.dashboard (company_id, name, owner_id, shared, widgets) VALUES (?::uuid, ?, ?::uuid, ?, ?::jsonb) RETURNING id",
                Actor.current().requireCompany(), change.name().strip(), Actor.current().userId(), change.shared(), json.writeValueAsString(change.widgets())).get(0, UUID.class));
    }

    @PutMapping("/{id}")
    @Transactional
    public View change(@PathVariable UUID id, @Valid @RequestBody Change change) {
        if (!one(id).mine()) throw Problem.notAllowed("This dashboard belongs to somebody else. Make your own copy instead.");
        check(change);
        if (db.execute("UPDATE reports.dashboard SET name = ?, shared = ?, widgets = ?::jsonb, version = version + 1, changed_at = now() WHERE id = ?::uuid AND version = ?",
                change.name().strip(), change.shared(), json.writeValueAsString(change.widgets()), id, change.version()) == 0) throw Problem.conflict("This dashboard was changed in another window. Reload it first.");
        return one(id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void remove(@PathVariable UUID id) {
        if (!one(id).mine()) throw Problem.notAllowed("Only the owner of this dashboard can remove it.");
        db.execute("DELETE FROM reports.dashboard WHERE id = ?::uuid", id);
    }

    private static void check(Change change) {
        if (change.shared()) Actor.current().require(ReportsModule.SHARE);
        for (var w : change.widgets()) {
            boolean right = w.width() >= 1 && w.width() <= 4 && w.height() >= 1 && w.height() <= 3 && w.kind() != null && switch (w.kind()) {
                case "NUMBER", "TARGET" -> w.figure() != null;
                case "TREND" -> w.figure() != null && List.of("LINE", "BAR").contains(String.valueOf(w.look()));
                case "REPORT" -> w.report() != null && Builder.LOOKS.contains(String.valueOf(w.look()));
                default -> false;
            };
            if (!right) throw Problem.invalid("A part of this dashboard is not complete.");
        }
    }
}
