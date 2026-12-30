package com.modulyard.delivery.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DispatchExceptions {
    record Row(UUID id, String number, String recipient, String kind, String reason, OffsetDateTime at, UUID route, String routeNumber) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Access access;

    DispatchExceptions(DSLContext db, Company.Current companies, Access access) {
        this.db = db;
        this.companies = companies;
        this.access = access;
    }

    @GetMapping("/api/delivery/exceptions")
    @Transactional(readOnly = true)
    public List<Row> open() {
        Actor.current().require(DeliveryTypes.PLAN);
        var jobs = access.limit("delivery.job.view");
        var routes = Actor.current().can("delivery.route.view") ? access.limit("delivery.route.view") : new Access.Limit(" AND false", List.of());
        var args = new ArrayList<Object>();
        args.add(companies.get().timeZone().getId());
        args.addAll(jobs.values());
        args.addAll(routes.values());
        return db.resultQuery("""
                WITH open_jobs AS (
                    SELECT t.id, t.number, t.recipient, t.state, t.failed_because, t.route_id, t.updated_at,
                           (CASE WHEN t.window_to IS NULL THEN (t.date + 1)::timestamp
                                 ELSE t.date + t.window_to::time END) AT TIME ZONE ? AS due_at
                      FROM delivery.job t WHERE t.archived_at IS NULL AND t.state IN ('NEW','PLANNED','OUT','FAILED') %s
                ), visible_routes AS (
                    SELECT t.id, t.number FROM delivery.route t WHERE t.archived_at IS NULL %s
                )
                SELECT j.id, j.number, j.recipient, CASE WHEN j.state = 'FAILED' THEN 'FAILED' ELSE 'OVERDUE' END,
                       CASE WHEN j.state = 'FAILED' THEN j.failed_because END,
                       CASE WHEN j.state = 'FAILED' THEN coalesce(a.at, j.updated_at) ELSE j.due_at END,
                       r.id, r.number
                  FROM open_jobs j LEFT JOIN LATERAL (
                      SELECT a.route_id, a.at FROM delivery.attempt a WHERE a.job_id = j.id AND a.result = 'FAILED'
                       ORDER BY a.at DESC, a.id DESC LIMIT 1
                  ) a ON j.state = 'FAILED'
                  LEFT JOIN visible_routes r ON r.id = coalesce(j.route_id, a.route_id)
                 WHERE j.state = 'FAILED' OR j.due_at < now()
                 ORDER BY 6, j.id LIMIT 100
                """.formatted(jobs.sql(), routes.sql()), args.toArray())
                .fetch(r -> new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                        r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, UUID.class), r.get(7, String.class)));
    }
}
