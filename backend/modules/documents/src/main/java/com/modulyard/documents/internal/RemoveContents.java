package com.modulyard.documents.internal;

import com.modulyard.platform.FileContents;
import com.modulyard.platform.Jobs;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Deletes contents after their rows are gone, so a failed request never loses a file. */
@Component
class RemoveContents implements Jobs.Handler<RemoveContents.Payload> {

    static final String KIND = "documents_remove";

    record Payload(UUID company, List<UUID> files) {}

    private final FileContents files;

    RemoveContents(FileContents files) {
        this.files = files;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }
    @Override public void run(Payload payload) { payload.files().forEach(file -> files.delete(payload.company(), file)); }
}
