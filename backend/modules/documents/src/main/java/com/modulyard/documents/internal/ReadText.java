package com.modulyard.documents.internal;

import com.modulyard.platform.Jobs;
import com.modulyard.platform.ScannedText;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Takes the text out of a new file, so it can be searched. */
@Component
class ReadText implements Jobs.Handler<ReadText.Payload> {

    static final String KIND = "documents_text";
    private static final long MOST_MILLIS = 20_000;

    record Payload(UUID version) {}

    private final Background background;
    private final ScannedText scanner;
    private final Jobs jobs;

    ReadText(Background background, ScannedText scanner, @Lazy Jobs jobs) {
        this.background = background;
        this.scanner = scanner;
        this.jobs = jobs;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) throws IOException {
        var work = background.take(payload.version(), "text_state");
        if (work == null) return;
        String text;
        try {
            text = TextReader.read(work.kind(), work.content(), MOST_MILLIS);
        } catch (IOException e) {
            // The file itself is the problem, so trying again would not help.
            LoggerFactory.getLogger(ReadText.class).info("No text from version {}: {}", work.version(), e.getMessage());
            background.done(db -> db.execute("UPDATE documents.version SET text_state = 'FAILED' WHERE id = ?::uuid", work.version()));
            return;
        }
        boolean scan = work.kind().equals("pdf") && scanner.ready() && com.modulyard.platform.PaperText.hasScans(work.content(), ReadScan.MOST_PAGES);
        background.done(db -> {
            db.execute("UPDATE documents.version_text SET text = ? WHERE version_id = ?::uuid", text, work.version());
            if (scan) jobs.add(ReadScan.KIND, new Payload(work.version()));
            else db.execute("UPDATE documents.version SET text_state = 'READY' WHERE id = ?::uuid", work.version());
        });
    }
}
