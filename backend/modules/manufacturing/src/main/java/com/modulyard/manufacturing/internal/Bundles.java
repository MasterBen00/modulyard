package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.LIST;
import static com.modulyard.manufacturing.Manufacturing.ORDER;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Bundles go through the steps with a ticket. Each scan says who did which step with how many pieces, and what that pays. */
@Component
class Bundles {

    /** @param person who did it; only somebody who runs orders may name another person */
    record Done(UUID work, BigDecimal good, BigDecimal lost, UUID reason, String note, UUID person, List<String> lots) {}
    record Step(UUID work, String name, boolean outside, BigDecimal good, BigDecimal lost, String person) {}
    /** @param next the step to do now, null when all is done; @param pieces how many of the bundle are still good */
    record One(UUID id, String code, UUID order, String number, String product, String unit, String tracking, BigDecimal quantity, BigDecimal pieces, UUID next, boolean last, List<Step> steps) {}
    record Mine(BigDecimal today, BigDecimal todayPay, BigDecimal month, BigDecimal monthPay) {}

    private final DSLContext db;
    private final Production production;
    private final MaterialLists lists;
    private final Company.Current companies;
    private final com.modulyard.inventory.Workshop workshop;

    Bundles(DSLContext db, Production production, MaterialLists lists, Company.Current companies, com.modulyard.inventory.Workshop workshop) {
        this.db = db;
        this.production = production;
        this.lists = lists;
        this.companies = companies;
        this.workshop = workshop;
    }

    int make(UUID id, BigDecimal size) {
        var order = production.working(id);
        if (production.jobs(id).isEmpty()) throw Problem.conflict("This order has no steps, so bundles have nowhere to go.");
        lists.wrongAmount(order.link("itemId"), size).ifPresent(p -> { throw Problem.invalidField("size", p); });
        // Pieces that were reported without a bundle stay outside.
        var first = production.jobs(id).getFirst();
        var state = db.fetchSingle("SELECT coalesce(sum(b.quantity), 0), count(*), coalesce(sum((SELECT w.good + w.lost FROM manufacturing.bundle_work w WHERE w.bundle_id = b.id AND w.work_id = ?::uuid)), 0) FROM manufacturing.bundle b WHERE b.order_id = ?::uuid", first.id(), id);
        var left = order.number("quantity").subtract(state.get(0, BigDecimal.class)).subtract(first.good().add(first.scrapped()).subtract(state.get(2, BigDecimal.class)).max(BigDecimal.ZERO));
        if (left.signum() <= 0) throw Problem.conflict("Every piece is in a bundle already.");
        int many = left.divide(size, 0, RoundingMode.CEILING).intValueExact();
        int number = state.get(1, Integer.class);
        if (number + many > 1000) throw Problem.invalidField("size", "This makes more than 1,000 bundles. Put more pieces in each.");
        for (int i = 1; i <= many; i++, left = left.subtract(size))
            db.execute("INSERT INTO manufacturing.bundle (company_id, order_id, code, quantity) VALUES (?::uuid, ?::uuid, ?, ?)", order(), id, order.text("number") + "-" + String.format("%03d", number + i), left.min(size));
        return many;
    }

    private static UUID order() { return Actor.current().requireCompany(); }

    void undo(UUID id) {
        production.working(id);
        if (db.fetchOne("SELECT 1 FROM manufacturing.bundle_work w JOIN manufacturing.bundle b ON b.id = w.bundle_id WHERE b.order_id = ?::uuid LIMIT 1", id) != null) throw Problem.conflict("Somebody has worked on a bundle already.");
        db.execute("DELETE FROM manufacturing.bundle WHERE order_id = ?::uuid", id);
    }

    List<One> of(UUID order) { return db.fetch("SELECT id FROM manufacturing.bundle WHERE order_id = ?::uuid ORDER BY code", order).getValues(0, UUID.class).stream().map(this::one).toList(); }

