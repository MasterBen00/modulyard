package com.modulyard.platform.internal.print;

import com.modulyard.platform.Problem;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Turns a web page into a PDF, using the separate PDF service. */
@Component
public class PdfMaker {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final URI address;

    PdfMaker(@Value("${modulyard.pdf-url}") String address) {
        this.address = URI.create(address + "/forms/chromium/convert/html");
    }

    public byte[] make(String html) {
        var edge = "edge" + UUID.randomUUID();
        var body = new ByteArrayOutputStream();
        body.writeBytes(("--" + edge + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"index.html\"\r\nContent-Type: text/html\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(html.getBytes(StandardCharsets.UTF_8));
        for (var setting : new String[][] {{"preferCssPageSize", "true"}, {"printBackground", "true"}}) {
            body.writeBytes(("\r\n--" + edge + "\r\nContent-Disposition: form-data; name=\"" + setting[0] + "\"\r\n\r\n" + setting[1]).getBytes(StandardCharsets.UTF_8));
        }
        body.writeBytes(("\r\n--" + edge + "--\r\n").getBytes(StandardCharsets.UTF_8));
        try {
            var response = http.send(HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(30)).header("Content-Type", "multipart/form-data; boundary=" + edge)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 200) return response.body();
        } catch (IOException e) {
            // Falls through to the message below.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw Problem.unavailable("The PDF could not be made right now. Try again in a minute.");
    }
}
