package com.modulyard.platform.internal;

import java.io.File;
import java.util.List;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shows that the browser, backend, database and local services are connected. Whoever watches this address hears of trouble by its answer: 503 when the
 * files are away or the disk is nearly full. Without mail or the PDF maker people can go on.
 */
@RestController
class SystemStatusController {

    record Database(String version, int migrations) {}

    /** @param room whether the disk has at least 1 GB left */
    record SystemStatus(Database database, List<ServiceProbe.Result> services, boolean room) {}

    /** A full disk stops all work, and making room takes a person some time. */
    private static final long LEAST = 1L << 30;

    private final DSLContext db;
    private final ServiceProbe services;

    SystemStatusController(DSLContext db, ServiceProbe services) {
        this.db = db;
        this.services = services;
    }

    @GetMapping("/api/system/status")
    ResponseEntity<SystemStatus> status() {
        var database = db.resultQuery("""
                SELECT split_part(current_setting('server_version'), ' ', 1),
                       (SELECT count(*)::int FROM platform.flyway_schema_history
                         WHERE success AND version IS NOT NULL)
                """).fetchSingle(row -> new Database(row.get(0, String.class), row.get(1, Integer.class)));
        var status = new SystemStatus(database, services.check(), room());
        return ResponseEntity.status(status.room() && status.services().stream().allMatch(s -> s.ready() || !s.name().equals("files")) ? 200 : 503).body(status);
    }

    /** In Docker the containers share the disk of the server, so what is left here is left for the database and the files too. */
    private static boolean room() {
        long free = new File("/").getUsableSpace();
        // Some systems do not say.
        return free <= 0 || free >= LEAST;
    }

    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1m}", fixedDelayString = "1h")
    void watch() {
        if (!room()) LoggerFactory.getLogger(SystemStatusController.class).error("The disk has less than 1 GB left. When it is full, nothing can be saved. Make room, or give the server a larger disk.");
    }
}