    One one(UUID id) {
        var b = db.fetchSingle("SELECT b.code, b.quantity, o.id, o.number, i.name, u.symbol, o.item_id FROM manufacturing.bundle b JOIN manufacturing.production_order o ON o.id = b.order_id JOIN catalogue.item i ON i.id = o.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE b.id = ?::uuid", id);
        var steps = new ArrayList<Step>();
        var pieces = b.get(1, BigDecimal.class);
        UUID next = null;
        for (var r : db.fetch("SELECT w.id, substr(w.name, length(?) + 3), w.supplier_id IS NOT NULL, d.good, d.lost, p.name FROM manufacturing.work_order w LEFT JOIN manufacturing.bundle_work d ON d.work_id = w.id AND d.bundle_id = ?::uuid LEFT JOIN platform.app_user p ON p.id = d.person_id WHERE w.order_id = ?::uuid ORDER BY w.step", b.get(3, String.class), id, b.get(2))) {
            var s = new Step(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, String.class));
            steps.add(s);
            if (s.good() != null) pieces = s.good();
            else if (!s.outside() && next == null) next = s.work();
        }
        if (pieces.signum() == 0) next = null;
        return new One(id, b.get(0, String.class), b.get(2, UUID.class), b.get(3, String.class), b.get(4, String.class), b.get(5, String.class), workshop.tracking(b.get(6, UUID.class)), b.get(1, BigDecimal.class), pieces, next, next != null && next.equals(steps.getLast().work()), steps);
    }

    void done(UUID id, Done what) {
        var found = db.fetchOne("SELECT order_id FROM manufacturing.bundle WHERE id = ?::uuid", id);
        if (found == null) throw Problem.notFound();
        var order = production.working(found.get(0, UUID.class));
        var b = one(id);
        if (b.next() == null) throw Problem.conflict("This bundle is through all steps.");
        // Two people who scan the same ticket must not both be paid.
        if (what.work() != null && !what.work().equals(b.next())) throw Problem.conflict("This step was done already. Scan the ticket again.");
        var lost = what.lost() == null ? BigDecimal.ZERO : what.lost();
        var good = what.good() == null ? b.pieces().subtract(lost) : what.good();
        if (lost.signum() < 0 || good.signum() < 0 || good.add(lost).compareTo(b.pieces()) != 0) throw Problem.invalidField("lost", "This bundle has " + companies.get().number(b.pieces()) + " pieces. Good and wrong ones together must be that many.");
        var me = Actor.current();
        var person = what.person() == null ? me.userId() : what.person();
        if (!person.equals(me.userId())) {
            me.require(ManufacturingTypes.RUN);
            if (db.fetchOne("SELECT 1 FROM platform.membership WHERE user_id = ?::uuid AND company_id = ?::uuid LIMIT 1", person, order()) == null) throw Problem.invalidField("person", "Choose somebody who works here.");
        }
        production.here(b.next());
        production.report(order, b.next(), new Production.Report(good, lost, what.reason(), what.note(), what.lots()));
        var rate = db.fetchSingle("SELECT piece_rate FROM manufacturing.work_order WHERE id = ?::uuid", b.next()).get(0, BigDecimal.class);
        var pay = rate == null ? BigDecimal.ZERO : rate.multiply(good).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
        db.execute("INSERT INTO manufacturing.bundle_work (company_id, bundle_id, work_id, person_id, good, lost, rate, pay, date) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?::date)", order(), id, b.next(), person, good, lost, rate == null ? BigDecimal.ZERO : rate, pay, companies.get().today());
    }

    @RestController
    @RequestMapping("/api/manufacturing")
    static class Web {
        record Size(BigDecimal size) {}
        record Many(int bundles) {}
        record Variant(UUID id, List<String> choices, BigDecimal sold, UUID list) {}
        record Option(String name, List<String> choices) {}
        record Grid(UUID item, String name, String unit, List<Option> options, List<Variant> variants) {}
        /** @param minutes for one piece, without setting up */
        record Task(String name, BigDecimal minutes, BigDecimal rate, String supplier) {}

        private final Bundles bundles;
        private final Records records;
        private final DSLContext db;
        private final MaterialLists lists;
        private final Company.Current companies;

        Web(Bundles bundles, Records records, DSLContext db, MaterialLists lists, Company.Current companies) {
            this.bundles = bundles;
            this.records = records;
            this.db = db;
            this.lists = lists;
            this.companies = companies;
        }

        @GetMapping("/orders/{id}/bundles")
        @Transactional(readOnly = true)
        public List<One> of(@PathVariable UUID id) {
            records.get(ORDER, id);
            return bundles.of(id);
        }

        @PostMapping("/orders/{id}/bundles")
        @Transactional
        public Many make(@PathVariable UUID id, @RequestBody Size size) {
            records.get(ORDER, id);
            Actor.current().require(ManufacturingTypes.RUN);
            return new Many(bundles.make(id, size.size()));
        }

        @DeleteMapping("/orders/{id}/bundles")
        @Transactional
        public void undo(@PathVariable UUID id) {
            records.get(ORDER, id);
            Actor.current().require(ManufacturingTypes.RUN);
            bundles.undo(id);
        }

        @GetMapping("/bundles")
        @Transactional(readOnly = true)
        public One find(@RequestParam String code) {
            Actor.current().require(ManufacturingTypes.FLOOR);
            var found = db.fetchOne("SELECT id FROM manufacturing.bundle WHERE upper(code) = upper(?)", code.strip());
            if (found == null) throw Problem.notFound();
            return bundles.one(found.get(0, UUID.class));
        }

        @PostMapping("/bundles/{id}/done")
        @Transactional
        public One done(@PathVariable UUID id, @RequestBody Done what) {
            Actor.current().require(ManufacturingTypes.FLOOR);
            bundles.done(id, what);
            return bundles.one(id);
        }

        @GetMapping("/bundles/mine")
        @Transactional(readOnly = true)
        public Mine mine() {
            Actor.current().require(ManufacturingTypes.FLOOR);
            var today = companies.get().today();
            return db.fetchSingle("SELECT coalesce(sum(good) FILTER (WHERE date = ?::date), 0), coalesce(sum(pay) FILTER (WHERE date = ?::date), 0), coalesce(sum(good), 0), coalesce(sum(pay), 0) FROM manufacturing.bundle_work WHERE person_id = ?::uuid AND date >= ?::date", today, today, Actor.current().userId(), today.withDayOfMonth(1))
                    .map(r -> new Mine(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class)));
        }

        /** A product with its sizes and colours, and how many of each went to customers in the last year. */
        @GetMapping("/grid/{item}")
        @Transactional(readOnly = true)
        public Grid grid(@PathVariable UUID item) {
            Actor.current().require(ORDER + ".create");
            var product = records.get(Catalogue.ITEM, item);
            var options = db.fetch("SELECT name, choices FROM catalogue.item_option WHERE parent_id = ?::uuid ORDER BY position", item).map(r -> new Option(r.get(0, String.class), List.of(r.get(1, String[].class))));
            if (options.isEmpty()) throw Problem.conflict("This product has no options such as size or colour.");
            var today = companies.get().today();
            var variants = db.fetch("""
                    SELECT v.id, v.variant, (SELECT coalesce(sum(m.quantity), 0) FROM inventory.move m WHERE m.item_id = v.id AND m.to_id IS NULL AND m.date > ?::date - 365 AND m.source_type NOT LIKE 'manufacturing.%' AND m.source_type <> 'inventory.adjustment')
                      FROM catalogue.item v WHERE v.variant_of_id = ?::uuid AND v.archived_at IS NULL ORDER BY v.name""", today, item)
                    .map(r -> new Variant(r.get(0, UUID.class), choices(r.get(1, String.class), options), r.get(2, BigDecimal.class), lists.listFor(r.get(0, UUID.class), today).orElse(null)));
            return new Grid(item, product.text("name"), db.fetchSingle("SELECT symbol FROM catalogue.unit WHERE id = ?::uuid", product.link("unitId")).get(0, String.class), options, variants.stream().filter(v -> v.choices() != null).toList());
        }

        /** A choice may hold a comma itself, so the name is read from the front, option by option. */
        private static List<String> choices(String variant, List<Option> options) {
            if (options.isEmpty()) return variant.isEmpty() ? List.of() : null;
            for (var choice : options.getFirst().choices()) {
                boolean end = options.size() == 1;
                if (end ? !variant.equals(choice) : !variant.startsWith(choice + ", ")) continue;
                var rest = end ? List.<String>of() : choices(variant.substring(choice.length() + 2), options.subList(1, options.size()));
                if (rest == null) continue;
                var all = new ArrayList<String>();
                all.add(choice);
                all.addAll(rest);
                return all;
            }
            return null;
        }

        /** The steps of a list, to spread people over them. */
        @GetMapping("/lists/{id}/tasks")
        @Transactional(readOnly = true)
        public List<Task> tasks(@PathVariable UUID id) {
            records.get(LIST, id);
            return lists.steps(id).stream().map(s -> new Task(s.name(), s.runMinutes(), s.pieceRate(), s.supplierName())).toList();
        }
    }
}
