package com.modulyard.documents.internal;

import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.PaperText;
import com.modulyard.platform.ScannedText;
import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Recognises the words in pictures and in pages that are only a picture. It takes long, so it has its own place in the queue. */
@Component
class ReadScan implements Jobs.Handler<ReadText.Payload>, Daily {

    static final String KIND = "long.documents_scan";
    static final int MOST_PAGES = 100, LETTERS_OF_A_PAGE = 20, OLD_ONES_A_DAY = 200;
    private static final long MOST_NANOS = 6 * 60 * 1_000_000_000L;

    private final Background background;
    private final ScannedText scanner;
    private final PaperText papers;
    private final Access access;
    private final DSLContext db;
    private final Jobs jobs;

    ReadScan(Background background, ScannedText scanner, PaperText papers, Access access, DSLContext db, @Lazy Jobs jobs) {
        this.background = background;
        this.scanner = scanner;
        this.papers = papers;
        this.access = access;
        this.db = db;
        this.jobs = jobs;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<ReadText.Payload> payloadType() { return ReadText.Payload.class; }

    @Override
    public void run(ReadText.Payload payload) throws IOException {
        var work = background.take(payload.version(), "text_state");
        if (work == null) return;
        String text;
        try {
            text = work.kind().equals("pdf") ? papers.scans(work.content(), MOST_PAGES, MOST_NANOS) : scanner.read(work.content());
        } catch (IOException e) {
            LoggerFactory.getLogger(ReadScan.class).info("No words recognised in version {}: {}", work.version(), e.getMessage());
            text = "";
        }
        var found = text.replace("\u0000", "");
        background.done(db -> {
            db.execute("UPDATE documents.version_text SET text = left(btrim(text || E'\\n\\n' || ?, E' \\n'), ?::integer) WHERE version_id = ?::uuid", found, TextReader.MOST_LETTERS, work.version());
            db.execute("UPDATE documents.version SET text_state = 'READY', scanned = true WHERE id = ?::uuid", work.version());
        });
    }

    /** Files from before text recognition was there, a few each morning. */
    @Override
    public void run(LocalDate today) {
        if (!scanner.ready()) return;
        access.asModule(() -> {
            db.fetch("""
                    UPDATE documents.version SET text_state = 'WAITING' WHERE id IN (SELECT v.id FROM documents.version v JOIN documents.version_text t ON t.version_id = v.id
                     WHERE NOT v.scanned AND (v.text_state = 'NONE' AND v.kind = ANY(?::text[]) OR v.text_state = 'READY' AND v.kind = 'pdf' AND length(t.text) < ?) ORDER BY v.id DESC LIMIT ?) RETURNING id""",
                    Kinds.SCANS.toArray(String[]::new), LETTERS_OF_A_PAGE, OLD_ONES_A_DAY).forEach(r -> jobs.add(KIND, new ReadText.Payload(r.get(0, UUID.class))));
            return null;
        });
    }
}
