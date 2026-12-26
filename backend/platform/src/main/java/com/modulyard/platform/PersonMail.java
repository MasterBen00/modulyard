package com.modulyard.platform;

import java.util.UUID;

/** Provide as a bean to read the own mailbox of each person who wants it. Most of what is in there is nobody else's business. */
public interface PersonMail {

    /** The key of the module, which also names this reader. */
    String module();

    /** Who may connect a mailbox of their own. */
    String permission();

    /**
     * Called outside a transaction and as the system. The same mail may come again after a breakdown.
     *
     * @param sent whether the person wrote it, or got it
     */
    void read(UUID person, boolean sent, IncomingMail mail);
}
