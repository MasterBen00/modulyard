package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Videos, pictures and files of courses, and what learners hand in. A file is sent and kept in parts, so a long video needs no
 * huge request, and jumping to its middle reads only the parts from there.
 */
@Component
class Files {

    record New(String name, long size) {}
    record Started(UUID id, int partSize, int parts) {}
    private record Stored(UUID id, UUID course, UUID enrolment, String name, String type, long size, int partSize, List<UUID> parts, boolean ready) {}

    static final int PART = 8 * 1024 * 1024;
    private static final long VIDEO = 1024L * 1024 * 1024, FILE = 100L * 1024 * 1024, HANDED_IN = 50L * 1024 * 1024;
    private static final int MOST_OF_LEARNER = 100;
    private static final String OFFICE = "application/vnd.openxmlformats-officedocument.";
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("mp4", "video/mp4"), Map.entry("m4v", "video/mp4"), Map.entry("webm", "video/webm"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"),
            Map.entry("pdf", "application/pdf"), Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"), Map.entry("docx", OFFICE + "wordprocessingml.document"), Map.entry("xlsx", OFFICE + "spreadsheetml.sheet"), Map.entry("pptx", OFFICE + "presentationml.presentation"),
            Map.entry("doc", "application/msword"), Map.entry("xls", "application/vnd.ms-excel"), Map.entry("ppt", "application/vnd.ms-powerpoint"), Map.entry("zip", "application/zip"));

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final FileContents contents;
    private final Progress progress;
    private final Access access;
    private final Jobs jobs;

    Files(DSLContext db, TransactionTemplate transaction, FileContents contents, Progress progress, Access access, Jobs jobs) {
        this.db = db;
        this.transaction = transaction;
        this.contents = contents;
        this.progress = progress;
        this.access = access;
        this.jobs = jobs;
    }

    // ---- sending. None of these may run inside a transaction, as the storage is slow.

    private static String ending(String name) { return name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : ""; }

    Started startForCourse(UUID course, New file) { return start(file, false, () -> { access.edit(COURSE, course); return new UUID[] {course, null}; }); }

    Started startForLearner(Who who, UUID enrolment, New file) {
        return start(file, true, () -> {
            if (!progress.lockMine(who, enrolment).active()) throw Problem.conflict("This course is finished, so you cannot hand in more.");
            if (db.fetchSingle("SELECT count(*)::int FROM learning.file WHERE enrolment_id = ?::uuid", enrolment).get(0, Integer.class) >= MOST_OF_LEARNER) throw Problem.conflict("You have sent too many files for this course. Ask your trainer.");
            return new UUID[] {null, enrolment};
        });
    }

    private Started start(New file, boolean learner, Supplier<UUID[]> place) {
        var name = Content.line(String.valueOf(file.name()).replaceAll("^.*[/\\\\]", ""), 200);
        var type = name == null ? null : TYPES.get(ending(name));
        if (type == null || (learner && type.startsWith("video/"))) throw Problem.invalidField("file", type == null ? "This kind of file is not accepted." : "Videos cannot be handed in. Write a link to it instead.");
        long most = learner ? HANDED_IN : type.startsWith("video/") ? VIDEO : FILE;
        if (file.size() < 1) throw Problem.invalidField("file", "This file is empty.");
        if (file.size() > most) throw Problem.invalidField("file", "This file is too large. Use at most " + most / 1024 / 1024 + " MB.");
        return transaction.execute(s -> {
            var to = place.get();
            var id = db.fetchSingle("INSERT INTO learning.file (company_id, course_id, enrolment_id, name, content_type, size, part_size, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?::uuid) RETURNING id",
                    Actor.current().requireCompany(), to[0], to[1], name, type, file.size(), PART, Actor.current().userId()).get(0, UUID.class);
            return new Started(id, PART, (int) ((file.size() + PART - 1) / PART));
        });
    }

