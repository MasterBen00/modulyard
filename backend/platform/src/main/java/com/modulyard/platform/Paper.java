package com.modulyard.platform;

/** Makes a PDF with the company's letterhead. */
public interface Paper {

    /** @param body HTML in which everything from people is escaped already. The rest is escaped here. Needs a transaction. */
    String page(String title, String under, String body);

    /** What the print of a record looks like. Checks the actor's access to it. Needs a transaction. */
    String record(String type, java.util.UUID id);

    /** Slow, so call it outside a transaction. */
    byte[] pdf(String page);
}
