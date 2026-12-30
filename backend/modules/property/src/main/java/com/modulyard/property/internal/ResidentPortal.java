package com.modulyard.property.internal;

import static com.modulyard.property.Property.HALL_BOOKING;
import static com.modulyard.property.Property.REPAIR;
import static com.modulyard.property.Property.VISITOR;

import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Company;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What people see of their home, and owners of what they own, after signing in to the portal on their phone. */
@Configuration
class ResidentPortal {

    /** Who lives in a unit now. Household staff has no say, and an owner who lives elsewhere is not one of them. */
    private static final String HOMES = """
            WITH home AS (SELECT DISTINCT s.unit_id AS id FROM property.resident s WHERE s.contact_id = ?::uuid AND s.role <> 'STAFF' AND s.archived_at IS NULL AND s.starts_on <= ?::date AND (s.ends_on IS NULL OR s.ends_on >= ?::date)
                UNION SELECT l.unit_id FROM property.lease l WHERE l.contact_id = ?::uuid AND l.state IN ('ACTIVE', 'NOTICE') AND l.archived_at IS NULL AND l.starts_on <= ?::date)
            """;
    private static final String OWNED = "WITH own AS (SELECT DISTINCT o.parent_id AS id FROM property.unit_owner o JOIN property.unit u ON u.id = o.parent_id WHERE o.contact_id = ?::uuid AND u.archived_at IS NULL)\n";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Places places;
    private final Meetings meetings;
    private final ObjectProvider<com.modulyard.platform.records.RecordFiles> files;

    ResidentPortal(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Places places, Meetings meetings, ObjectProvider<com.modulyard.platform.records.RecordFiles> files) {
        this.meetings = meetings;
        this.files = files;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.places = places;
    }

    private static PortalPart.Ask ask(String key, String title, String kind, boolean required) { return new PortalPart.Ask(key, title, kind, required, null); }

    private static String repairState(String state, LocalDate planned, Company company) {
        return switch (state) {
            case "NEW" -> "We look at it";
            case "PLANNED" -> planned == null ? "Planned" : "Planned for " + company.date(planned);
            case "WORKING" -> "Being repaired";
            default -> "Done";
        };
    }

    private org.jooq.Result<org.jooq.Record> homes(UUID contact, String rest, Object... more) {
        var today = companies.get().today();
        var all = new ArrayList<Object>(List.of(contact, today, today, contact, today));
        all.addAll(List.of(more));
        return db.fetch(HOMES + rest, all.toArray());
    }

