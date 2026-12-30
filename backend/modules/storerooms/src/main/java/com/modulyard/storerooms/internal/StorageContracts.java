package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.CONTRACT;
import static java.math.BigDecimal.ZERO;

import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class StorageContracts {

    record Start(UUID roomId, UUID contactId, LocalDate startsOn, BigDecimal price, BigDecimal deposit, Integer months, BigDecimal discount, Integer discountMonths,
                 String insurance, BigDecimal goodsValue, String name, String email, String phone, String secondName, String secondEmail, String terms, String signature, boolean agreed, UUID requestKey) {}
    record Contract(UUID id, String number, UUID house, UUID contact, LocalDate start, LocalDate end, String state, BigDecimal price, BigDecimal deposit, BigDecimal held,
                    int months, BigDecimal discount, int discountMonths, int noticeDays, String insurance, BigDecimal goodsValue, String email, String phone, String secondName,
                    String secondEmail, String terms, String signature, UUID key, OffsetDateTime expires, boolean paidHold, BigDecimal taken, BigDecimal used) {}
    record Room(UUID id, UUID house, UUID floor, String name, String size, BigDecimal price, BigDecimal deposit) {}
    record Stay(UUID id, UUID room, LocalDate start, LocalDate end) {}

    static final String LIVE = "s.live AND daterange(s.from_on, s.until_on, '[)') @> ?::date";
    private final DSLContext db;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Jobs jobs;
    private final String web;
    private final ObjectProvider<RunningBills> bills;
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    StorageContracts(DSLContext db, Numbers numbers, Company.Current companies, Jobs jobs, ObjectProvider<RunningBills> bills, @Value("${modulyard.web-url}") String web) {
        this.bills = bills;
        this.db = db;
        this.numbers = numbers;
        this.companies = companies;
        this.jobs = jobs;
        this.web = web;
    }

    LocalDate today() { return companies.get().today(); }
    UUID company() { return Actor.current().requireCompany(); }
    String bookingPage() { return web + "/rent-a-room/" + company(); }
    String renterPage(Contract c) { return web + "/my-storage/" + company() + "/" + c.key(); }
    BigDecimal rounded(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    // Every lifecycle change takes this lock before taking record locks. Runs and payment callbacks use the same order.
    void serialize() { db.fetch("SELECT pg_advisory_xact_lock(hashtextextended('storerooms:' || platform.current_company()::text, 0))"); }

    Contract get(UUID id, boolean lock) {
        var r = db.fetchOne("SELECT * FROM storerooms.contract WHERE id = ?::uuid" + (lock ? " FOR UPDATE" : ""), id);
        if (r == null) throw Problem.notFound();
        return contract(r);
    }

    Contract byKey(UUID key) {
        return db.fetchOptional("SELECT * FROM storerooms.contract WHERE key = ?::uuid AND state IN ('ACTIVE','ENDED')", key)
                .map(StorageContracts::contract).orElseThrow(Problem::notFound);
    }

    private static Contract contract(Record r) {
        return new Contract(r.get("id", UUID.class), r.get("name", String.class), r.get("house_id", UUID.class), r.get("contact_id", UUID.class), r.get("starts_on", LocalDate.class),
                r.get("ends_on", LocalDate.class), r.get("state", String.class), r.get("price", BigDecimal.class), r.get("deposit", BigDecimal.class), r.get("held", BigDecimal.class),
                r.get("months", Integer.class), r.get("discount", BigDecimal.class), r.get("discount_months", Integer.class), r.get("notice_days", Integer.class), r.get("insurance", String.class),
                r.get("goods_value", BigDecimal.class), r.get("email", String.class), r.get("phone", String.class), r.get("second_name", String.class), r.get("second_email", String.class),
                r.get("terms", String.class), r.get("signature", String.class), r.get("key", UUID.class), r.get("expires_at", OffsetDateTime.class), r.get("paid_hold", Boolean.class), r.get("taken", BigDecimal.class), r.get("used", BigDecimal.class));
    }

    Room room(UUID id, boolean lock) {
        var r = db.fetchOne("""
                SELECT r.id, f.house_id, r.floor_id, r.name, r.size, r.price, r.deposit
                  FROM storerooms.room r JOIN storerooms.floor f ON f.id = r.floor_id JOIN storerooms.house h ON h.id = f.house_id
                 WHERE r.id = ?::uuid AND NOT r.out_of_use AND r.archived_at IS NULL AND f.archived_at IS NULL AND h.archived_at IS NULL
                """ + (lock ? " FOR UPDATE OF r" : ""), id);
        if (r == null) throw Problem.invalidField("roomId", "Choose a room in use.");
        return new Room(id, r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class));
    }

    Record house(UUID id) {
        return db.fetchOptional("SELECT * FROM storerooms.house WHERE id = ?::uuid AND archived_at IS NULL", id).orElseThrow(Problem::notFound);
    }

    private void free(UUID room, LocalDate start, LocalDate end) {
        if (db.fetchOne("SELECT id FROM storerooms.stay WHERE room_id = ?::uuid AND live AND daterange(from_on, until_on, '[)') && daterange(?::date, ?::date, '[)') LIMIT 1", room, start, end) != null)
            throw Problem.invalidField("roomId", "This room is already taken for these days.");
    }

    static LocalDate month(LocalDate day) { return day.withDayOfMonth(1); }
    static BigDecimal prorate(BigDecimal monthly, int days, int daysInMonth) {
        return monthly.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(daysInMonth), 12, RoundingMode.HALF_UP);
    }

    BigDecimal amount(BigDecimal value, String field, BigDecimal fallback) {
        if (value == null) value = fallback;
        if (value == null || value.signum() < 0 || value.compareTo(new BigDecimal("1000000000")) > 0 || rounded(value).compareTo(value) != 0)
            throw Problem.invalidField(field, "Enter a valid amount of zero or more.");
        return value;
    }

    static String required(String text, String field, int limit) {
        if (text == null || text.isBlank() || text.length() > limit) throw Problem.invalidField(field, "Fill in this field, using at most " + limit + " characters.");
        return text.strip();
    }

    static String optional(String text, int limit) {
        var value = Visitors.text(text, limit);
        return value.isEmpty() ? null : value;
    }

    Contract start(Start a, UUID contact, boolean online, boolean pay) {
        serialize();
        expire();
        if (a.requestKey() == null) throw Problem.invalidField("requestKey", "Open a fresh form and try again.");
        var existing = db.fetchOne("SELECT * FROM storerooms.contract WHERE request_key = ?::uuid", a.requestKey());
        if (existing != null) {
            var c = contract(existing);
            if (!contact.equals(c.contact()) || online && !java.util.Objects.equals(optional(a.email(), 200), c.email()))
                throw Problem.conflict("Open a fresh form and try again.");
            return c;
        }

        var r = room(a.roomId(), true);
        var h = house(r.house());
        if (online && !h.get("online", Boolean.class)) throw Problem.notFound();
        if (a.startsOn() == null || a.startsOn().isAfter(today().plusYears(1)) || online && a.startsOn().isBefore(today()))
            throw Problem.invalidField("startsOn", "Choose a start date within the next year.");
        free(r.id(), a.startsOn(), null);
        var person = db.fetchOne("SELECT name, email, phone FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL AND NOT blocked", contact);
        if (person == null) throw Problem.invalidField("contactId", "Choose a customer.");
        if (!a.agreed()) throw Problem.invalidField("agreed", "Confirm that the terms were accepted.");
        var signature = required(a.signature(), "signature", 200);
        var terms = h.get("terms", String.class);
        if (terms == null || terms.isBlank()) throw Problem.invalid("Enter the rental terms on the house first.");
        if (online && !terms.equals(a.terms())) throw Problem.conflict("The terms changed. Read the latest terms and sign again.");
        var email = optional(online ? a.email() : person.get(1, String.class), 200);
        var phone = optional(online ? a.phone() : person.get(2, String.class), 40);
        var secondName = optional(a.secondName(), 200);
        var secondEmail = optional(a.secondEmail(), 200);
        if (secondName != null || secondEmail != null) {
            if (secondName == null) throw Problem.invalidField("secondName", "Enter the second person's name.");
            if (secondEmail == null || !secondEmail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw Problem.invalidField("secondEmail", "Enter a complete email address.");
        }
        var price = amount(online ? null : a.price(), "price", r.price());
        var deposit = amount(online ? null : a.deposit(), "deposit", r.deposit());
        int months = online || a.months() == null ? 1 : a.months();
        if (!List.of(1, 3, 12).contains(months)) throw Problem.invalidField("months", "Choose 1, 3 or 12 months.");
        var discount = online || a.discount() == null ? ZERO : a.discount();
        int discounted = online || a.discountMonths() == null ? 0 : a.discountMonths();
        if (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0 || discount.scale() > 4) throw Problem.invalidField("discount", "Enter a percent from 0 to 100.");
        if (discounted < 0 || discounted > 24) throw Problem.invalidField("discountMonths", "Enter 0 to 24 months.");
        var insurance = a.insurance() == null ? "NONE" : a.insurance();
        if (!List.of("NONE", "BASIC", "EXTENDED").contains(insurance)) throw Problem.invalidField("insurance", "Choose an insurance level.");
        var value = amount(a.goodsValue(), "goodsValue", ZERO);
        var number = numbers.next("STC", today());
        var state = online ? "HELD" : "ACTIVE";
        var id = db.fetchSingle("""
                INSERT INTO storerooms.contract (company_id, name, contact_id, house_id, starts_on, state, price, deposit, months, discount, discount_months,
                    notice_days, insurance, goods_value, email, phone, terms, signature, second_name, second_email, expires_at, paid_hold, request_key, owner_id, created_by)
                VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::date, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN now() + interval '30 minutes' END, ?, ?::uuid, ?::uuid, ?::uuid)
                RETURNING id""", company(), number, contact, r.house(), a.startsOn(), state, price, deposit, months, discount, discounted,
                h.get("notice_days"), insurance, value, email, phone, terms, signature, secondName, secondEmail, online, pay, a.requestKey(),
                Actor.current().userId(), Actor.current().userId()).get(0, UUID.class);
        insertStay(id, r.id(), a.startsOn(), null, price);
        var c = get(id, false);
        if (!online) passes(c);
        else jobs.addAt("storerooms.hold", new Hold(id), c.expires().plusSeconds(5));
        if (online && !pay) mail(c.email(), "Your storage reservation", "Reservation " + c.number() + " is held for 30 minutes. Confirm it using this link:\n" + bookingPage() + "?confirm=" + c.key());
        return c;
    }

    private void insertStay(UUID contract, UUID room, LocalDate from, LocalDate until, BigDecimal price) {
        db.execute("INSERT INTO storerooms.stay (company_id, contract_id, room_id, from_on, until_on, price) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?::date, ?)", company(), contract, room, from, until, price);
    }

    record Hold(UUID contract) {}

    /** Rooms come back when nobody confirmed or paid in time. Somebody who is on the page of the payment service keeps the room a little longer. */
    void expire() {
        for (var r : db.fetch("SELECT id FROM storerooms.contract WHERE state = 'HELD' AND expires_at <= now() ORDER BY id LIMIT 200 FOR UPDATE")) {
            var id = r.get(0, UUID.class);
            if (bills.getObject().paying(CONTRACT, id)) {
                db.execute("UPDATE storerooms.contract SET expires_at = now() + interval '10 minutes' WHERE id = ?::uuid", id);
                jobs.addAt("storerooms.hold", new Hold(id), OffsetDateTime.now().plusMinutes(10).plusSeconds(5));
                continue;
            }
            db.execute("UPDATE storerooms.contract SET state = 'EXPIRED', updated_at = now(), version = version + 1 WHERE id = ?::uuid", id);
            db.execute("UPDATE storerooms.stay SET live = false WHERE contract_id = ?::uuid", id);
        }
    }

    /** The page of the payment service stays open for an hour. */
    void keep(Contract c) {
        db.execute("UPDATE storerooms.contract SET expires_at = greatest(expires_at, now() + interval '65 minutes') WHERE id = ?::uuid AND state = 'HELD'", c.id());
    }

    Contract activate(Contract c) {
        if (!c.state().equals("HELD") || !c.expires().isAfter(OffsetDateTime.now())) throw Problem.conflict("This reservation has ended.");
        db.execute("UPDATE storerooms.contract SET state = 'ACTIVE', updated_at = now(), version = version + 1 WHERE id = ?::uuid", c.id());
        passes(c);
        return get(c.id(), false);
    }

    private void passes(Contract c) {
        var primary = pass(c, "RENTER");
        mail(c.email(), "Your storage agreement " + c.number(), "Your access code is " + primary + ". Keep it private.\n\nYour agreement and bills:\n" + renterPage(c));
        if (c.secondName() != null) mail(c.secondEmail(), "Your storage access code", "Your access code for " + c.number() + " is " + pass(c, "SECOND") + ". Keep it private.");
    }

    /** Eight digits, so they can be typed on the keypad of any gate. No two people of one house have the same, also not later. */
    private String pass(Contract c, String person) {
        for (int i = 0; i < 20; i++) {
            var code = "%08d".formatted(RANDOM.nextInt(100_000_000));
            if (db.execute("""
                    INSERT INTO storerooms.access_pass (company_id, house_id, contract_id, person, code) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, house_id, code) DO NOTHING""", company(), c.house(), c.id(), person, code) == 1) return code;
        }
        throw Problem.conflict("No free code was found. Please try again.");
    }

    /** The old code stops working at once. */
    void renew(Contract c, String person) {
        active(c);
        if (!List.of("RENTER", "SECOND").contains(person)) throw Problem.invalidField("person", "Choose whose code it is.");
        if (person.equals("SECOND") && c.secondName() == null) throw Problem.conflict("Add the second person first.");
        // The row stays for the log of the gate, under a person of the past.
        db.execute("UPDATE storerooms.access_pass SET disabled = true, person = 'OLD:' || id WHERE contract_id = ?::uuid AND person = ?", c.id(), person);
        var code = pass(c, person);
        mail(person.equals("RENTER") ? c.email() : c.secondEmail(), "Your new storage access code", "The new code for " + c.number() + " is " + code + ". The old one does not work any more.");
    }

    /** @param name empty to take the second person away */
    void second(Contract c, String name, String email) {
        active(c);
        var who = optional(name, 200);
        var to = optional(email, 200);
        if (who != null) Visitors.check(who, to);
        db.execute("UPDATE storerooms.contract SET second_name = ?, second_email = ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", who, who == null ? null : to, c.id());
        db.execute("UPDATE storerooms.access_pass SET disabled = true, person = 'OLD:' || id WHERE contract_id = ?::uuid AND person = 'SECOND'", c.id());
        if (who != null) mail(to, "Your storage access code", "Your access code for " + c.number() + " is " + pass(get(c.id(), false), "SECOND") + ". Keep it private.");
    }

    String primaryCode(Contract c) {
        return db.fetchOptional("SELECT code FROM storerooms.access_pass WHERE contract_id = ?::uuid AND person = 'RENTER' AND NOT disabled", c.id()).map(r -> r.get(0, String.class)).orElse(null);
    }

    void mail(String address, String subject, String text) {
        if (address != null) jobs.add(Email.KIND, new Email(address, subject, text + "\n\n" + companies.get().name()));
    }

    void active(Contract c) {
        if (!c.state().equals("ACTIVE")) throw Problem.conflict("This contract is not active.");
    }

    Stay lastStay(Contract c) {
        return db.fetchSingle("SELECT id, room_id, from_on, until_on FROM storerooms.stay WHERE contract_id = ?::uuid AND live ORDER BY from_on DESC LIMIT 1 FOR UPDATE", c.id())
                .map(r -> new Stay(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class)));
    }

    void move(Contract c, UUID roomId, LocalDate day) {
        active(c);
        var old = lastStay(c);
        if (day == null || day.isBefore(old.start()) || day.isAfter(today()) || c.end() != null && !day.isBefore(c.end()))
            throw Problem.invalidField("day", "Choose a day from the current room's start through today, before the end of the contract.");
        var next = room(roomId, true);
        if (!next.house().equals(c.house()) || next.id().equals(old.room())) throw Problem.invalidField("roomId", "Choose another room in this house.");
        free(next.id(), day, c.end());
        db.execute(day.equals(old.start()) ? "UPDATE storerooms.stay SET live = false WHERE id = ?::uuid" : "UPDATE storerooms.stay SET until_on = ?::date WHERE id = ?::uuid",
                day.equals(old.start()) ? new Object[]{old.id()} : new Object[]{day, old.id()});
        insertStay(c.id(), next.id(), day, c.end(), amount(null, "price", next.price()));
    }

    void notice(Contract c, LocalDate until) {
        active(c);
        var s = lastStay(c);
        if (until == null || until.isBefore(today().plusDays(c.noticeDays())) || !until.isAfter(s.start()))
            throw Problem.invalidField("until", "Choose a day after the start and at least " + c.noticeDays() + " days from today.");
        if (c.end() != null && until.isAfter(c.end())) throw Problem.invalidField("until", "Contact the desk to arrange a later day.");
        db.execute("UPDATE storerooms.stay SET until_on = ?::date WHERE id = ?::uuid", until, s.id());
        db.execute("UPDATE storerooms.contract SET ends_on = ?::date, updated_at = now(), version = version + 1 WHERE id = ?::uuid", until, c.id());
    }

    /** The last step with a late payer: the rental ends without notice. */
    void clear(Contract c) {
        active(c);
        var s = lastStay(c);
        var until = s.start().isBefore(today()) ? today() : s.start().plusDays(1);
        if (c.end() != null && !until.isBefore(c.end())) return;
        db.execute("UPDATE storerooms.stay SET until_on = ?::date WHERE id = ?::uuid", until, s.id());
        db.execute("UPDATE storerooms.contract SET ends_on = ?::date, updated_at = now(), version = version + 1 WHERE id = ?::uuid", until, c.id());
    }

    void finish(Contract c, String inspection) {
        active(c);
        if (c.end() == null || c.end().isAfter(today())) throw Problem.conflict("Record notice and wait until the first day after the rental.");
        if (db.fetchOne("SELECT 1 FROM storerooms.goods WHERE contract_id = ?::uuid AND remaining > 0 LIMIT 1", c.id()) != null)
            throw Problem.conflict("Complete the orders for the boxes still here first.");
        db.execute("UPDATE storerooms.contract SET state = 'ENDED', inspection = ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", required(inspection, "inspection", 3000), c.id());
        db.execute("UPDATE storerooms.access_pass SET disabled = true WHERE contract_id = ?::uuid", c.id());
    }

    void rise(Contract c, LocalDate from, BigDecimal price) {
        active(c);
        int days = house(c.house()).get("rise_days", Integer.class);
        if (from == null || from.isBefore(today().plusDays(days)) || c.end() != null && !from.isBefore(c.end()))
            throw Problem.invalidField("day", "Choose a date at least " + days + " days away and before the rental ends.");
        if (c.email() == null) throw Problem.invalid("Add the customer's email before scheduling a rise.");
        var amount = amount(price, "price", null);
        if (db.execute("INSERT INTO storerooms.price_change (company_id, contract_id, starts_on, price, told_on) VALUES (?::uuid, ?::uuid, ?::date, ?, ?::date) ON CONFLICT DO NOTHING", company(), c.id(), from, amount, today()) == 0)
            throw Problem.conflict("A price change is already set for this day.");
        mail(c.email(), "A change to your storage price", "The monthly price for " + c.number() + " changes to " + companies.get().currencyCode() + " " + amount.toPlainString() + " on " + from + ".\n\n" + renterPage(c));
    }

    BigDecimal rent(Contract c, LocalDate month) {
        var end = month.plusMonths(1);
        var stays = db.fetch("SELECT from_on, until_on, price FROM storerooms.stay WHERE contract_id = ?::uuid AND live AND from_on < ?::date AND (until_on IS NULL OR until_on > ?::date) ORDER BY from_on", c.id(), end, month);
        var changes = db.fetch("SELECT starts_on, price FROM storerooms.price_change WHERE contract_id = ?::uuid AND starts_on < ?::date ORDER BY starts_on DESC", c.id(), end);
        var total = ZERO;
        for (var s : stays) {
            var first = s.get(0, LocalDate.class);
            var last = s.get(1, LocalDate.class);
            var rate = s.get(2, BigDecimal.class);
            for (var day = first.isAfter(month) ? first : month; day.isBefore(end) && (last == null || day.isBefore(last)); day = day.plusDays(1)) {
                var at = day;
                total = total.add(changes.stream().filter(r -> !r.get(0, LocalDate.class).isAfter(at) && !r.get(0, LocalDate.class).isBefore(first))
                        .findFirst().map(r -> r.get(1, BigDecimal.class)).orElse(rate));
            }
        }
        if (YearMonth.from(month).isBefore(YearMonth.from(c.start()).plusMonths(c.discountMonths())))
            total = total.multiply(BigDecimal.ONE.subtract(c.discount().movePointLeft(2)));
        return rounded(prorate(total, 1, month.lengthOfMonth()));
    }
}
