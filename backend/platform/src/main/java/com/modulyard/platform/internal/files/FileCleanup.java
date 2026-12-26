package com.modulyard.platform.internal.files;

import com.modulyard.platform.Jobs;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Deletes the contents after the removal is saved, so a failed request never loses a file. */
@Component
class FileCleanup implements Jobs.Handler<FileCleanup.Payload> {

    static final String KIND = "file_cleanup";

    record Payload(UUID companyId, UUID fileId) {}

    private final FileStore store;

    FileCleanup(FileStore store) {
        this.store = store;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }
    @Override public void run(Payload payload) { store.delete(payload.companyId(), payload.fileId()); }
}
