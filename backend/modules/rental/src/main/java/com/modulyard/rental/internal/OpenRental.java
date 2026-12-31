package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The page where customers see what is free on their days. Asking makes a quote, which goes to their email. Only accepting it there keeps
 * the place, so a wrong or invented address never blocks anything.
 */
@RestController
@RequestMapping("/api/open/rental/{company}")
class OpenRental {

    /** @param price for one, for the whole time; @param free null when no days are chosen yet */
    record Thing(UUID id, String name, String about, List<String> parts, List<String> papers, String price, BigDecimal amount, String deposit, Long free) {}
    /** @param ways the branches it may be brought back to from the chosen one; @param oneWay what that costs more for each unit or kit, null when nothing */
    record Page(String company, String note, String terms, String opens, LocalDate today, List<Thing> things, List<Items.Place> branches, List<UUID> ways, String oneWay) {}
    record Choice(UUID item, int quantity) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Wish(LocalDate startDate, String startTime, LocalDate endDate, String endTime, List<Choice> items, String name, String email, String phone, String note, String website, UUID branch, UUID returnBranch) {}
    record Asked(String number, String email) {}

    private static final int LOOKS = 300, SENDS = 10, AHEAD_DAYS = 730, MOST_THINGS = 200;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Items items;
    private final Contracts contracts;
    private final Settings settings;
    private final Throttle throttle;

