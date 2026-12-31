package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.accounting.RunningBills;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.pos.Pos;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
class RestaurantTypes {

    static final String REPORTS = "restaurant.reports.see", SETTINGS = "restaurant.settings.manage", KITCHEN = "restaurant.kitchen.work";
    static final String[] WEEKDAYS = {"MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday"};
    /** The fourteen that have to be named in the European Union; other countries ask for some of the same. */
    static final String[] ALLERGENS = {"GLUTEN", "Gluten", "CRUSTACEANS", "Crustaceans", "EGGS", "Eggs", "FISH", "Fish", "PEANUTS", "Peanuts", "SOYA", "Soya", "MILK", "Milk", "NUTS", "Tree nuts", "CELERY", "Celery", "MUSTARD", "Mustard", "SESAME", "Sesame", "SULPHITES", "Sulphites", "LUPIN", "Lupin", "MOLLUSCS", "Molluscs"};
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList();

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field decimal(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT).asReadOnly().hiddenInList(); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static void between(Draft d, String field, int least, int most) { if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Use " + least + " to " + most + "."); }

    @Bean static ModuleTables restaurantTables() { return new ModuleTables("restaurant", List.of("contacts", "catalogue", "accounting", "pos")); }
    @Bean
    static PersonalData restaurantPersonalData() {
        return new PersonalData(Place.of("Guest profile of the restaurant", "restaurant.guest").delete(), Place.of("Comments about a visit", "restaurant.feedback").erase("comment", "name = 'Erased person'"),
                Place.of("Table reservations", "restaurant.reservation").erase("allergies", "wishes", "note", "booked_as").busyWhen("t.state IN ('BOOKED', 'CONFIRMED', 'SEATED')", "There is a table reservation that is not finished."),
                Place.of("Parties and catering", "restaurant.event").erase("allergies", "note", "agreed_by").busyWhen("t.state IN ('SENT', 'AGREED')", "There is an event that is not finished."));
    }
    @Bean NumberSeries restaurantReservationNumbers() { return new NumberSeries("TABLE", "Table reservations"); }
    @Bean NumberSeries restaurantEventNumbers() { return new NumberSeries("PARTY", "Restaurant events"); }

    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }

