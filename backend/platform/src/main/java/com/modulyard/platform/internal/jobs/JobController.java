package com.modulyard.platform.internal.jobs;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.access.PlatformModule;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows background work that is waiting or has failed. */
@RestController
@RequestMapping("/api/jobs")
class JobController {

    record View(UUID id, String kind, String person, String status, int attempts, String error, OffsetDateTime createdAt, OffsetDateTime nextTryAt) {}

    private final DSLContext db;

    JobController(DSLContext db) {
        this.db = db;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<View> list() {
        Actor.current().require(PlatformModule.MANAGE_JOBS);
        return db.resultQuery("""
                SELECT j.id, j.kind, u.name, j.status, j.attempts, left(j.error, 500), j.created_at, CASE WHEN j.status = 'waiting' THEN j.run_at END
                  FROM platform.job j LEFT JOIN platform.app_user u ON u.id = j.user_id
                 WHERE j.company_id = ?::uuid AND j.status <> 'done' ORDER BY j.status = 'failed' DESC, j.id DESC LIMIT 200
                """, Actor.current().companyId()).fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                        r.get(4, Integer.class), r.get(5, String.class), r.get(6, OffsetDateTime.class), r.get(7, OffsetDateTime.class)));
    }

    @PostMapping("/{id}/retry")
    @Transactional
    public void retry(@PathVariable UUID id) {
        Actor.current().require(PlatformModule.MANAGE_JOBS);
        if (db.execute("""
                UPDATE platform.job SET status = 'waiting', attempts = 0, run_at = now(), finished_at = NULL
                 WHERE id = ?::uuid AND company_id = ?::uuid AND status = 'failed'""", id, Actor.current().companyId()) == 0) throw Problem.notFound();
    }
}
