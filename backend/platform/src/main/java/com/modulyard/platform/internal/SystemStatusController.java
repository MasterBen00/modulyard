package com.modulyard.platform.internal;

import java.util.List;
import org.jooq.DSLContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows that the browser, backend, database and local services are connected. */
@RestController
class SystemStatusController {

    record Database(String version, int migrations) {}

    record SystemStatus(Database database, List<ServiceProbe.Result> services) {}

    private final DSLContext db;
    private final ServiceProbe services;

    SystemStatusController(DSLContext db, ServiceProbe services) {
        this.db = db;
        this.services = services;
    }

    @GetMapping("/api/system/status")
    SystemStatus status() {
        var database = db.resultQuery("""
                SELECT split_part(current_setting('server_version'), ' ', 1),
                       (SELECT count(*)::int FROM platform.flyway_schema_history
                         WHERE success AND version IS NOT NULL)
                """).fetchSingle(row -> new Database(row.get(0, String.class), row.get(1, Integer.class)));
        return new SystemStatus(database, services.check());
    }
}
