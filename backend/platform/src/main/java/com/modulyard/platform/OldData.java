package com.modulyard.platform;

import java.util.List;

/** Data of a module that a company may want to throw away after some time. Nothing goes before somebody makes a rule for it. */
public record OldData(List<Place> places) {

    public OldData(Place... places) { this(List.of(places)); }

    /**
     * @param key stays the same for ever, such as property.visitor
     * @param moment the column or expression, on t, that says how old a row is. Rows where it is empty stay
     * @param only which rows t may go at all, or null for every one
     * @param records whether the rows are records, so that their history and comments go too
     */
    public record Place(String key, String title, String table, String moment, String only, boolean records) {
        public static Place of(String key, String title, String table, String moment) { return new Place(key, title, table, moment, null, false); }
        public Place only(String condition) { return new Place(key, title, table, moment, condition, records); }
        public Place withHistory() { return new Place(key, title, table, moment, only, true); }
        String old() { return "t." + moment + " < ?::date - make_interval(months => ?)" + (only == null ? "" : " AND (" + only + ")"); }
        public String count() { return "SELECT count(*)::int FROM " + table + " t WHERE " + old(); }
        /** Not all in one go, so a first run after years does not hold up everything else. The rest goes the next morning. */
        public String delete() { return "DELETE FROM " + table + " WHERE id IN (SELECT t.id FROM " + table + " t WHERE " + old() + " LIMIT 50000) RETURNING id"; }
    }
}
