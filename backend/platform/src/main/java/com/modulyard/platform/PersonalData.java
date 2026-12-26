package com.modulyard.platform;

import java.util.ArrayList;
import java.util.List;

/**
 * Where a module keeps something about a contact, so it can be handed out and erased. A module with such tables has a bean of this.
 * Places are erased in this order, so what is found through another table comes before it.
 */
public record PersonalData(List<Place> places) {

    public PersonalData(Place... places) { this(List.of(places)); }

    /**
     * @param match which rows t belong to the contact who.contact, or to their email who.email in small letters
     * @param erases columns that become empty, or a whole "column = value". Empty means the rows are kept as they are
     * @param busy rows that must be finished first, or null; @param busyText what is still open
     * @param files whether the rows are files themselves, whose contents go too
     */
    public record Place(String title, String table, String match, List<String> erases, boolean deletes, String busy, String busyText, boolean files) {

        /** Kept for the books, or because it says nothing about the person but a link that no longer has a name. */
        public static Place of(String title, String table) { return new Place(title, table, "t.contact_id = who.contact", List.of(), false, null, null, false); }

        public Place where(String match) { return new Place(title, table, match, erases, deletes, busy, busyText, files); }
        public Place orEmail(String column) { return where("(" + match + " OR lower(t." + column + ") = who.email)"); }
        public Place erase(String... columns) {
            var all = new ArrayList<>(erases);
            all.addAll(List.of(columns));
            return new Place(title, table, match, List.copyOf(all), deletes, busy, busyText, files);
        }
        public Place delete() { return new Place(title, table, match, erases, true, busy, busyText, files); }
        public Place deleteFiles() { return new Place(title, table, match, erases, true, busy, busyText, true); }
        public Place busyWhen(String condition, String text) { return new Place(title, table, match, erases, deletes, condition, text, files); }
    }
}
