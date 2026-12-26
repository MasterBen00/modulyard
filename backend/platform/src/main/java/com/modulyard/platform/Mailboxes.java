package com.modulyard.platform;

import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** For a module that wants to show the address its mail is read from. */
@Component
public class Mailboxes {

    private final DSLContext db;

    Mailboxes(DSLContext db) { this.db = db; }

    /** Needs a transaction. @return null when no mailbox feeds this module */
    public String address(String module) {
        var row = db.fetchOne("SELECT address FROM platform.mailbox WHERE receiver = ? AND user_id IS NULL", module);
        return row == null ? null : row.get(0, String.class);
    }
}
