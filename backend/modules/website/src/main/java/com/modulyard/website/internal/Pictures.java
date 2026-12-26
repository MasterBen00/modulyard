package com.modulyard.website.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Pictures made for the website. Everybody who has the address of one can see it. */
@Component
class Pictures {

    record Picture(String type, byte[] content) {}

    private static final int LARGEST = 3_000_000;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final FileContents files;

    Pictures(DSLContext db, TransactionTemplate transaction, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.files = files;
    }

    UUID add(String name, long size, InputStream file) throws IOException {
        if (size > LARGEST) throw Problem.invalid("This picture is too large. Use at most 3 MB, so your pages open fast.");
        return add(name, file.readNBytes(LARGEST + 1));
    }

    UUID add(String name, byte[] content) {
        var type = content.length > LARGEST ? null : type(content);
        if (type == null) throw Problem.invalid("Use a PNG, JPEG, GIF or WebP picture of at most 3 MB.");
        var id = UUID.randomUUID();
        var company = Actor.current().requireCompany();
        files.save(company, id, content, type);
        var title = Words.line(name, 200);
        transaction.executeWithoutResult(s -> db.execute("INSERT INTO website.picture (id, company_id, name, content_type, size, user_id) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::uuid)",
                id, company, title == null ? "picture" : title, type, (long) content.length, Actor.current().userId()));
        return id;
    }

    /** By what is in the file, not by its name. */
    private static String type(byte[] b) {
        if (b.length < 12) return null;
        var start = new String(b, 0, 12, StandardCharsets.ISO_8859_1);
        if (start.startsWith("\u0089PNG\r\n\u001a\n")) return "image/png";
        if (start.startsWith("\u00ff\u00d8\u00ff")) return "image/jpeg";
        if (start.startsWith("GIF87a") || start.startsWith("GIF89a")) return "image/gif";
        return start.startsWith("RIFF") && start.endsWith("WEBP") ? "image/webp" : null;
    }

    Picture get(UUID id) {
        var type = transaction.execute(s -> db.fetchOne("SELECT content_type FROM website.picture WHERE id = ?::uuid", id));
        if (type == null) throw Problem.notFound();
        try (var file = files.open(Actor.current().requireCompany(), id)) {
            return new Picture(type.get(0, String.class), file.readAllBytes());
        } catch (IOException e) {
            throw Problem.unavailable("The picture cannot be read now.");
        }
    }

    private static final java.util.Map<String, Integer> WIDTHS = java.util.Map.of("400", 400, "800", 800, "1600", 1600);
    /** Making a picture smaller takes much memory for a moment, so only a few are made at the same time. */
    private final java.util.concurrent.Semaphore making = new java.util.concurrent.Semaphore(4);

    /** The picture at most this wide. The first visitor who asks for a size has it made, and it is kept. */
    Picture get(UUID id, String width) {
        var most = width == null ? null : WIDTHS.get(width);
        if (most == null) return get(id);
        var company = Actor.current().requireCompany();
        var type = transaction.execute(s -> db.fetchOne("SELECT content_type FROM website.picture WHERE id = ?::uuid", id));
        if (type == null) throw Problem.notFound();
        // Other kinds may move, or cannot be read here.
        if (!type.get(0, String.class).matches("image/(png|jpeg)")) return get(id);
        var small = UUID.nameUUIDFromBytes((id + " " + most).getBytes(StandardCharsets.UTF_8));
        try (var file = files.open(company, small)) {
            var content = file.readAllBytes();
            return new Picture(type(content), content);
        } catch (IOException | RuntimeException notMade) {
            // Made below.
        }
        var whole = get(id);
        making.acquireUninterruptibly();
        try {
            var made = smaller(whole, most);
            files.save(company, small, made.content(), made.type());
            return made;
        } catch (IOException | RuntimeException e) {
            return whole;
        } finally {
            making.release();
        }
    }

    private static Picture smaller(Picture whole, int most) throws IOException {
        try (var in = javax.imageio.ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(whole.content()))) {
            var readers = javax.imageio.ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return whole;
            var reader = readers.next();
            try {
                reader.setInput(in);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                // A small file can hold a picture so large that it would fill the memory.
                if (w <= most || (long) w * h > 60_000_000L) return whole;
                var from = reader.read(0);
                boolean clear = from.getColorModel().hasAlpha();
                // Halving a few times keeps thin lines better than one large step.
                while (from.getWidth() / 2 >= most) from = drawn(from, from.getWidth() / 2, Math.max(1, from.getHeight() / 2), clear);
                from = drawn(from, most, Math.max(1, (int) Math.round((double) h * most / w)), clear);
                var out = new java.io.ByteArrayOutputStream();
                if (clear) javax.imageio.ImageIO.write(from, "png", out);
                else {
                    var writer = javax.imageio.ImageIO.getImageWritersByFormatName("jpeg").next();
                    try (var to = javax.imageio.ImageIO.createImageOutputStream(out)) {
                        writer.setOutput(to);
                        var how = writer.getDefaultWriteParam();
                        how.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
                        how.setCompressionQuality(0.85f);
                        writer.write(null, new javax.imageio.IIOImage(from, null, null), how);
                    } finally {
                        writer.dispose();
                    }
                }
                return out.size() >= whole.content().length ? whole : new Picture(clear ? "image/png" : "image/jpeg", out.toByteArray());
            } finally {
                reader.dispose();
            }
        }
    }

    private static java.awt.image.BufferedImage drawn(java.awt.image.BufferedImage from, int width, int height, boolean clear) {
        var to = new java.awt.image.BufferedImage(width, height, clear ? java.awt.image.BufferedImage.TYPE_INT_ARGB : java.awt.image.BufferedImage.TYPE_INT_RGB);
        var g = to.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(from, 0, 0, width, height, null);
        g.dispose();
        return to;
    }
}
