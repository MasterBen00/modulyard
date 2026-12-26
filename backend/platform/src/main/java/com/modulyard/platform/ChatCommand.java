package com.modulyard.platform;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * A question somebody can ask in the team chat by typing a slash, such as {@code /stock blue shirt}. Any module may offer some as beans.
 * It runs with the rights of the person who asks, inside a transaction, and only that person sees the answer until they share it.
 *
 * @param word what to type after the slash: small letters
 * @param hint what comes after the word, such as "name of an item", or empty
 * @param permission null when everybody who may use the chat may ask
 */
public record ChatCommand(String word, String hint, String about, String permission, Function<String, Answer> run) {

    /** @param records shown as cards when the answer is shared, to those who may see them */
    public record Answer(String text, List<Found> records) {
        public static Answer of(String text) { return new Answer(text, List.of()); }
    }

    public record Found(String type, UUID id, String name) {}
}
