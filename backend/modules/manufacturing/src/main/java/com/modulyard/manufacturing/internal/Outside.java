package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.ORDER;
import static com.modulyard.manufacturing.Manufacturing.OUTSIDE;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.manufacturing.Manufacturing;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Work that another company does on our products. What goes there stays ours and stays in the work in progress. When pieces come back,
 * the agreed price joins the cost of the order, and waits on an account of its own until the supplier's bill is posted.
 */
@Component
class Outside {

    /** @param quantity how many pieces go there now; the materials of the step go along */
    record Send(BigDecimal quantity, LocalDate dueOn, String note) {}
    /** @param price what is really asked for each good piece, null for what was agreed */
    record Back(BigDecimal good, BigDecimal lost, UUID reason, String note, List<String> lots, BigDecimal price) {}
    record Paper(UUID id, String state) {}
    record View(BigDecimal open, BigDecimal toBill, String tracking, boolean last, List<Paper> bills, List<Reason> reasons, boolean mayWork, boolean mayBill) {}
    record Reason(UUID id, String name) {}

    private final DSLContext db;
    private final Records records;
    private final Production production;
    private final MaterialLists lists;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Ledger ledger;
    private final OrderLinks links;
    private final com.modulyard.inventory.Workshop workshop;

    Outside(DSLContext db, Records records, Production production, MaterialLists lists, Numbers numbers, Company.Current companies, Ledger ledger, OrderLinks links, com.modulyard.inventory.Workshop workshop) {
        this.db = db;
        this.records = records;
        this.production = production;
        this.lists = lists;
        this.numbers = numbers;
        this.companies = companies;
        this.ledger = ledger;
        this.links = links;
        this.workshop = workshop;
    }

    UUID send(UUID work, Send what) {
        var step = db.fetchOne("SELECT order_id, supplier_id, price FROM manufacturing.work_order WHERE id = ?::uuid", work);
        if (step == null) throw Problem.notFound();
        var order = production.working(step.get(0, UUID.class));
        if (step.get(1) == null) throw Problem.conflict("This step is done here, not by another company.");
        var jobs = production.jobs(order.id());
        var job = jobs.stream().filter(j -> j.id().equals(work)).findFirst().orElseThrow();
        var out = db.fetchSingle("SELECT coalesce(sum(quantity - good - lost), 0) FROM manufacturing.outside WHERE work_id = ?::uuid AND state = 'SENT'", work).get(0, BigDecimal.class);
        var left = production.left(order, jobs, job).subtract(out);
        if (left.signum() <= 0) throw Problem.conflict(out.signum() > 0 ? "Everything that is ready is there already." : "The step before this one has to hand over something first.");
        var quantity = what.quantity() == null ? left : what.quantity();
        if (quantity.signum() <= 0) throw Problem.invalidField("quantity", "Enter an amount above zero.");
        lists.wrongAmount(order.link("itemId"), quantity).ifPresent(p -> { throw Problem.invalidField("quantity", p); });
        if (quantity.compareTo(left) > 0) throw Problem.invalidField("quantity", "Only " + companies.get().number(left) + " are ready to go.");
        var today = companies.get().today();
        var due = what.dueOn() == null ? order.date("dueOn").isBefore(today) ? today : order.date("dueOn") : what.dueOn();
        if (due.isBefore(today)) throw Problem.invalidField("dueOn", "Choose today or a later day.");
        var along = production.along(order, job, jobs.size(), job.good().add(job.scrapped()).add(out).add(quantity));
        var values = new HashMap<String, Object>(Map.of("number", numbers.next("OUT", today), "supplierId", step.get(1), "orderId", order.id(), "workId", work, "itemId", order.link("itemId"), "work", job.name().substring(order.text("number").length() + 2),
                "quantity", quantity, "price", step.get(2, BigDecimal.class), "state", "SENT", "sentOn", today));
        values.put("dueOn", due);
        values.put("materials", along.isEmpty() ? null : String.join("\n", along));
        values.put("note", what.note() == null || what.note().isBlank() ? null : what.note().strip());
        return Actor.withModuleRights(() -> records.make(OUTSIDE, values));
    }

