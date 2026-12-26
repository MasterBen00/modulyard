package com.modulyard.documents.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Jobs;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Makes a PDF of a Word, Excel or PowerPoint file, using the separate PDF service. */
@Component
class MakePreview implements Jobs.Handler<MakePreview.Payload> {

    static final String KIND = "documents_preview";

    record Payload(UUID version) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final URI address;
    private final Background background;
    private final FileContents files;

    MakePreview(@Value("${modulyard.pdf-url}") String address, Background background, FileContents files) {
        this.address = URI.create(address + "/forms/libreoffice/convert");
        this.background = background;
        this.files = files;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) throws Exception {
        var work = background.take(payload.version(), "preview_state");
        if (work == null) return;
        byte[] pdf;
        try {
            // Otherwise our server would fetch any address somebody wrote in a file.
            if (TextReader.loadsFromOutside(work.content(), 10_000)) throw new TextReader.Unreadable("It loads parts from elsewhere.");
            pdf = convert(work);
        } catch (TextReader.Unreadable e) {
            LoggerFactory.getLogger(MakePreview.class).info("No preview of version {}: {}", work.version(), e.getMessage());
            background.done(db -> db.execute("UPDATE documents.version SET preview_state = 'FAILED' WHERE id = ?::uuid", work.version()));
            return;
        }
        var company = Actor.current().requireCompany();
        var id = UUID.randomUUID();
        files.save(company, id, pdf, "application/pdf");
        var kept = new boolean[1];
        background.done(db -> kept[0] = db.execute("UPDATE documents.version SET preview_state = 'READY', preview_id = ?::uuid WHERE id = ?::uuid AND preview_state = 'WAITING'", id, work.version()) > 0);
        if (!kept[0]) files.delete(company, id);
    }

    private byte[] convert(Background.Work work) throws IOException, InterruptedException {
        var edge = "edge" + UUID.randomUUID();
        var body = new ByteArrayOutputStream();
        // A name of our own, never the one people typed.
        body.writeBytes(("--" + edge + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"document." + work.kind() + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(work.content());
        body.writeBytes(("\r\n--" + edge + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var answer = http.send(HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(60)).header("Content-Type", "multipart/form-data; boundary=" + edge).POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofByteArray());
        if (answer.statusCode() == 200) return answer.body();
        if (answer.statusCode() == 503 || answer.statusCode() == 429) throw new IOException("The PDF service is busy.");
        throw new TextReader.Unreadable("The PDF service answered " + answer.statusCode());
    }
}
