package com.modulyard.projects.internal;

import com.modulyard.platform.BoughtFor;
import com.modulyard.projects.Projects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Purchases for a project carry its label, so their bills count as its costs. */
@Component
class ProjectBuying implements BoughtFor {

    private final DSLContext db;

    ProjectBuying(DSLContext db) { this.db = db; }

    @Override public Kind kind() { return Kind.PROJECT; }
    @Override public String type() { return Projects.PROJECT; }
    @Override public String title() { return "Project"; }
    @Override public UUID label(UUID id) { return one("cost_centre_id", id); }
    @Override public UUID person(UUID id) { return one("manager_id", id); }

    private UUID one(String column, UUID id) { return db.fetchSingle("SELECT " + column + " FROM projects.project WHERE id = ?::uuid", id).get(0, UUID.class); }
}