    @Bean
    PortalPart portalHome() {
        return new PortalPart() {
            @Override public About about() { return new About("home", "My home", "property", 5); }

            @Override public List<Item> items(UUID contact) {
                var company = companies.get();
                var all = new ArrayList<Item>();
                homes(contact, "SELECT v.id, v.name, v.why, v.state, v.expected_on, v.approved_by, u.name FROM property.visitor v JOIN home h ON h.id = v.unit_id JOIN property.unit u ON u.id = v.unit_id WHERE v.archived_at IS NULL AND (v.state = 'INSIDE' OR v.state <> 'LEFT' AND v.expected_on >= ?::date) ORDER BY v.state = 'WAITING' DESC, v.expected_on, v.id LIMIT 50", company.today()).forEach(r -> {
                    var state = r.get(3, String.class);
                    boolean waits = state.equals("WAITING");
                    var acts = new ArrayList<Act>();
                    if (waits || state.equals("REFUSED")) acts.add(new Act("let", "Let them in", List.of()));
                    if (waits || state.equals("APPROVED")) acts.add(new Act("refuse", "Do not let them in", List.of()));
                    all.add(new Item(r.get(0, UUID.class), "Visitor: " + r.get(1), r.get(4, LocalDate.class), null, switch (state) { case "WAITING" -> "May they come in?"; case "APPROVED" -> "May come in"; case "REFUSED" -> "Refused"; default -> "Inside now"; }, waits, r.get(2) == null ? List.of() : List.of(r.get(2, String.class)), null, acts));
                });
                homes(contact, "SELECT u.id, u.name, p.name, p.id FROM property.unit u JOIN home h ON h.id = u.id JOIN property.property p ON p.id = u.property_id ORDER BY p.name, u.name").forEach(r -> {
                    var acts = new ArrayList<>(List.of(new Act("repair", "Report a problem", List.of(ask("name", "What is broken?", "TEXT", true), ask("about", "More about it", "LONG", false), ask("photo", "A photo of it", "PHOTO", false))),
                            new Act("visitor", "Announce a visitor", List.of(ask("name", "Name", "TEXT", true), ask("day", "Day. Empty for today", "DATE", false), ask("why", "Why, such as a delivery", "TEXT", false), ask("vehicle", "Number plate", "TEXT", false)))));
                    db.fetch("SELECT id, name, opens, closes, price, per FROM property.hall WHERE property_id = ?::uuid AND archived_at IS NULL ORDER BY name LIMIT 8", r.get(3)).forEach(h -> acts.add(new Act("hall " + h.get(0), "Ask for " + h.get(1),
                            List.of(ask("day", "Day", "DATE", true), ask("starts", "From, such as 18:00. Open " + h.get(2) + " to " + h.get(3), "TEXT", true), ask("ends", "Until, such as 21:00", "TEXT", true), ask("people", "How many people", "NUMBER", false)))));
                    var about = new ArrayList<String>();
                    db.fetch("SELECT name, pieces, place FROM property.parcel WHERE unit_id = ?::uuid AND state = 'KEPT' AND archived_at IS NULL ORDER BY came_at LIMIT 20", r.get(0)).forEach(p -> about.add("A parcel waits for you: " + p.get(0) + (p.get(1, Integer.class) > 1 ? ", " + p.get(1) + " pieces" : "") + (p.get(2) == null ? "" : ", " + p.get(2))));
                    all.add(new Item(r.get(0, UUID.class), r.get(1) + ", " + r.get(2), null, null, "Your home", false, about, null, acts));
                });
                homes(contact, "SELECT r.id, r.number, r.name, r.state, r.reported_on, r.planned_on, u.name FROM property.repair r JOIN home h ON h.id = r.unit_id JOIN property.unit u ON u.id = r.unit_id WHERE r.archived_at IS NULL AND r.state <> 'CANCELLED' AND (r.contact_id = ?::uuid OR r.state <> 'DONE') ORDER BY r.reported_on DESC, r.id DESC LIMIT 50", contact)
                        .forEach(r -> all.add(new Item(r.get(0, UUID.class), r.get(1) + ", " + r.get(2), r.get(4, LocalDate.class), null, repairState(r.get(3, String.class), r.get(5, LocalDate.class), company), false, List.of(r.get(6, String.class)), null, List.of())));
                db.fetch("SELECT id, name, date, price, state, charged FROM property.hall_booking WHERE contact_id = ?::uuid AND archived_at IS NULL AND date >= ?::date AND state <> 'CANCELLED' ORDER BY date, starts LIMIT 50", contact, company.today())
                        .forEach(r -> all.add(new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, java.math.BigDecimal.class).signum() == 0 ? null : company.currencyCode() + " " + company.money(r.get(3, java.math.BigDecimal.class)), r.get(4, String.class).equals("BOOKED") ? "Booked" : "We look at it", false, List.of(), null,
                                // Once it is confirmed or charged, the office has to know first.
                                r.get(4, String.class).equals("ASKED") ? List.of(new Act("unbook", "Cancel", List.of())) : List.of())));
                return all;
            }

