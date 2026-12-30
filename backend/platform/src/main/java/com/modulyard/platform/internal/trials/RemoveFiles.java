package com.modulyard.platform.internal.trials;

import com.modulyard.platform.Jobs;
import com.modulyard.platform.internal.files.FileStore;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Deletes the files of a copy that was removed. */
@Component
class RemoveFiles implements Jobs.Handler<RemoveFiles.Payload> {

    static final String KIND = "trial.remove-files";
    record Payload(UUID target) {}

    private final FileStore files;
    private final DSLContext db;
    private final TransactionTemplate transaction;

    RemoveFiles(FileStore files, DSLContext db, TransactionTemplate transaction) {
        this.files = files;
        this.db = db;
        this.transaction = transaction;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        boolean there = Boolean.TRUE.equals(transaction.execute(t -> {
            db.execute("SELECT set_config('modulyard.worker', 'on', true)");
            return db.fetchOne("SELECT 1 FROM platform.company WHERE id = ?::uuid LIMIT 1", payload.target()) != null;
        }));
        if (there) throw new IllegalStateException("This company still exists, so its files stay");
        files.each(payload.target(), page -> {
            page.forEach(f -> files.delete(payload.target(), f));
            return true;
        });
    }
}
