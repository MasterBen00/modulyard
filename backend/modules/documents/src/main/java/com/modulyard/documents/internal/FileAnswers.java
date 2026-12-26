package com.modulyard.documents.internal;

import com.modulyard.platform.Problem;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Sends contents so that a browser never runs anything in them. */
final class FileAnswers {

    private FileAnswers() {}

    static ResponseEntity<InputStreamResource> download(Contents contents, String fileName, String kind, UUID file) {
        return answer(contents, ContentDisposition.attachment(), fileName, Kinds.contentType(kind), file);
    }

    /** Only PDF files and pictures, or the PDF made from an office file. */
    static ResponseEntity<InputStreamResource> preview(Contents contents, String fileName, String kind, UUID file, UUID preview) {
        if (Kinds.NEW_OFFICE.contains(kind) && preview != null) return answer(contents, ContentDisposition.inline(), fileName + ".pdf", "application/pdf", preview);
        if (!kind.equals("pdf") && !Kinds.IMAGES.contains(kind)) throw Problem.notFound();
        return answer(contents, ContentDisposition.inline(), fileName, Kinds.contentType(kind), file);
    }

    static ResponseEntity<InputStreamResource> bytes(byte[] content, boolean inline, String fileName, String kind) {
        return answer(new java.io.ByteArrayInputStream(content), inline ? ContentDisposition.inline() : ContentDisposition.attachment(), fileName, Kinds.contentType(kind));
    }

    private static ResponseEntity<InputStreamResource> answer(Contents contents, ContentDisposition.Builder how, String fileName, String type, UUID file) { return answer(contents.open(file), how, fileName, type); }

    private static ResponseEntity<InputStreamResource> answer(java.io.InputStream content, ContentDisposition.Builder how, String fileName, String type) {
        // Not kept by the browser, so it is gone as soon as access is.
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type)).cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, how.filename(fileName, StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; frame-ancestors 'self'")
                .header("X-Content-Type-Options", "nosniff").header("X-Frame-Options", "SAMEORIGIN")
                .body(new InputStreamResource(content));
    }
}