    OpenRental(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Items items, Contracts contracts, Settings settings, Throttle throttle) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.items = items;
        this.contracts = contracts;
        this.settings = settings;
        this.throttle = throttle;
    }

    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("rental page", request.getRemoteAddr(), LOOKS);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'rental' = ANY(modules_off) LIMIT 1") == null || !settings.get().online()) throw Problem.notFound();
                return work.get();
            }));
        }
    }

    private record Span(ZonedDateTime from, ZonedDateTime to) {}

    private Span span(LocalDate startDate, String startTime, LocalDate endDate, String endTime) {
        var opens = settings.get().opens();
        var zone = companies.get().timeZone();
        for (var time : new String[] {startTime, endTime}) if (time != null && !Terms.clock(time)) throw Problem.invalid("Enter a time such as 09:00.");
        if (startDate == null) throw Problem.invalidField("startDate", "Choose the first day.");
        if (endDate == null) throw Problem.invalidField("endDate", "Choose the last day.");
        var from = Contracts.at(startDate, startTime == null ? opens : startTime, zone);
        var to = Contracts.at(endDate, endTime == null ? opens : endTime, zone);
        var now = ZonedDateTime.now(zone);
        if (from.isBefore(now)) throw Problem.invalidField("startDate", "This time has passed. Choose a later one.");
        if (from.isAfter(now.plusDays(AHEAD_DAYS))) throw Problem.invalidField("startDate", "Choose a day within two years.");
        if (!to.isAfter(from)) throw Problem.invalidField("endDate", "The end has to be after the start.");
        if (ChronoUnit.DAYS.between(from, to) > 365) throw Problem.invalidField("endDate", "Contact us for more than a year.");
        return new Span(from, to);
    }

    /** What it costs to bring it back elsewhere. Stops when a branch is not one of ours, or the way is not offered. */
    private BigDecimal way(List<Items.Place> branches, UUID from, UUID to) {
        for (var b : new UUID[] {from, to}) if (b != null && branches.stream().noneMatch(x -> x.id().equals(b))) throw Problem.notFound();
        if (from == null || to == null) return null;
        var price = items.oneWay(from, to);
        if (price == null) throw Problem.invalidField("returnBranch", "It cannot be brought back there.");
        return price;
    }

    private String money(BigDecimal amount) { return amount == null || amount.signum() == 0 ? null : companies.get().currencyCode() + " " + companies.get().money(amount); }

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, @RequestParam(required = false) LocalDate startDate, @RequestParam(required = false) String startTime, @RequestParam(required = false) LocalDate endDate,
            @RequestParam(required = false) String endTime, @RequestParam(required = false) UUID branch, @RequestParam(required = false) UUID returnBranch, HttpServletRequest request) {
        return inside(company, request, () -> {
            var span = startDate == null || endDate == null ? null : span(startDate, startTime, endDate, endTime);
            var things = new ArrayList<Thing>();
            var branches = items.branches();
            var price = way(branches, branch, returnBranch);
            for (var row : db.fetch("SELECT id, about FROM rental.item WHERE online AND archived_at IS NULL ORDER BY lower(name), id LIMIT " + MOST_THINGS)) {
                var item = items.get(row.get(0, UUID.class));
                var blocks = span == null ? null : items.terms(item, false).blocks(span.from(), span.to());
                // Without a price for these days nobody can ask for it here.
                if (span != null && blocks == null) continue;
                var amount = span == null ? null : contracts.round(Pricing.total(blocks));
                var parts = db.fetch("SELECT p.quantity, i.name FROM rental.item_part p JOIN rental.item i ON i.id = p.part_id WHERE p.parent_id = ?::uuid AND (p.included OR ?) ORDER BY p.position", item.id(), item.kit())
                        .map(p -> (p.get(0, Integer.class) > 1 ? p.get(0) + " x " : "") + p.get(1));
                var papers = db.fetch("SELECT k.name FROM rental.item_document d JOIN rental.document_kind k ON k.id = d.kind_id WHERE d.parent_id = ?::uuid ORDER BY d.position", item.id()).getValues(0, String.class);
                things.add(new Thing(item.id(), item.name(), row.get(1, String.class), parts, papers, span == null ? null : companies.get().currencyCode() + " " + companies.get().money(amount), amount, money(item.deposit()),
                        span == null ? null : contracts.count(item, span.from(), span.to(), branch, returnBranch)));
            }
            var s = settings.get();
            return new Page(companies.get().name(), s.onlineNote(), s.terms(), s.opens(), companies.get().today(), things, branches, branch == null ? List.of() : branches.stream().map(Items.Place::id).filter(b -> items.oneWay(branch, b) != null).toList(), money(price));
        });
    }

    @PostMapping
    ResponseEntity<Asked> ask(@PathVariable UUID company, @RequestBody Wish wish, HttpServletRequest request) {
        return inside(company, request, () -> {
            throttle.use("rental ask " + company, request.getRemoteAddr(), SENDS);
            var wrong = new HashMap<String, String>();
            var name = text(wish.name(), 200);
            var email = text(wish.email(), 200);
            if (name.length() < 2) wrong.put("name", "Enter your name.");
            if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) wrong.put("email", "Enter a complete email address.");
            if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
            if (wish.website() != null && !wish.website().isBlank()) return new Asked("", email);
            var span = span(wish.startDate(), wish.startTime(), wish.endDate(), wish.endTime());
            var branches = items.branches();
            if (!branches.isEmpty() && wish.branch() == null) throw Problem.invalidField("branch", "Choose where you pick it up.");
            way(branches, wish.branch(), wish.returnBranch());
            var chosen = wish.items() == null ? List.<Choice>of() : wish.items().stream().filter(c -> c.item() != null && c.quantity() > 0).toList();
            if (chosen.isEmpty()) throw Problem.invalid("Choose what you want to rent.");
            if (chosen.size() > 20) throw Problem.invalid("Choose at most 20 different things.");
            var seen = new HashSet<UUID>();
            for (var c : chosen) {
                if (!seen.add(c.item()) || db.fetchOne("SELECT 1 FROM rental.item WHERE id = ?::uuid AND online AND archived_at IS NULL LIMIT 1", c.item()) == null) throw Problem.notFound();
                var item = items.get(c.item());
                var free = contracts.count(item, span.from(), span.to(), wish.branch(), wish.returnBranch());
                if (free < c.quantity()) throw Problem.conflict(free == 0 ? "Somebody was faster: no " + item.name() + " is free on these days any more." : "Only " + free + " of " + item.name() + " are free on these days.");
            }
            var values = new HashMap<String, Object>(Map.of("contactId", contact(name, email, text(wish.phone(), 40)), "startDate", wish.startDate(), "endDate", wish.endDate()));
            if (wish.startTime() != null) values.put("startTime", wish.startTime());
            if (wish.endTime() != null) values.put("endTime", wish.endTime());
            if (wish.branch() != null) values.put("branchId", wish.branch());
            if (wish.returnBranch() != null && !wish.returnBranch().equals(wish.branch())) values.put("returnBranchId", wish.returnBranch());
            values.put("note", "Asked for on the website." + (text(wish.note(), 1000).isEmpty() ? "" : "\n" + text(wish.note(), 1000)));
            values.put("lines", chosen.stream().map(c -> new HashMap<String, Object>(Map.of("itemId", c.item(), "quantity", c.quantity()))).toList());
            var id = records.make(CONTRACT, values);
            records.act(CONTRACT, id, "send");
            return new Asked(records.get(CONTRACT, id).text("number"), email);
        });
    }

    private static String text(String given, int most) {
        var text = given == null ? "" : given.strip();
        return text.length() > most ? text.substring(0, most) : text;
    }

    /** What someone types here never changes a contact we already have. */
    private UUID contact(String name, String email, String phone) {
        var known = db.fetchOne("SELECT id, blocked, customer FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at, id LIMIT 1", email);
        if (known == null) {
            var values = new HashMap<String, Object>(Map.of("name", name, "kind", "PERSON", "customer", true, "email", email));
            if (!phone.isEmpty()) values.put("phone", phone);
            return records.make(Contacts.CONTACT, values);
        }
        if (known.get(1, Boolean.class)) throw Problem.conflict("Please contact us to rent something.");
        if (!known.get(2, Boolean.class)) records.set(Contacts.CONTACT, known.get(0, UUID.class), Map.of("customer", true), "asked for a rental online");
        return known.get(0, UUID.class);
    }
}
