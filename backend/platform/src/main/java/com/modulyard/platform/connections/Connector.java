package com.modulyard.platform.connections;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Talks to one outside service. Provide it as a Spring bean and it appears under Connections. */
public interface Connector {

    enum Kind { PAYMENT, SMS, EMAIL, COURIER, BANK, MAP, TAX, MARKETPLACE, LIST, FILES, AI }

    /** @param secret never shown again after it is saved */
    record Setting(String key, String title, boolean secret, boolean optional) {
        public Setting(String key, String title, boolean secret) {
            this(key, title, secret, false);
        }
    }

    /**
     * @param reference stays the same when a call is repeated; pass it on so the service does not do the work twice
     * @param live false for the service's test mode
     * @param settings what the company filled in; after signing in also {@link #ACCESS}
     */
    record Call(String operation, Map<String, Object> data, Map<String, String> settings, boolean live, String reference) {}

    /** The service understood and said no, so trying again will not help. Any other exception is tried again later. */
    class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    /** The service no longer accepts our key or sign-in. Somebody must repair the connection, so people are told at once. */
    class KeyRefused extends Refused {
        public KeyRefused(String message) {
            super(message);
        }
    }

    /** Every connector answers this operation, to check its settings without changing anything. */
    String TEST = "test";
    /** The setting that holds the key we got by signing in. It is renewed before it ends. */
    String ACCESS = "accessToken";
    /** Only tests give this one, to answer in the place of the service. What a company fills in never gets this name. */
    String STAND_IN = "addressInTests";

    String key();
    String title();
    Kind kind();
    List<Setting> settings();
    Map<String, Object> call(Call call) throws Exception;

    /** @return why these keys do not belong to this mode, such as live keys in test mode, or null when they do */
    default String wrongKeys(Map<String, String> settings, boolean live) { return null; }

    /** A sentence people read before they connect it, such as what is sent there, or null. */
    default String about() { return null; }

    /** @return what is wrong, by the key of the setting */
    default Map<String, String> wrongSettings(Map<String, String> settings) { return Map.of(); }

    // Signing in

    /** @param lasts how long the access works, or null when it does not end; @param renewal null keeps the one we have */
    record Tokens(String access, String renewal, Duration lasts) {}

    /** {@link OAuth} does this for most services. */
    interface SignIn {
        /** The page of the service where the person says yes. */
        URI start(Map<String, String> settings, boolean live, String state, String challenge, URI back);
        Tokens finish(Map<String, String> settings, boolean live, String code, String verifier, URI back) throws Exception;
        Tokens renew(Map<String, String> settings, boolean live, String renewal) throws Exception;
    }

    /** Null when keys are enough. */
    default SignIn signIn() { return null; }

    // Messages from the service

    /** @param headers with names in small letters; @param body exactly as it came, as a signature covers every byte */
    record Incoming(Map<String, String> headers, byte[] body, Map<String, String> settings, boolean live) {}

    /** @param id the service's own number of this message; a repeated one is ignored; @param feed the list that changed and is read again now, or null */
    record Message(String id, String operation, Map<String, Object> data, String feed) {}

    default boolean listens() { return false; }

    /** Checks the signature (see {@link Signatures}) and reads the message. Throw {@link Refused} when it is not from the service. */
    default Message read(Incoming incoming) { throw new Refused("This service sends no messages."); }

    // Lists that are kept the same here

    /** @param recordType what it usually becomes here, as a suggestion, or null */
    record Feed(String key, String title, String recordType) {}

    /** @param id the service's own number, which never changes */
    record Item(String id, Map<String, Object> values) {}

    /** @param cursor where to go on: for the next page when there is more, otherwise for the next time; null starts again */
    record Page(List<Item> items, String cursor, boolean more) {}

    default List<Feed> feeds() { return List.of(); }

    default Page pull(Call call, String feed, String cursor) throws Exception { throw new Refused("This service has no lists."); }
}
