package com.modulyard.platform.connections;

import java.util.Map;
import java.util.UUID;

/** How modules use outside services, without knowing which one the company chose. */
public interface Connections {

    /** @param error why it was refused, or null when it worked */
    record Result(UUID callId, Connector.Kind kind, String operation, String reference, Map<String, Object> answer, String error) {}

    /** Provide as a bean to hear how queued work ended. Runs in the transaction that saves the result. */
    interface Listener {
        Connector.Kind kind();
        void finished(Result result);
    }

    /** A message a service sent us, already checked. */
    record Arrived(UUID messageId, Connector.Kind kind, String operation, String outsideId, Map<String, Object> data) {}

    /** Provide as a bean to hear messages from outside. It runs in one transaction and is tried again when it fails. */
    interface Receiver {
        Connector.Kind kind();
        void arrived(Arrived message);
    }

    boolean ready(Connector.Kind kind);

    /** What the company filled in for the connected service, or null. Keys are never given. */
    String setting(Connector.Kind kind, String key);

    /**
     * Does the work after this transaction is saved, and tries again when the service is down.
     *
     * @param reference names this piece of work, such as "invoice 123 reminder 1"; asking twice does it once
     */
    UUID queue(Connector.Kind kind, String operation, Map<String, Object> data, String reference);

    /** Starts work again that was queued under this reference and was given up because the service never answered. @return false when there is none */
    boolean retry(Connector.Kind kind, String operation, String reference);

    /** Asks now and waits, for questions that change nothing, such as a delivery price. Not inside a transaction. */
    Map<String, Object> ask(Connector.Kind kind, String operation, Map<String, Object> data);
}
