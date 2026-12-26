package com.modulyard.platform.internal;

import com.modulyard.platform.Actor;
import java.util.UUID;

public interface ActorLookup {
    /** What this person may do in this company right now. */
    Actor actor(UUID userId, UUID companyId, UUID sessionId);
}