    @Bean
    RecordType restaurantReservation(Reservations rules, Access access) {
        return new RecordType(RESERVATION, "Table reservation", "Table reservations", "restaurant.reservation", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Guest", Contacts.CONTACT).asRequired(), date("date", "Date").asRequired().startingWith("TODAY"), Field.text("time", "Time, such as 19:30").asRequired(), whole("people", "People").asRequired().startingWith("2"),
                Field.lines("tables", "Tables. Left empty, the best free ones are chosen", "restaurant.reservation_table", Field.link("tableId", "Table", Pos.TABLE).asRequired()),
                Field.choice("state", "State", "BOOKED", "Booked", "CONFIRMED", "Confirmed", "SEATED", "At the table", "DONE", "Left", "NO_SHOW", "Did not come", "CANCELLED", "Cancelled").asReadOnly(),
                whole("minutes", "Minutes. Left empty, as long as the service says").hiddenInList(), Field.text("area", "Room or area they like").hiddenInList(), Field.choice("channel", "Booked", "PHONE", "By phone or here", "ONLINE", "Online", "EMAIL", "By message", "WALK_IN", "Walked in").startingWith("PHONE").hiddenInList(),
                Field.choice("occasion", "Occasion", "BIRTHDAY", "Birthday", "ANNIVERSARY", "Anniversary", "BUSINESS", "Business meal", "DATE", "A date", "FAMILY", "Family", "OTHER", "Something else").hiddenInList(), Field.text("allergies", "Allergies").hiddenInList(), whole("chairs", "High chairs").hiddenInList(),
                lng("wishes", "What they asked for"), NOTE, money("deposit", "Deposit. Left empty, as the settings say").hiddenInList(), yes("outside", "Go around the opening times").hiddenInList(),
                Field.link("serviceId", "Service", SERVICE).asReadOnly().hiddenInList(), Field.link("eventId", "Part of", EVENT).asReadOnly().hiddenInList(), Field.text("bookedAs", "Name they gave").asReadOnly().searchable().hiddenInList(),
                moment("startsAt", "Starts"), moment("endsAt", "Ends"), moment("seatedAt", "Sat down at"), moment("leftAt", "Left at"), moment("cancelledAt", "Cancelled at"), Field.text("cancelReason", "Why it was cancelled").asReadOnly().hiddenInList(), yes("lateCancel", "Cancelled late").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(rules::check).afterSave(rules::saved).lockedWhen(Reservations::locked)
                .beforeArchive(r -> { if (Reservations.OPEN.contains(r.text("state"))) throw Problem.conflict("Cancel this reservation first."); })
                .printed(r -> "Table reservation", r -> null, "note", "channel", "serviceId", "eventId", "bookedAs", "startsAt", "endsAt", "seatedAt", "leftAt", "cancelledAt", "lateCancel", "outside", "minutes", "tables", "area")
                .action(step(RESERVATION, "confirm", "They confirmed", false, access, r -> r.is("state", "BOOKED"), rules::confirm))
                .action(step(RESERVATION, "seat", "Seat them", false, access, r -> Reservations.COMING.contains(r.text("state")) && Reservations.today(r), rules::seat))
                .action(step(RESERVATION, "finish", "They left", false, access, r -> r.is("state", "SEATED"), rules::finish))
                .action(step(RESERVATION, "no_show", "Did not come", true, access, r -> Reservations.COMING.contains(r.text("state")) && Reservations.today(r), rules::noShow))
                .action(step(RESERVATION, "cancel", "Cancel reservation", true, access, r -> Reservations.COMING.contains(r.text("state")), rules::cancel))
                .action(step(RESERVATION, "back", "Put back to booked", true, access, r -> List.of("SEATED", "DONE", "NO_SHOW", "CANCELLED").contains(r.text("state")), rules::back))
                .action(new Action("keep_deposit", "Keep the deposit", Reservations.MONEY, true, r -> r.number("deposit") != null && r.number("deposit").signum() > 0 && (r.is("state", "NO_SHOW") || r.is("state", "CANCELLED") && r.yes("lateCancel")), rules::keepDeposit));
    }

    private static String words(Company.Current companies, BigDecimal amount) { return amount == null ? null : companies.get().currencyCode() + " " + companies.get().money(amount); }

    @Bean
    RunningBillType restaurantDeposit() {
        return new RunningBillType(RESERVATION, "Table deposit", Reservations.MONEY, Reservations.MONEY, Reservations.MONEY, r -> r.is("state", "CANCELLED") ? BigDecimal.ZERO : r.number("deposit"), r -> null, null);
    }
    @Bean
    OpenDocument openReservation(Reservations rules, RunningBills bills, TransactionTemplate transaction, Company.Current companies) {
        return new OpenDocument(RESERVATION, r -> List.of(), List.of(new OpenDocument.Answer("confirm", "Yes, we are coming", true, r -> r.is("state", "BOOKED"), g -> rules.confirm(g.record())),
                new OpenDocument.Answer("cancel", "Cancel the table", false, r -> Reservations.COMING.contains(r.text("state")), g -> rules.cancel(g.record(), "By the guest" + (g.note() == null || g.note().isBlank() ? "" : ": " + g.note())))),
                new OpenDocument.Pay(r -> Reservations.COMING.contains(r.text("state")) ? words(companies, bills.payable(RESERVATION, r, null)) : null, (r, back) -> bills.start(transaction.execute(t -> bills.ask(RESERVATION, r, null, back)))));
    }

    @Bean
    RecordType restaurantEvent(Events rules, Access access) {
        return new RecordType(EVENT, "Party or catering", "Parties and catering", "restaurant.event", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "What, such as Birthday of Ada").asRequired().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true").asRequired(),
                Field.choice("state", "State", "QUOTE", "Quote", "SENT", "Sent", "AGREED", "Agreed", "DONE", "Over", "CANCELLED", "Cancelled", "DECLINED", "Declined").asReadOnly(), Field.choice("kind", "Where", "HERE", "In the restaurant", "AWAY", "Catering elsewhere").asRequired().startingWith("HERE"),
                date("date", "Date").asRequired(), Field.text("time", "Time, such as 19:30").asRequired(), whole("minutes", "Minutes").startingWith("240").hiddenInList(), whole("people", "People").asRequired(), date("finalOn", "Number of people is final on").hiddenInList(), Field.of("place", "Address, for catering", Kind.LONG_TEXT).hiddenInList(),
                yes("closes", "Nobody else can book a table then").hiddenInList(), Field.lines("menus", "Menus", "restaurant.event_menu", Field.link("menuId", "Menu", SET_MENU).asRequired(), whole("people", "People, empty for all"), money("price", "Price for one, empty for the menu's price")),
                Field.lines("extras", "Drinks, staff, transport and other things. A minus sign makes a discount", "restaurant.event_extra", Field.text("text", "What").asRequired(), decimal("quantity", "How many").asRequired().startingWith("1"), money("price", "Price for one, with tax").asRequired(), Field.link("itemId", "Item, for its tax", Catalogue.ITEM)),
                money("total", "Total, with tax").asReadOnly(), decimal("depositPercent", "Deposit, % of the total").hiddenInList(), money("deposit", "Deposit").asReadOnly().hiddenInList(), date("validUntil", "The quote counts until").hiddenInList(), Field.text("allergies", "Allergies").hiddenInList(),
                Field.lines("team", "Who works", "restaurant.event_person", Field.link("memberId", "Person", Field.MEMBER).asRequired(), Field.text("job", "Job"), Field.text("starts", "From"), Field.text("ends", "To")), lng("plan", "Plan of the day"), lng("terms", "Terms"), NOTE,
                moment("agreedAt", "Agreed at"), Field.text("agreedBy", "Accepted by").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(rules::check).afterSave(rules::saved).lockedWhen(Events::locked).beforeArchive(r -> { if (List.of("SENT", "AGREED").contains(r.text("state"))) throw Problem.conflict("Cancel this event first."); })
                .printed(r -> r.is("state", "AGREED") || r.is("state", "DONE") ? "Event" : "Quote", r -> r.text("terms"), "state", "note", "team", "terms", "closes", "agreedAt", "agreedBy", "minutes")
                .action(step(EVENT, "send", "Send the quote", true, access, rules::open, rules::send)).action(step(EVENT, "agree", "Mark as agreed", true, access, rules::open, rules::agree))
                .action(step(EVENT, "done", "It is over", true, access, r -> r.is("state", "AGREED"), rules::done)).action(step(EVENT, "cancel", "Cancel the event", true, access, r -> List.of("QUOTE", "SENT", "AGREED").contains(r.text("state")), rules::cancel))
                .action(step(EVENT, "again", "Open again", true, access, r -> List.of("CANCELLED", "DECLINED").contains(r.text("state")), rules::again));
    }
    @Bean RunningBillType restaurantEventBill() {
        return new RunningBillType(EVENT, "Event", Reservations.MONEY, Reservations.MONEY, Reservations.MONEY, null, r -> List.of("AGREED", "DONE", "CANCELLED").contains(r.text("state")) ? null : "The customer has to agree first.", null);
    }
    @Bean
    OpenDocument openRestaurantEvent(Events rules, RunningBills bills, TransactionTemplate transaction, Company.Current companies) {
        // First the deposit, and once it is paid the rest.
        java.util.function.Function<Rec, BigDecimal> most = r -> r.number("deposit") == null || bills.paid(EVENT, r.id()).compareTo(r.number("deposit")) >= 0 ? null : r.number("deposit").subtract(bills.paid(EVENT, r.id()));
        return new OpenDocument(EVENT, r -> List.of(), List.of(new OpenDocument.Answer("accept", "Accept", true, r -> r.is("state", "SENT"), rules::accepted), new OpenDocument.Answer("decline", "Decline", false, r -> r.is("state", "SENT"), rules::declined)),
                new OpenDocument.Pay(r -> r.is("state", "AGREED") || r.is("state", "DONE") ? words(companies, bills.payable(EVENT, r, most.apply(r))) : null, (r, back) -> bills.start(transaction.execute(t -> bills.ask(EVENT, r, most.apply(r), back)))));
    }

    @Bean
    RecordType restaurantWaiting(Reservations rules, Access access) {
        return new RecordType(WAITING, "Waiting party", "Waiting for a table", "restaurant.waiting", "name", NAME, Field.of("phone", "Phone", Kind.PHONE), whole("people", "People").asRequired().startingWith("2"), whole("quoted", "Minutes we said. Left empty, it is worked out"), Field.text("area", "Room or area they like").hiddenInList(), NOTE,
                Field.choice("state", "State", "WAITING", "Waiting", "CALLED", "Called", "SEATED", "Got a table", "LEFT", "Left").asReadOnly(), date("date", "Date").asReadOnly(), Field.of("cameAt", "Came at", Kind.MOMENT).asReadOnly(), moment("calledAt", "Called at"), moment("endedAt", "Done at"), Field.link("reservationId", "Reservation", RESERVATION).asReadOnly().hiddenInList())
                .sortedBy("-cameAt").beforeSave(rules::checkWaiting).lockedWhen(r -> List.of("SEATED", "LEFT").contains(r.text("state")) ? Optional.of("This party does not wait any more.") : Optional.empty())
                .action(step(WAITING, "call", "Table is ready", false, access, r -> r.is("state", "WAITING"), rules::call)).action(step(WAITING, "seat", "Seat them", false, access, r -> List.of("WAITING", "CALLED").contains(r.text("state")), r -> rules.seatWaiting(r, null)))
                .action(step(WAITING, "leave", "They left", false, access, r -> List.of("WAITING", "CALLED").contains(r.text("state")), rules::leave));
    }

    @Bean
    RecordType restaurantGuest(org.jooq.DSLContext db) {
        return new RecordType(GUEST, "Guest profile", "Guest profiles", "restaurant.guest", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Guest", Contacts.CONTACT).asRequired().hiddenInList(), yes("important", "Very important guest"), Field.text("allergies", "Allergies"), Field.text("diet", "Diet"),
                Field.link("tableId", "Table they like", Pos.TABLE), date("birthday", "Birthday").hiddenInList(), lng("likes", "What they like"), NOTE)
                .beforeSave(d -> {
                    if (d.link("contactId") == null) return;
                    d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class));
                    if (db.fetchOne("SELECT 1 FROM restaurant.guest WHERE contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), d.isNew() ? null : d.before().id()) != null) d.problem("contactId", "This guest has a profile already.");
                });
    }

    @Bean
    RecordType restaurantFeedback() {
        return new RecordType(FEEDBACK, "Guest opinion", "Guest opinions", "restaurant.feedback", "name", Field.text("name", "Guest").asReadOnly().searchable(), date("date", "Visit").asReadOnly(), whole("food", "Food, 1 to 5").asReadOnly(), whole("service", "Service, 1 to 5").asReadOnly(), whole("place", "Place, 1 to 5").asReadOnly(), Field.of("comment", "Comment", Kind.LONG_TEXT).asReadOnly(),
                Field.of("answer", "What we did about it", Kind.LONG_TEXT), Field.link("reservationId", "Reservation", RESERVATION).asReadOnly().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(), moment("answeredAt", "Handled at"))
                .sortedBy("-date").createdBySystem().beforeSave(d -> { if (d.text("answer") != null && d.get("answeredAt") == null) d.set("answeredAt", Reservations.now()); });
    }

    @Bean
    RecordType restaurantService() {
        return RecordType.forSetUp(SERVICE, "Service", "Services and opening times", "restaurant.service", "name", Field.text("name", "Name, such as Dinner").asRequired().searchable(), Field.text("opens", "First guests sit down at, such as 18:00").asRequired(), Field.text("lastSeating", "Last guests sit down at, such as 21:30").asRequired(),
                Field.lines("days", "Days of the week, empty for every day", "restaurant.service_day", Field.choice("weekday", "Day", WEEKDAYS).asRequired()), whole("stepMinutes", "A start every so many minutes").startingWith("15").hiddenInList(), whole("minutes", "Guests stay so many minutes").startingWith("120"),
                Field.lines("turns", "Other lengths by size", "restaurant.service_turn", whole("people", "Up to so many people").asRequired(), whole("minutes", "Minutes").asRequired()), whole("pace", "Most people who can start at the same time, for the kitchen"), whole("coversGoal", "Guests we want each time").hiddenInList(),
                date("fromDay", "Only from").hiddenInList(), date("toDay", "Only until").hiddenInList(), yes("online", "Can be booked online").startingWith("true"))
                .beforeSave(d -> {
                    for (var f : List.of("opens", "lastSeating")) if (d.text(f) != null && !Reservations.isTime(d.text(f))) d.problem(f, "Enter a time such as 18:00.");
                    if (d.problems().isEmpty() && d.text("opens") != null && d.text("lastSeating") != null && d.text("lastSeating").compareTo(d.text("opens")) < 0) d.problem("lastSeating", "This is before the first guests. For hours after midnight, make a second service that starts at 00:00.");
                    d.setIfEmpty("stepMinutes", 15);
                    d.setIfEmpty("minutes", 120);
                    between(d, "stepMinutes", 5, 240);
                    between(d, "minutes", 15, 720);
                    between(d, "pace", 1, 10_000);
                    between(d, "coversGoal", 1, 100_000);
                    if (d.get("fromDay") != null && d.get("toDay") != null && d.date("toDay").isBefore(d.date("fromDay"))) d.problem("toDay", "This is before the first day.");
                    var turns = d.lines("turns");
                    for (int i = 0; i < turns.size(); i++) if (turns.get(i).get("minutes") instanceof Integer n && (n < 15 || n > 720)) d.problem("turns." + i + ".minutes", "Use 15 to 720.");
                });
    }
    @Bean
    RecordType restaurantClosedDay() {
        return RecordType.forSetUp(CLOSED_DAY, "Closed day", "Closed days", "restaurant.closed_day", "name", Field.text("name", "Why").asRequired().searchable(), date("startsOn", "First day").asRequired().startingWith("TODAY"), date("endsOn", "Last day"), Field.link("serviceId", "Only this service", SERVICE)).sortedBy("-startsOn")
                .beforeSave(d -> { d.setIfEmpty("endsOn", d.get("startsOn")); if (d.get("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day."); });
    }
    @Bean
    RecordType restaurantTableRule(org.jooq.DSLContext db) {
        return RecordType.forSetUp(TABLE_RULE, "Table rule", "Table rules", "restaurant.table_rule", "name", Field.text("name", "Table").asReadOnly().searchable(), Field.link("tableId", "Table", Pos.TABLE).asRequired().hiddenInList(), whole("least", "Fewest people").startingWith("1"), yes("online", "Can be booked online").startingWith("true"),
                yes("walkIns", "Kept for guests without a reservation"), Field.text("about", "About it, such as By the window"))
                .beforeSave(d -> {
                    d.setIfEmpty("least", 1);
                    if (d.link("tableId") == null) return;
                    var t = db.fetchSingle("SELECT name, coalesce(seats, 4) FROM pos.dining_table WHERE id = ?::uuid", d.link("tableId"));
                    d.set("name", t.get(0));
                    between(d, "least", 1, t.get(1, Integer.class));
                    if (db.fetchOne("SELECT 1 FROM restaurant.table_rule WHERE table_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("tableId"), d.isNew() ? null : d.before().id()) != null) d.problem("tableId", "This table has a rule already.");
                });
    }
    @Bean
    RecordType restaurantTableGroup() {
        return RecordType.forSetUp(TABLE_GROUP, "Tables together", "Tables together", "restaurant.table_group", "name", Field.text("name", "Name, such as 4 + 5").asRequired().searchable(), Field.lines("tables", "Tables that are pushed together", "restaurant.table_group_part", Field.link("tableId", "Table", Pos.TABLE).asRequired()),
                whole("least", "Fewest people").asRequired(), whole("seats", "Seats together").asRequired(), yes("online", "Can be booked online").startingWith("true"))
                .beforeSave(d -> {
                    between(d, "least", 1, 1000);
                    between(d, "seats", 1, 1000);
                    if (d.get("least") instanceof Integer a && d.get("seats") instanceof Integer b && b < a) d.problem("seats", "This is less than the fewest people.");
                    var ids = d.lines("tables").stream().map(l -> l.get("tableId")).filter(java.util.Objects::nonNull).toList();
                    if (ids.size() < 2 || ids.size() != java.util.Set.copyOf(ids).size()) d.problem("tables", "Choose at least two different tables.");
                });
    }

    @Bean
    RecordType restaurantDish(com.modulyard.catalogue.ItemLookup items, Company.Current companies) {
        return new RecordType(DISH, "Dish", "Dishes and allergens", "restaurant.dish", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("itemId", "Item that is sold", Catalogue.ITEM).asRequired().hiddenInList(), Field.text("part", "Part of the menu, such as Starters"), lng("about", "About it, for guests"),
                Field.choice("diet", "Fits", "VEGAN", "Vegan", "VEGETARIAN", "Vegetarian", "FISH", "With fish", "MEAT", "With meat"), yes("halal", "Halal").hiddenInList(), whole("spicy", "Spicy, 0 to 3").hiddenInList(),
                Field.lines("allergens", "Allergens", "restaurant.dish_allergen", Field.choice("allergen", "Allergen", ALLERGENS).asRequired(), yes("traces", "Only traces")), date("checkedOn", "Allergens checked on"), Field.text("portion", "Portion, such as 350 g").hiddenInList(),
                decimal("calories", "Calories, kcal").hiddenInList(), decimal("protein", "Protein, g").hiddenInList(), decimal("carbs", "Carbohydrate, g").hiddenInList(), decimal("fat", "Fat, g").hiddenInList(), decimal("salt", "Salt, g").hiddenInList(), whole("place", "Place in the list").startingWith("0").hiddenInList(), yes("online", "On the online menu").startingWith("true"))
                .sortedBy("name").beforeSave(d -> {
                    if (d.link("itemId") != null) d.set("name", items.get(d.link("itemId")).name());
                    d.setIfEmpty("place", 0);
                    between(d, "spicy", 0, 3);
                    for (var f : List.of("calories", "protein", "carbs", "fat", "salt")) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero.");
                    var all = d.lines("allergens").stream().map(l -> l.get("allergen")).toList();
                    if (all.size() != new java.util.HashSet<>(all).size()) d.problem("allergens", "An allergen is here twice.");
                    // Whoever changes the allergens has looked at them.
                    if (d.get("checkedOn") == null && !all.isEmpty()) d.set("checkedOn", companies.get().today());
                });
    }
    @Bean
    RecordType restaurantSetMenu() {
        return new RecordType(SET_MENU, "Set menu", "Set menus", "restaurant.set_menu", "name", NAME, money("price", "Price for one, with tax").asRequired(), whole("least", "For at least so many people").startingWith("1"), Field.link("itemId", "Item, for its tax", Catalogue.ITEM).hiddenInList(), lng("about", "About it, for guests"),
                Field.lines("dishes", "Dishes", "restaurant.set_menu_dish", Field.choice("course", "Course", "WELCOME", "Welcome", "STARTER", "Starter", "SOUP", "Soup", "MAIN", "Main course", "SIDE", "Side dish", "DESSERT", "Dessert", "DRINK", "Drink").asRequired(), Field.text("dish", "Dish").asRequired(), Field.link("dishId", "With the allergens of", DISH), decimal("eachMakes", "Portions for one person").startingWith("1")))
                .beforeSave(d -> { d.setIfEmpty("least", 1); between(d, "least", 1, 100_000); if (d.number("price") != null && d.number("price").signum() <= 0) d.problem("price", "Enter an amount above zero."); });
    }

    @Bean
    RecordType restaurantPrepItem() {
        return RecordType.forSetUp(PREP_ITEM, "Thing to prepare", "Things to prepare", "restaurant.prep_item", "name", NAME, Field.text("station", "Station, such as Cold kitchen"), Field.text("unit", "Counted in, such as litres").asRequired(),
                decimal("monday", "Monday").hiddenInList(), decimal("tuesday", "Tuesday").hiddenInList(), decimal("wednesday", "Wednesday").hiddenInList(), decimal("thursday", "Thursday").hiddenInList(), decimal("friday", "Friday").hiddenInList(), decimal("saturday", "Saturday").hiddenInList(), decimal("sunday", "Sunday").hiddenInList(),
                decimal("eachGuest", "And so much for each reserved guest"), whole("keepsDays", "Can be used for so many days").startingWith("1"), whole("minutes", "Minutes of work").hiddenInList(), lng("how", "How to make it")).beforeSave(Kitchen::checkPrep);
    }
    @Bean
    RecordType restaurantWaste(Kitchen kitchen) {
        return new RecordType(WASTE, "Waste", "Waste", "restaurant.waste", "name", Field.text("name", "Name").asReadOnly().searchable(), date("date", "Date").startingWith("TODAY"), Field.link("itemId", "Item or dish", Catalogue.ITEM).hiddenInList(), Field.text("what", "Or something else").hiddenInList(), decimal("quantity", "How much").asRequired(), Field.text("unit", "Counted in"),
                Field.choice("reason", "Why", "OLD", "Too old", "SPOILED", "Went bad", "MISTAKE", "Kitchen mistake", "RETURNED", "Sent back by a guest", "PLATE", "Left on plates", "TOO_MUCH", "Made too much", "DROPPED", "Dropped or broken", "OTHER", "Something else").asRequired(), money("cost", "What it cost. Left empty, it is worked out for an item"), Field.text("station", "Station").hiddenInList(), NOTE,
                Field.of("photo", "Photo", Kind.FILE).hiddenInList()).sortedBy("-date").beforeSave(kitchen::checkWaste);
    }
    @Bean
    RecordType restaurantSafetyPoint() {
        return RecordType.forSetUp(SAFETY_POINT, "Thing to check", "Things to check", "restaurant.safety_point", "name", Field.text("name", "Name, such as Fridge 1").asRequired().searchable(), Field.choice("kind", "Kind", "TEMPERATURE", "Temperature", "YES_NO", "Fine or not").asRequired().startingWith("TEMPERATURE"), decimal("low", "Lowest that is fine, °C"), decimal("high", "Highest that is fine, °C"),
                whole("times", "Times a day").startingWith("1"), whole("everyDays", "Every so many days").startingWith("1"), lng("whatToDo", "What to do when it is not fine")).beforeSave(Kitchen::checkPoint);
    }
    @Bean
    RecordType restaurantSafetyCheck(Kitchen kitchen) {
        return new RecordType(SAFETY_CHECK, "Food safety check", "Food safety checks", "restaurant.safety_check", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("pointId", "What", SAFETY_POINT).asRequired().hiddenInList(), date("date", "Date").startingWith("TODAY"), decimal("reading", "Temperature, °C"), yes("fine", "Fine"), Field.of("action", "What was done about it", Kind.LONG_TEXT), NOTE)
                .sortedBy("-date").beforeSave(kitchen::checkCheck).lockedWhen(r -> Optional.of("A check stays as it was written down. Add another one to correct it.")).beforeArchive(r -> { throw Problem.conflict("A check stays as it was written down."); });
    }
    @Bean
    RecordType restaurantTipShare(Kitchen kitchen) {
        return new RecordType(TIP_SHARE, "Tips to share", "Tips to share", "restaurant.tip_share", "name", Field.text("name", "Days").asReadOnly().searchable(), date("startsOn", "First day").asRequired(), date("endsOn", "Last day").asRequired(), money("tips", "Tips from the till").asReadOnly(), money("extra", "Tips in cash beside the till"), money("keep", "Kept back, such as for card fees").hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Draft", "FINAL", "Final").asReadOnly(), Field.lines("parts", "Who shares. Hours times points decide how much", "restaurant.tip_part", Field.text("person", "Person").asRequired(), Field.text("job", "Job"), decimal("hours", "Hours").asRequired(), decimal("points", "Points").startingWith("1"), money("amount", "Amount").asReadOnly()), NOTE)
                .sortedBy("-startsOn").beforeSave(kitchen::checkTips).lockedWhen(r -> r.is("state", "FINAL") ? Optional.of("Open it again to change it.") : Optional.empty()).printed(r -> "Tips", r -> null, "state")
                .action(new Action("final", "Make it final", TIP_SHARE + ".edit", true, r -> r.is("state", "DRAFT"), kitchen::finalTips)).action(new Action("again", "Open again", TIP_SHARE + ".edit", true, r -> r.is("state", "FINAL"), kitchen::openTips));
    }

    @Bean
    ModuleManifest restaurantManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(KITCHEN, "Use the kitchen list and write down checks", false), new Permission(Reservations.OVERRIDE, "Seat more guests than the opening times and the kitchen allow", false, Staff.NOTHING),
                new Permission(Reservations.MONEY, "Record deposits, payments and invoices of the restaurant", false, Staff.NOTHING), new Permission(REPORTS, "See restaurant reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change restaurant settings", false, Staff.NOTHING)));
        for (var key : List.of(RESERVATION, WAITING, GUEST, EVENT, FEEDBACK, SET_MENU, DISH, WASTE, SAFETY_CHECK, TIP_SHARE, SERVICE, CLOSED_DAY, TABLE_RULE, TABLE_GROUP, PREP_ITEM, SAFETY_POINT)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> {
            // Tips are pay, so they start with those who decide about pay.
            for (var p : t.permissions()) all.add(key.equals(TIP_SHARE) ? p.forStaff(Staff.NOTHING) : p);
        });
        return new ModuleManifest("restaurant", "Restaurant", List.of("contacts", "catalogue", "accounting", "pos"), all);
    }
}
