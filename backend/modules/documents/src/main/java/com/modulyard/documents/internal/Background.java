package com.modulyard.documents.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import java.io.IOException;
import java.util.UUID;
import java.util.function.Consumer;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** What the background work on one version shares. It works for the system, as the person who added the file may have lost access since. */
@Component
class Background {

    record Work(UUID version, String kind, byte[] content) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final FileContents files;
    private final Access access;

    Background(DSLContext db, TransactionTemplate transaction, FileContents files, Access access) {
        this.db = db;
        this.transaction = transaction;
        this.files = files;
        this.access = access;
    }

    /** @param state the column that says how far this work is; @return null when there is nothing left to do */
    Work take(UUID version, String state) throws IOException {
        var company = Actor.current().requireCompany();
        var row = transaction.execute(s -> access.asModule(() -> db.fetchOne("SELECT kind, file_id FROM documents.version WHERE id = ?::uuid AND " + state + " = 'WAITING'", version)));
        if (row == null) return null;
        try (var in = files.open(company, row.get(1, UUID.class))) {
            return new Work(version, row.get(0, String.class), in.readAllBytes());
        }
    }

    void done(Consumer<DSLContext> save) {
        transaction.executeWithoutResult(s -> access.asModule(() -> { save.accept(db); return null; }));
    }
}
