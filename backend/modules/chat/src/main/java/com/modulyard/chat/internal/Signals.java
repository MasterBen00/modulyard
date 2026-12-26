package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells every running copy of the app that something happened. It carries only numbers of things, never a name or a text, and goes out when the
 * change is saved. Browsers then ask for what is new, and get only what they may see.
 */
@Component
class Signals {

    static final String TOPIC = "modulyard_chat";

    /** MESSAGES: something in a chat changed. CHANNEL: its name, people or settings did. TYPING: somebody is writing. CALL: who is in a call changed. LIST, ALERT, NOTE (something for a window in a call): for one person. ACCESS: look again whether this person may listen. */
    enum Kind { MESSAGES, CHANNEL, TYPING, LIST, ALERT, ACCESS, CALL, NOTE }

    record Signal(Kind kind, UUID company, UUID channel, UUID person, UUID thread) {}

    private final DSLContext db;
    private final JsonMapper json;

    Signals(DSLContext db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void channel(Kind kind, UUID channel) {
        send(new Signal(kind, Actor.current().requireCompany(), channel, null, null));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void person(Kind kind, UUID person) {
        send(new Signal(kind, Actor.current().requireCompany(), null, person, null));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void typing(UUID channel, UUID thread) {
        send(new Signal(Kind.TYPING, Actor.current().requireCompany(), channel, Actor.current().userId(), thread));
    }

    private void send(Signal signal) {
        db.execute("SELECT pg_notify(?, ?)", TOPIC, json.writeValueAsString(signal));
    }
}
