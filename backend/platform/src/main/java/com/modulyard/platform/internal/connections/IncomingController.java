package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Where services send their messages. Open to everybody, so nothing is believed before its signature is checked. */
@RestController
class IncomingController {

    private static final int MOST_BYTES = 1_000_000;
    private final IncomingMessages messages;
    private final Throttle throttle;

    IncomingController(IncomingMessages messages, Throttle throttle) {
        this.messages = messages;
        this.throttle = throttle;
    }

    @PostMapping("/api/open/incoming/{company}/{connection}")
    void take(@PathVariable UUID company, @PathVariable UUID connection, HttpServletRequest request) throws IOException {
        // Busy services send many messages from one address.
        throttle.use("incoming message", request.getRemoteAddr(), 6_000);
        var body = request.getInputStream().readNBytes(MOST_BYTES + 1);
        if (body.length > MOST_BYTES) throw Problem.invalid("This message is too long.");
        var headers = new HashMap<String, String>();
        request.getHeaderNames().asIterator().forEachRemaining(name -> headers.put(name.toLowerCase(Locale.ROOT), request.getHeader(name)));
        messages.take(company, connection, headers, body);
    }

    @GetMapping(path = "/api/open/incoming/{company}/{connection}", produces = "text/plain")
    String greeted(@PathVariable UUID company, @PathVariable UUID connection, HttpServletRequest request) {
        throttle.use("incoming greeting", request.getRemoteAddr(), 60);
        var query = new HashMap<String, String>();
        request.getParameterMap().forEach((name, values) -> query.put(name, values[0]));
        return messages.greeted(company, connection, query);
    }
}
