package com.modulyard.platform;

import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Work to do later. A job is saved with the change that caused it, so neither can be lost alone. */
@Component
public class Jobs {

    /**
     * Does one kind of job. A job can run again after a crash, so running it twice must be harmless.
     */
    public interface Handler<T> {
        String kind();
        Class<T> payloadType();
        void run(T payload) throws Exception;
    }

    private final DSLContext db;
    private final JsonMapper json;

    Jobs(DSLContext db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String kind, Object payload) {
        addAt(kind, payload, java.time.OffsetDateTime.now());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void addAt(String kind, Object payload, java.time.OffsetDateTime when) {
        var actor = Actor.find();
        db.execute("INSERT INTO platform.job (company_id, user_id, kind, payload, run_at) VALUES (?::uuid, ?::uuid, ?, ?::jsonb, ?::timestamptz)",
                actor.map(Actor::companyId).orElse(null), actor.map(Actor::userId).orElse(null),
                kind, json.writeValueAsString(payload), when);
    }
}
