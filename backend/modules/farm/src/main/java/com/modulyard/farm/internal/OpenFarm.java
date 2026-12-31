package com.modulyard.farm.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The page behind the code on a box: which field it grew on, and what was done there. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/farm/{company}/{key}")
class OpenFarm {

    record Step(LocalDate day, String kind) {}
    record Page(String company, String note, String crop, String variety, String about, boolean photo, String field, boolean organic, LocalDate sownOn, LocalDate day, LocalDate bestBefore, String number, Boolean waited, List<Step> steps) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Settings settings;
    private final Throttle throttle;
    private final FileContents files;

    OpenFarm(DSLContext db, TransactionTemplate transaction, Company.Current companies, Settings settings, Throttle throttle, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.settings = settings;
        this.throttle = throttle;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("farm page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'farm' = ANY(modules_off) LIMIT 1") == null || !settings.get().pageOpen()) throw Problem.notFound();
                return work.get();
            });
        }
    }

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, () -> {
            var s = settings.get();
            var r = db.fetchOne("SELECT c.name, c.variety, c.about, c.photo IS NOT NULL, f.name, coalesce(f.organic_since <= p.sown_on, false), p.sown_on, h.day, h.best_before, h.number, p.id, p.harvest_from FROM farm.harvest h JOIN farm.planting p ON p.id = h.planting_id JOIN farm.crop c ON c.id = p.crop_id JOIN farm.field f ON f.id = p.field_id WHERE h.key = ?::uuid", key);
            if (r == null) throw Problem.notFound();
            var zone = companies.get().timeZone();
            // Which goods were used stays with the farm. That the wait after a spray was kept is shown.
            var waited = db.fetchOne("SELECT 1 FROM farm.task t WHERE t.planting_id = ?::uuid AND t.kind = 'SPRAY' AND t.state = 'DONE' AND (t.done_at AT TIME ZONE ?)::date <= ?::date LIMIT 1", r.get(10), zone.getId(), r.get(7)) == null ? null : Boolean.TRUE;
            var steps = db.fetch("SELECT DISTINCT (t.done_at AT TIME ZONE ?)::date, t.kind FROM farm.task t WHERE t.planting_id = ?::uuid AND t.state = 'DONE' AND t.kind IN ('SOIL', 'SOW', 'FERTILISE', 'SPRAY', 'WATER', 'WEED', 'PRUNE') AND (t.done_at AT TIME ZONE ?)::date <= ?::date ORDER BY 1, 2 LIMIT 40", zone.getId(), r.get(10), zone.getId(), r.get(7))
                    .map(t -> new Step(t.get(0, LocalDate.class), t.get(1, String.class)));
            return new Page(companies.get().name(), s.note(), r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), s.showField() ? r.get(4, String.class) : null, r.get(5, Boolean.class), r.get(6, LocalDate.class), r.get(7, LocalDate.class), r.get(8, LocalDate.class), r.get(9, String.class), waited, steps);
        }));
    }
    @GetMapping("/photo")
    ResponseEntity<InputStreamResource> photo(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var f = db.fetchOne("SELECT f.id, f.content_type FROM farm.harvest h JOIN farm.planting p ON p.id = h.planting_id JOIN farm.crop c ON c.id = p.crop_id JOIN platform.stored_file f ON f.id = c.photo WHERE h.key = ?::uuid", key);
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
}
