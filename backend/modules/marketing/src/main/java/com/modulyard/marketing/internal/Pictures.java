package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Pictures for emails and form pages. Everybody who has the address can see one, as mail programs do not sign in. */
@Component
class Pictures {

    record Picture(String type, byte[] content) {}

    private static final int LARGEST = 2_000_000;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final FileContents files;

    Pictures(DSLContext db, TransactionTemplate transaction, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.files = files;
    }

    UUID add(String name, long size, InputStream file) throws IOException {
        if (size > LARGEST) throw Problem.invalid("This picture is too large. Use at most 2 MB, as many people read mail on a phone.");
        var content = file.readNBytes(LARGEST + 1);
        var type = content.length > LARGEST ? null : type(content);
        if (type == null) throw Problem.invalid("Use a PNG, JPEG, GIF or WebP picture of at most 2 MB.");
        var id = UUID.randomUUID();
        var company = Actor.current().requireCompany();
        files.save(company, id, content, type);
        var title = Texts.line(name);
        transaction.executeWithoutResult(s -> db.execute("INSERT INTO marketing.picture (id, company_id, name, content_type, size, user_id) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::uuid)",
                id, company, title == null ? "picture" : title.substring(0, Math.min(title.length(), 200)), type, (long) content.length, Actor.current().userId()));
        return id;
    }

    /** By what is in the file, not by its name. */
    private static String type(byte[] b) {
        if (b.length < 12) return null;
        var start = new String(b, 0, 12, java.nio.charset.StandardCharsets.ISO_8859_1);
        if (start.startsWith("\u0089PNG\r\n\u001a\n")) return "image/png";
        if (start.startsWith("\u00ff\u00d8\u00ff")) return "image/jpeg";
        if (start.startsWith("GIF87a") || start.startsWith("GIF89a")) return "image/gif";
        return start.startsWith("RIFF") && start.endsWith("WEBP") ? "image/webp" : null;
    }

    Picture get(UUID id) {
        var type = transaction.execute(s -> db.fetchOne("SELECT content_type FROM marketing.picture WHERE id = ?::uuid", id));
        if (type == null) throw Problem.notFound();
        try (var file = files.open(Actor.current().requireCompany(), id)) {
            return new Picture(type.get(0, String.class), file.readAllBytes());
        } catch (IOException e) {
            throw Problem.unavailable("The picture cannot be read now.");
        }
    }
}
