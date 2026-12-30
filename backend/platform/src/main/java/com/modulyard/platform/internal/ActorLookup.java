package com.modulyard.platform.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.util.UUID;

public interface ActorLookup {
    /** What this person may do in this company right now. */
    Actor actor(UUID userId, UUID companyId, UUID sessionId);

    /** Checks whether someone can open the record of a proposed task. Call before starting a transaction. */
    default void checkAssignee(Records records, String type, UUID id, UUID assignee) {
        var recipient = actor(assignee, Actor.current().requireCompany(), null);
        try (var ignored = Actor.enter(recipient)) {
            if (recipient.companyId() == null) throw Problem.notFound();
            records.get(type, id);
        } catch (Problem problem) {
            if (problem.status() != 403 && problem.status() != 404) throw problem;
            throw Problem.invalidField("assigneeId", "Choose someone who can open this record.");
        }
    }
}
