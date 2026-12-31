package com.modulyard.platform.internal.transfer;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** The part of a check that writes records and is always rolled back. */
public final class ImportCheck {

    public record Series(UUID company, String kind, int year) {}
    private static final ScopedValue<ImportCheck> ACTIVE = ScopedValue.newInstance();

    private final Map<Series, Long> earlier;
    private final Set<String> names;
    private final Map<Series, Long> taken = new HashMap<>();

    /** @param names what the rows before this one are called, with the type in front, see {@link #name} */
    ImportCheck(Map<Series, Long> earlier, Set<String> names) {
        this.earlier = earlier;
        this.names = names;
    }

    static String name(String type, String text) { return type + " " + text.strip().toLowerCase(Locale.ROOT); }

    /** Whether an earlier row of the file being checked is called this. A real import finds it by then. */
    static boolean brought(String type, String text) { return active() && ACTIVE.get().names.contains(name(type, text)); }

    public static boolean active() { return ACTIVE.isBound(); }

    public static long previous(Series series) {
        if (!active()) return 0;
        var check = ACTIVE.get();
        return check.taken.getOrDefault(series, check.earlier.getOrDefault(series, 0L));
    }

    public static void took(Series series, long number) {
        if (active()) ACTIVE.get().taken.put(series, number);
    }

    <T> T during(Supplier<T> work) { return ScopedValue.where(ACTIVE, this).call(work::get); }

    void keepNumbers() { earlier.putAll(taken); }
}