            @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                var all = records.getObject();
                if (act.equals("let") || act.equals("refuse")) {
                    var visitor = all.lock(VISITOR, item);
                    if (!List.of("WAITING", "APPROVED", "REFUSED").contains(visitor.text("state"))) throw Problem.conflict("This visitor is inside already.");
                    var given = new OpenDocument.Given(visitor, who, null, Set.of());
                    if (act.equals("let")) places.approved(given);
                    else places.refused(given);
                    return act.equals("let") ? "The gate will let them in." : "The gate will not let them in.";
                }
                if (act.equals("unbook")) {
                    all.act(HALL_BOOKING, item, "cancel");
                    return "It was cancelled.";
                }
                var more = new HashMap<String, Object>();
                more.put("unitId", item);
                if (act.equals("repair")) {
                    more.put("contactId", contact);
                    more.put("name", values.get("name"));
                    more.put("about", values.get("about"));
                    var repair = all.make(REPAIR, more);
                    if (values.get("photo") != null) {
                        var photo = PortalPart.photo(values.get("photo"));
                        files.getObject().add(REPAIR, repair, PortalPart.photoName(photo), photo);
                    }
                    return "Thank you. We tell you when it is planned.";
                }
                var day = values.get("day");
                if (act.equals("visitor")) {
                    if (day != null && LocalDate.parse(day).isBefore(companies.get().today())) throw Problem.invalidField("day", "This day is over.");
                    for (var f : List.of("name", "why", "vehicle")) more.put(f, values.get(f));
                    if (day != null) more.put("expectedOn", day);
                    var id = all.make(VISITOR, more);
                    places.approved(new OpenDocument.Given(all.lock(VISITOR, id), who, null, Set.of()));
                    return "The gate knows. They may come in.";
                }
                if (!act.startsWith("hall ")) throw new UnsupportedOperationException(act);
                more.putAll(Map.of("hallId", UUID.fromString(act.substring(5)), "contactId", contact, "date", day, "starts", values.get("starts"), "ends", values.get("ends")));
                if (values.get("people") != null) try {
                    more.put("people", Integer.valueOf(values.get("people")));
                } catch (NumberFormatException e) {
                    throw Problem.invalidField("people", "Enter a whole number.");
                }
                try {
                    all.make(HALL_BOOKING, more);
                } catch (Problem p) {
                    if (p.fields() == null || !p.fields().containsKey("date")) throw p;
                    var fields = new HashMap<>(p.fields());
                    fields.put("day", fields.remove("date"));
                    throw Problem.invalidFields(fields);
                }
                return "We look at it and tell you.";
            }
        };
    }

    @Bean
    PortalPart portalNotices() {
        return new PortalPart() {
            @Override public About about() { return new About("notices", "Notices", "property", 6); }

            @Override public List<Item> items(UUID contact) {
                var company = companies.get();
                return db.resultQuery("SELECT n.id, n.name, n.body, n.sent_at FROM property.notice n JOIN property.notice_person p ON p.notice_id = n.id WHERE p.contact_id = ?::uuid AND n.state = 'SENT' AND n.archived_at IS NULL ORDER BY n.sent_at DESC LIMIT 50", contact)
                        .fetch(r -> new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(3, OffsetDateTime.class).atZoneSameInstant(company.timeZone()).toLocalDate(), null, "", false, r.get(2, String.class).lines().filter(l -> !l.isBlank()).toList(), null, List.of()));
            }
        };
    }

    @Bean
    PortalPart portalOwned() {
        return new PortalPart() {
            @Override public About about() { return new About("owned", "What I own", "property", 7); }

            @Override public List<Item> items(UUID contact) {
                var company = companies.get();
                return db.resultQuery(OWNED + """
                        SELECT u.id, u.name, p.name, (SELECT sum(o.share) FROM property.unit_owner o WHERE o.parent_id = u.id AND o.contact_id = ?::uuid), l.rent, coalesce(l.last_on, l.ends_on), l.months, l.id IS NOT NULL
                          FROM property.unit u JOIN own ON own.id = u.id JOIN property.property p ON p.id = u.property_id LEFT JOIN LATERAL (SELECT * FROM property.lease x WHERE x.unit_id = u.id AND x.state IN ('ACTIVE', 'NOTICE') AND x.starts_on <= ?::date ORDER BY x.starts_on DESC LIMIT 1) l ON true ORDER BY p.name, u.name LIMIT 200""", contact, contact, company.today()).fetch(r -> {
                    boolean let = r.get(7, Boolean.class);
                    var about = new ArrayList<>(List.of("Your share: " + company.number(r.get(3, java.math.BigDecimal.class)) + "%"));
                    db.fetch("SELECT number, name, state, planned_on FROM property.repair WHERE unit_id = ?::uuid AND state IN ('NEW', 'PLANNED', 'WORKING') AND archived_at IS NULL ORDER BY reported_on LIMIT 10", r.get(0)).forEach(x -> about.add("Repair " + x.get(0) + ", " + x.get(1) + ": " + repairState(x.get(2, String.class), x.get(3, LocalDate.class), company)));
                    return new Item(r.get(0, UUID.class), r.get(1) + ", " + r.get(2), null, let ? company.currencyCode() + " " + company.money(r.get(4, java.math.BigDecimal.class)) + (r.get(6).equals("1") ? " a month" : " for " + r.get(6) + " months") : null,
                            !let ? "Not rented" : r.get(5) == null ? "Rented" : "Rented until " + company.date(r.get(5, LocalDate.class)), false, about, null, List.of());
                });
            }
        };
    }

    /** Owners vote before the meeting, and see afterwards what was decided. */
    @Bean
    PortalPart portalMeetings() {
        return new PortalPart() {
            @Override public About about() { return new About("meetings", "Meetings of the owners", "property", 8); }

            @Override public List<Item> items(UUID contact) {
                var company = companies.get();
                return db.fetch(OWNED + """
                        SELECT DISTINCT m.id, m.name, m.meets_at, m.place, m.agenda, p.name FROM property.meeting m JOIN property.property p ON p.id = m.property_id
                          JOIN property.unit u ON u.property_id = m.property_id AND (m.building_id IS NULL OR u.building_id = m.building_id) AND u.kind <> 'SHARED' JOIN own ON own.id = u.id
                         WHERE m.archived_at IS NULL AND (m.state = 'CALLED' OR m.state = 'CLOSED' AND m.meets_at > now() - interval '1 year') ORDER BY m.meets_at DESC, m.id LIMIT 20""", contact).map(r -> {
                    var id = r.get(0, UUID.class);
                    var view = meetings.view(id);
                    boolean open = view.state().equals("CALLED");
                    var mine = view.voters().stream().filter(v -> v.contactId().equals(contact)).toList();
                    var votes = mine.stream().map(Meetings.Voter::votes).filter(v -> !v.isEmpty()).findFirst().orElse(Map.of());
                    var about = new ArrayList<String>(List.of(r.get(5, String.class) + ", " + company.moment(r.get(2, OffsetDateTime.class)) + (r.get(3) == null ? "" : ", " + r.get(3))));
                    if (open && r.get(4) != null) about.addAll(r.get(4, String.class).lines().filter(l -> !l.isBlank()).toList());
                    if (!open) {
                        for (var t : view.topics()) about.add(t.name() + ": " + (Boolean.TRUE.equals(t.passed()) ? "passed" : "did not pass") + ", " + company.number(t.yes()) + " yes and " + company.number(t.no()) + " no");
                        if (view.minutes() != null) about.addAll(view.minutes().lines().filter(l -> !l.isBlank()).toList());
                    }
                    var answers = List.of(new Choice("YES", "Yes"), new Choice("NO", "No"), new Choice("NEITHER", "Neither yes nor no"));
                    return new Item(id, r.get(1, String.class), r.get(2, OffsetDateTime.class).atZoneSameInstant(company.timeZone()).toLocalDate(), null, !open ? "Closed" : votes.isEmpty() ? "Please vote" : "You voted", open && votes.isEmpty(), about, null, !open || mine.isEmpty() ? List.of()
                            : List.of(new Act("vote", votes.isEmpty() ? "Vote" : "Change your vote", view.topics().stream().map(t -> new Ask(t.id().toString(), t.name(), "CHOICE", false, votes.get(t.id()), answers)).toList())));
                });
            }

            @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                var votes = new HashMap<UUID, String>();
                values.forEach((topic, choice) -> votes.put(UUID.fromString(topic), choice));
                if (votes.isEmpty()) throw Problem.invalid("Answer at least one question.");
                meetings.voteAlone(item, contact, votes, who);
                return "Thank you. You can change your vote until the meeting is closed.";
            }
        };
    }
}
