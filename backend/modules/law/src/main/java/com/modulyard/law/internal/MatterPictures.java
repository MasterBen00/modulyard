package com.modulyard.law.internal;

import static com.modulyard.law.internal.LawTypes.VIEW;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.RecordScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MatterPictures {
    record Pictured(List<UUID> ids) {}

    private final DSLContext db;
    MatterPictures(DSLContext db) { this.db = db; }

    // Even a role with full view scope gets only pictures of the matters it can see.
    @PostMapping("/api/files/pictures/law.matter")
    @Transactional(readOnly = true)
    Map<UUID, UUID> pictures(@RequestBody Pictured request) {
        var actor = Actor.current();
        var scope = RecordScope.forOwner("m", actor.require(VIEW), actor.userId());
        if (request.ids() == null || request.ids().size() > 2000) throw Problem.invalid("Ask for at most 2000 matters.");
        if (request.ids().isEmpty()) return Map.of();
        var parameters = new ArrayList<Object>();
        parameters.add(request.ids().toArray(UUID[]::new));
        parameters.addAll(scope.parameters());
        return db.resultQuery("""
                SELECT DISTINCT ON (m.id) m.id, f.id FROM law.matter m
                JOIN platform.stored_file f ON f.company_id = m.company_id AND f.record_id = m.id
                WHERE f.record_type = 'law.matter' AND m.id = ANY(?::uuid[]) AND f.content_type IN ('image/png', 'image/jpeg', 'image/webp', 'image/gif')
                """ + scope.sql() + " ORDER BY m.id, f.id DESC", parameters.toArray())
                .fetchMap(r -> r.get(0, UUID.class), r -> r.get(1, UUID.class));
    }
}
