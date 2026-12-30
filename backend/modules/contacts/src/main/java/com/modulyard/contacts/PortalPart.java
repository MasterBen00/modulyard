package com.modulyard.contacts;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Something a customer or supplier sees after signing in to the portal, such as their orders. Provide it as a bean. */
public interface PortalPart {

    /** @param module the part is hidden while this module is switched off; @param position lower comes first */
    record About(String key, String title, String module, int position) {}
    record Choice(String value, String title) {}
    /** @param kind TEXT, LONG, DATE, NUMBER, CHOICE, PHOTO, or TABLE for rows copied from a spreadsheet; @param value what is filled in already, or null; @param choices for a CHOICE */
    record Ask(String key, String title, String kind, boolean required, String value, List<Choice> choices) {
        public Ask(String key, String title, String kind, boolean required, String value) { this(key, title, kind, required, value, List.of()); }
    }
    /** A name that fits what is in the photo. */
    static String photoName(byte[] photo) { return (photo[0] & 0xff) == 0xff ? "photo.jpg" : "photo.png"; }
    /** What came for an ask of the kind PHOTO. The browser made it smaller already, and it is a real picture. */
    static byte[] photo(String value) { return java.util.Base64.getDecoder().decode(value); }
    record Act(String key, String title, List<Ask> asks) {}
    /**
     * @param document the record type that can be opened as a page, or null; it needs an {@link com.modulyard.platform.OpenDocument}
     * @param waiting they have to do something
     */
    record Item(UUID id, String title, LocalDate date, String amount, String state, boolean waiting, List<String> about, String document, List<Act> acts) {}

    About about();

    /** Newest first, and only what this contact may see. */
    List<Item> items(UUID contact);

    /** Runs with the rights of the system, after a check that the act is on offer for this item. @return what is said to them */
    default String run(String act, UUID contact, UUID item, Map<String, String> values, String who) { throw new UnsupportedOperationException(act); }
}
