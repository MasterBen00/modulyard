package com.modulyard.platform;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** When people have no time, such as on leave. Each module that knows gives one bean. It says only when, never why. Needs a transaction. */
public interface Busy {

    record Span(UUID person, OffsetDateTime from, OffsetDateTime to) {}

    List<Span> between(Collection<UUID> people, OffsetDateTime from, OffsetDateTime to);
}
