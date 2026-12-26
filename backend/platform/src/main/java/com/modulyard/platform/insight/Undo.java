package com.modulyard.platform.insight;

import com.modulyard.platform.records.Rec;
import java.util.List;
import java.util.function.Function;

/** Says how a kind of record is reversed. Nothing is erased: undoing adds a linked correction. */
public record Undo(String type, Function<Rec, Step> step) {

    /**
     * @param action the record's own button that does it, or null when it cannot be undone
     * @param text what will happen, or why it is not possible and what to do instead
     * @param also what else changes with it
     */
    public record Step(String action, String text, List<String> also) {
        public static Step by(String action, String text, String... also) { return new Step(action, text, List.of(also)); }
        public static Step never(String why) { return new Step(null, why, List.of()); }
    }
}