    /** Parts come in order. One that is sent again after a lost answer is not stored twice. */
    void part(UUID id, int number, byte[] content, Supplier<Object> allowed) {
        var file = transaction.execute(s -> { allowed.get(); return find(id, false); });
        if (file.ready() || number < file.parts().size()) return;
        int count = (int) ((file.size() + file.partSize() - 1) / file.partSize());
        long expected = number == count - 1 ? file.size() - (long) number * file.partSize() : file.partSize();
        if (number != file.parts().size() || number >= count || content.length != expected) throw Problem.conflict("A part of this file is missing. Start again.");
        if (number == 0 && !looksRight(ending(file.name()), content)) throw Problem.invalidField("file", "The contents do not match the file name ending ." + ending(file.name()) + ".");
        var company = Actor.current().requireCompany();
        var part = UUID.randomUUID();
        contents.save(company, part, content, "application/octet-stream");
        boolean kept = Boolean.TRUE.equals(transaction.execute(s -> {
            var now = find(id, true);
            if (now.parts().size() != number) return false;
            db.execute("UPDATE learning.file SET parts = parts || ?::uuid, ready = ? WHERE id = ?::uuid", part, number == count - 1, id);
            return true;
        }));
        if (!kept) contents.delete(company, part);
    }

    private Stored find(UUID id, boolean lock) {
        var r = db.fetchOne("SELECT id, course_id, enrolment_id, name, content_type, size, part_size, parts, ready FROM learning.file WHERE id = ?::uuid" + (lock ? " FOR UPDATE" : ""), id);
        if (r == null) throw Problem.notFound();
        return new Stored(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Long.class), r.get(6, Integer.class), List.of(r.get(7, UUID[].class)), r.get(8, Boolean.class));
    }

    // ---- who may. Asked again on every read and every part.

    /** Trainers of the course, or of the learner who handed it in. */
    Object forStaff(UUID id, boolean change) {
        var f = find(id, false);
        if (f.course() != null) access.check(COURSE, f.course(), COURSE + (change ? ".edit" : ".view"));
        else if (change) throw Problem.notFound();
        else access.see(ENROLMENT, f.enrolment());
        return f;
    }

    /** What the learner handed in, or what is in a lesson that is open for them in the version they follow. */
    Object forLearner(Who who, UUID enrolment, UUID id, boolean change) {
        var e = progress.mine(who, enrolment);
        var f = find(id, false);
        if (enrolment.equals(f.enrolment())) return f;
        if (change || !e.course().equals(f.course())) throw Problem.notFound();
        for (var lesson : progress.content(e).lessons()) if (lesson.blocks().stream().anyMatch(b -> id.equals(b.file()) && !b.type().equals("PACKAGE"))) {
            try {
                progress.open(e, lesson.key());
                return f;
            } catch (Problem locked) { /* It may also be in another lesson. */ }
        }
        throw Problem.notFound();
    }

    ResponseEntity<Resource> read(UUID id, Supplier<Object> allowed) {
        var file = transaction.execute(s -> { allowed.get(); return find(id, false); });
        if (!file.ready()) throw Problem.notFound();
        boolean shown = file.type().startsWith("video/") || file.type().startsWith("image/") || file.type().equals("application/pdf");
        // Not kept by the browser, so it is gone as soon as access is. Spring answers range requests, which players use to jump.
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.type())).cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, (shown ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; media-src 'self'; frame-ancestors 'self'")
                .header("X-Content-Type-Options", "nosniff").header("X-Frame-Options", "SAMEORIGIN").header("X-Robots-Tag", "noindex").header("Referrer-Policy", "no-referrer")
                .body(new Whole(contents, Actor.current().requireCompany(), file));
    }

    /** All of it, for our own use. Skipping is cheap. */
    InputStream whole(UUID id) {
        var file = transaction.execute(s -> find(id, false));
        if (!file.ready()) throw Problem.notFound();
        return new Parts(contents, Actor.current().requireCompany(), file);
    }

    /** The parts as one file. */
    private static final class Whole extends AbstractResource {
        private final FileContents contents;
        private final UUID company;
        private final Stored file;

        Whole(FileContents contents, UUID company, Stored file) {
            this.contents = contents;
            this.company = company;
            this.file = file;
        }

        @Override public String getDescription() { return "learning file " + file.id(); }
        @Override public boolean exists() { return true; }
        @Override public long contentLength() { return file.size(); }
        @Override public InputStream getInputStream() { return new Parts(contents, company, file); }
        @Override public boolean equals(Object other) { return other instanceof Whole w && w.file.id().equals(file.id()); }
        @Override public int hashCode() { return file.id().hashCode(); }
    }

    /** Opens a part only when it is read, so skipping to the end of a long video costs nothing. */
    private static final class Parts extends InputStream {
        private final FileContents contents;
        private final UUID company;
        private final Stored file;
        private long at;
        private int opened = -1;
        private InputStream part;

        Parts(FileContents contents, UUID company, Stored file) {
            this.contents = contents;
            this.company = company;
            this.file = file;
        }

        @Override
        public long skip(long n) throws IOException {
            long moved = Math.clamp(n, 0, file.size() - at);
            at += moved;
            close();
            return moved;
        }

        @Override
        public int read() throws IOException {
            var one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] into, int from, int length) throws IOException {
            if (length == 0) return 0;
            if (at >= file.size()) return -1;
            int wanted = (int) (at / file.partSize());
            if (wanted != opened) {
                close();
                part = contents.open(company, file.parts().get(wanted));
                opened = wanted;
                part.skipNBytes(at % file.partSize());
            }
            int read = part.read(into, from, (int) Math.min(length, Math.min(file.size() - at, (long) (wanted + 1) * file.partSize() - at)));
            if (read < 0) throw new IOException("A part of learning file " + file.id() + " is too short");
            at += read;
            return read;
        }

        @Override
        public void close() throws IOException {
            if (part != null) part.close();
            part = null;
            opened = -1;
        }
    }

    /** Checks the first bytes, so a program cannot pretend to be a video. */
    private static boolean looksRight(String ending, byte[] c) {
        return switch (ending) {
            case "mp4", "m4v" -> c.length > 12 && new String(c, 4, 4, StandardCharsets.ISO_8859_1).equals("ftyp");
            case "webm" -> starts(c, "\u001a\u0045\u00df\u00a3");
            case "pdf" -> starts(c, "%PDF-");
            case "png" -> starts(c, "\u0089PNG");
            case "jpg", "jpeg" -> starts(c, "\u00ff\u00d8\u00ff");
            case "gif" -> starts(c, "GIF8");
            case "webp" -> starts(c, "RIFF") && c.length > 12 && new String(c, 8, 4, StandardCharsets.ISO_8859_1).equals("WEBP");
            case "docx", "xlsx", "pptx", "zip" -> starts(c, "PK");
            case "doc", "xls", "ppt" -> starts(c, "\u00d0\u00cf\u0011\u00e0");
            default -> {
                for (int i = 0; i < Math.min(c.length, 8000); i++) if (c[i] == 0) yield false;
                yield true;
            }
        };
    }

    private static boolean starts(byte[] content, String prefix) {
        var wanted = prefix.getBytes(StandardCharsets.ISO_8859_1);
        return content.length >= wanted.length && java.util.Arrays.equals(content, 0, wanted.length, wanted, 0, wanted.length);
    }

    // ---- cleaning up

    static final String REMOVE = "learning_remove";
    record Remove(UUID company, List<UUID> parts) {}

    /** Uploads that never ended, and files no draft, version or assignment uses. A published version keeps its files for ever. */
    void clean() {
        var gone = new ArrayList<UUID>();
        for (var row : db.fetch("""
                DELETE FROM learning.file f WHERE (NOT f.ready AND f.created_at < now() - interval '1 day') OR (f.created_at < now() - interval '7 days'
                   AND NOT EXISTS (SELECT 1 FROM learning.course_draft d WHERE d.course_id = f.course_id AND d.content::text LIKE '%' || f.id || '%')
                   AND NOT EXISTS (SELECT 1 FROM learning.course_version v WHERE v.course_id = f.course_id AND v.content::text LIKE '%' || f.id || '%')
                   AND NOT EXISTS (SELECT 1 FROM learning.assignment a WHERE a.enrolment_id = f.enrolment_id AND f.id = ANY(a.files))) RETURNING f.parts""")) gone.addAll(List.of(row.get(0, UUID[].class)));
        if (!gone.isEmpty()) jobs.add(REMOVE, new Remove(Actor.current().requireCompany(), gone));
    }

    @Component
    static class RemoveJob implements Jobs.Handler<Remove> {
        private final FileContents contents;
        RemoveJob(FileContents contents) { this.contents = contents; }
        @Override public String kind() { return REMOVE; }
        @Override public Class<Remove> payloadType() { return Remove.class; }
        @Override public void run(Remove ask) { ask.parts().forEach(p -> contents.delete(ask.company(), p)); }
    }
}
