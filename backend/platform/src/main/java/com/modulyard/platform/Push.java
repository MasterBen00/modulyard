package com.modulyard.platform;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shows something on the phones and computers of a person, also when the app is closed there. Most things go through {@link Notifications}, which does this too. */
@Component
public class Push {

    public static final String KIND = "push";
    private static final int LONGEST = 300;

    /** @param path what opens when it is touched, inside this app */
    public record Message(UUID device, String text, String path) {}

    private final DSLContext db;
    private final Jobs jobs;

    Push(DSLContext db, Jobs jobs) {
        this.db = db;
        this.jobs = jobs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void send(UUID person, String text, String path) {
        var line = text.replaceAll("\\s+", " ").strip();
        var shown = line.length() > LONGEST ? line.substring(0, LONGEST - 1) + "…" : line;
        for (var device : db.fetch("SELECT id FROM platform.push_device WHERE company_id = ?::uuid AND user_id = ?::uuid", Actor.current().requireCompany(), person).getValues(0, UUID.class)) jobs.add(KIND, new Message(device, shown, path));
    }
}
