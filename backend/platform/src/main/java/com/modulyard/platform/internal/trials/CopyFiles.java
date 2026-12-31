package com.modulyard.platform.internal.trials;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.internal.files.FileStore;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Gives the copy its own files, so nothing done there can touch the real ones. Runs in the real company. */
@Component
class CopyFiles implements Jobs.Handler<CopyFiles.Payload> {

    static final String KIND = "trial.copy-files";
    record Payload(UUID target) {}

    private final FileStore files;
    private final DSLContext db;
    private final TransactionTemplate transaction;

    CopyFiles(FileStore files, DSLContext db, TransactionTemplate transaction) {
        this.files = files;
        this.db = db;
        this.transaction = transaction;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        var source = Actor.current().requireCompany();
        files.each(source, page -> {
            // Removed in the meantime: nothing to do any more.
            List<UUID> twins = transaction.execute(t -> db.fetchOne("SELECT 1 FROM platform.company WHERE id = ?::uuid AND trial_of = ?::uuid LIMIT 1", payload.target(), source) == null ? null
                    : db.fetch("SELECT platform.twin(f, ?::uuid) FROM unnest(?::uuid[]) WITH ORDINALITY x(f, n) ORDER BY n", payload.target(), page.toArray(UUID[]::new)).getValues(0, UUID.class));
            if (twins == null) return false;
            for (int i = 0; i < twins.size(); i++) files.copy(source, page.get(i), payload.target(), twins.get(i));
            return true;
        });
    }
}