    void back(UUID id, Back what) {
        var order = production.working(records.get(OUTSIDE, id).link("orderId"));
        var r = Actor.withModuleRights(() -> records.lock(OUTSIDE, id));
        if (!r.is("state", "SENT")) throw Problem.conflict("Everything of this is back already.");
        var good = what.good() == null ? BigDecimal.ZERO : what.good();
        var lost = what.lost() == null ? BigDecimal.ZERO : what.lost();
        var open = open(r);
        if (good.signum() < 0 || lost.signum() < 0 || good.add(lost).signum() == 0) throw Problem.invalidField("good", "Enter how many came back good, or how many are lost.");
        if (good.add(lost).compareTo(open) > 0) throw Problem.invalidField("good", "Only " + companies.get().number(open) + " are still there.");
        var price = what.price() == null ? r.number("price") : what.price();
        if (price.signum() < 0) throw Problem.invalidField("price", "This cannot be below zero.");
        // The price first, so that finished products can take it along.
        cost(order, r, good, price);
        production.report(order, r.link("workId"), new Production.Report(good, lost, what.reason(), what.note(), what.lots()));
        var values = new HashMap<String, Object>(Map.of("good", r.number("good").add(good), "lost", r.number("lost").add(lost), "price", price));
        if (good.add(lost).compareTo(open) == 0) values.putAll(Map.of("state", "BACK", "backOn", companies.get().today()));
        Actor.withModuleRights(() -> {
            records.set(OUTSIDE, id, values, companies.get().number(good) + " came back" + (lost.signum() == 0 ? "" : ", " + companies.get().number(lost) + " lost"));
            return null;
        });
    }

    static BigDecimal open(Rec r) { return r.number("quantity").subtract(r.number("good")).subtract(r.number("lost")); }

    /** A new price counts for the pieces that came back before as well, as there is one price for all of them. */
    private void cost(Rec order, Rec r, BigDecimal good, BigDecimal price) {
        var amount = r.number("good").add(good).multiply(price).subtract(r.number("good").multiply(r.number("price"))).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
        if (amount.signum() == 0) return;
        if (amount.signum() < 0) throw Problem.invalidField("price", "Pieces that came back before already count with " + companies.get().money(r.number("price")) + ". Correct a lower price on the bill.");
        db.execute("INSERT INTO manufacturing.work_cost (company_id, order_id, work_order_id, kind, user_id, minutes, rate, amount, planned, date) VALUES (?::uuid, ?::uuid, ?::uuid, 'OUTSIDE', ?::uuid, NULL, ?, ?, false, ?::date)",
                Actor.current().requireCompany(), order.id(), r.link("workId"), Actor.current().userId(), price, amount, companies.get().today());
        var work = workshop.workAccount();
        if (work == null) return;
        ledger.post(new Ledger.Posting(companies.get().today(), "STOCK", "Outside work on " + order.text("number"), new Ledger.Source(ORDER, order.id(), order.text("number")),
                List.of(Ledger.Line.of(work, amount), Ledger.Line.of(waiting(), amount.negate())), List.of()));
    }

    private UUID waiting() { return ledger.accountOrAdd("OUTSIDE_WORK", "2215", "Outside work, not billed yet", "CURRENT_LIABILITY"); }

    private BigDecimal toBill(Rec r) {
        var sum = links.sums(r.id(), List.of(Map.of("id", r.id()))).get(r.id());
        return r.number("good").subtract(sum.netBilled()).subtract(sum.billing());
    }

    /** A draft of the supplier's bill, for what came back good. */
    UUID bill(UUID id) {
        var r = Actor.withModuleRights(() -> records.lock(OUTSIDE, id));
        var quantity = toBill(r);
        if (quantity.signum() <= 0) throw Problem.conflict("Nothing is left to bill.");
        if (workshop.workAccount() == null) throw Problem.conflict("Set up accounting first.");
        var line = new HashMap<String, Object>(Map.of("description", r.text("work") + ", " + r.text("number"), "quantity", quantity, "price", r.number("price"), "accountId", waiting()));
        return links.bill(OUTSIDE, id, Accounting.BILL, Map.of("contactId", r.link("supplierId")), List.of(new OrderLinks.ToBill(id, line)));
    }

    View view(UUID id) {
        var r = records.get(OUTSIDE, id);
        var bills = links.ofOrder(id).stream().filter(l -> l.way().equals(OrderLinks.BILLED)).map(l -> new Paper(l.document(), l.state())).toList();
        var reasons = db.fetch("SELECT id, name FROM manufacturing.scrap_reason WHERE archived_at IS NULL ORDER BY name").map(x -> new Reason(x.get(0, UUID.class), x.get(1, String.class)));
        var steps = production.jobs(r.link("orderId"));
        boolean last = steps.getLast().id().equals(r.link("workId"));
        var me = Actor.current();
        return new View(open(r), toBill(r).max(BigDecimal.ZERO), workshop.tracking(r.link("itemId")), last, bills, reasons, me.can(ManufacturingTypes.RUN), me.can(ManufacturingTypes.RUN) && me.can(Accounting.BILL + ".create") && workshop.workAccount() != null);
    }

    @Configuration
    static class Types {
        @Bean
        RecordType outsideWork() {
            return new RecordType(OUTSIDE, "Outside work", "Outside work", "manufacturing.outside", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("supplierId", "Done by", Contacts.CONTACT).asReadOnly(), Field.text("work", "Work").asReadOnly().searchable(),
                    Field.link("itemId", "Product", Catalogue.ITEM).asReadOnly(), Field.of("quantity", "Sent", Kind.DECIMAL).asReadOnly(), Field.of("good", "Back and good", Kind.DECIMAL).asReadOnly(), Field.of("lost", "Lost or bad", Kind.DECIMAL).asReadOnly(),
                    Field.choice("state", "Status", "SENT", "There", "BACK", "Back").asReadOnly(), Field.of("sentOn", "Sent on", Kind.DATE).asReadOnly(), Field.of("dueOn", "Back by", Kind.DATE).asReadOnly(), Field.of("backOn", "All back on", Kind.DATE).asReadOnly().hiddenInList(),
                    Field.link("orderId", "Production order", ORDER).asReadOnly().hiddenInList(), Field.link("workId", "Step", Manufacturing.WORK).asReadOnly().hiddenInList(), Field.of("price", "Price for each good one", Kind.MONEY).asReadOnly().hiddenInList().sensitive(ManufacturingTypes.COSTS),
                    Field.of("materials", "Materials that went along", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                    .createdBySystem().sortedBy("-number").lockedWhen(r -> Optional.of(r.is("state", "SENT") ? "Write down what came back with the button on this page." : "Everything is back.")).beforeArchive(r -> { if (r.is("state", "SENT")) throw Problem.conflict("Pieces are still there. Write down first what became of them."); })
                    .printed(r -> "Goods for outside work", r -> "These goods stay our property. Please send back what you do not use.", "price", "good", "lost", "state", "ownerId", "workId", "orderId");
        }

        @Bean NumberSeries outsideNumbers() { return new NumberSeries("OUT", "Outside work"); }
    }

    @RestController
    @RequestMapping("/api/manufacturing")
    static class Web {
        record Made(UUID id) {}
        private final Outside outside;

        Web(Outside outside) { this.outside = outside; }

        @PostMapping("/work/{id}/send")
        @Transactional
        public Made send(@PathVariable UUID id, @RequestBody Send what) {
            Actor.current().require(ManufacturingTypes.RUN);
            return new Made(outside.send(id, what));
        }

        /** Not read only: the first look can add the account for unfinished work. */
        @GetMapping("/outside/{id}")
        @Transactional
        public View view(@PathVariable UUID id) { return outside.view(id); }

        @PostMapping("/outside/{id}/back")
        @Transactional
        public void back(@PathVariable UUID id, @RequestBody Back what) {
            Actor.current().require(ManufacturingTypes.RUN);
            outside.back(id, what);
        }

        @PostMapping("/outside/{id}/bill")
        @Transactional
        public Made bill(@PathVariable UUID id) {
            Actor.current().require(ManufacturingTypes.RUN);
            Actor.current().require(Accounting.BILL + ".create");
            outside.records.get(OUTSIDE, id);
            return new Made(outside.bill(id));
        }
    }
}
