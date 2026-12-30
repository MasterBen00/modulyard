package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.CHECK;


import com.modulyard.catalogue.Goods;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.Workshop;
import com.modulyard.inventory.Workshop.Doc;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Goods that somebody has to look at first. While they wait, nobody can sell or use them. */
@Component
class Quality {

    /** @param ok for questions without a number; with limits the number decides */
    record Answer(UUID id, BigDecimal measured, Boolean ok, String note) {}
    /** @param accept, rework, scrap, back amounts that make up the whole; @param reworkLots, scrapLots and backLots which ones, when there is more than one number */
    record Decision(List<Answer> answers, BigDecimal accept, BigDecimal rework, BigDecimal scrap, BigDecimal back, List<String> reworkLots, List<String> scrapLots, List<String> backLots, UUID reason, String note, Integer bad) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Production production;
    private final MaterialLists lists;
    private final Workshop workshop;
    private final Numbers numbers;
    private final Company.Current companies;
    private final ObjectProvider<Goods> goods;
    private final ObjectProvider<com.modulyard.catalogue.SupplierReturns> returns;

    Quality(DSLContext db, ObjectProvider<Records> records, Production production, MaterialLists lists, Workshop workshop, Numbers numbers, Company.Current companies, ObjectProvider<Goods> goods, ObjectProvider<com.modulyard.catalogue.SupplierReturns> returns) {
        this.goods = goods;
        this.returns = returns;
        this.db = db;
        this.records = records;
        this.production = production;
        this.lists = lists;
        this.workshop = workshop;
        this.numbers = numbers;
        this.companies = companies;
    }

    void checkPlan(Draft draft) {
        draft.setIfEmpty("sample", "ALL");
        draft.setIfEmpty("moment", "END");
        boolean step = draft.text("moment").equals("STEP");
        if (!step) draft.set("step", null);
        else if (draft.get("step") == null) draft.problem("step", "Say after which step.");
        else if (((Number) draft.get("step")).intValue() < 1) draft.problem("step", "The first step is 1.");
        var questions = draft.lines("questions");
        for (int i = 0; i < questions.size(); i++) {
            var least = (BigDecimal) questions.get(i).get("least");
            var most = (BigDecimal) questions.get(i).get("most");
            if (least != null && most != null && most.compareTo(least) < 0) draft.problem("questions." + i + ".most", "This is below the lowest value.");
        }
        var item = draft.link("itemId");
        if (item != null && db.fetchOne("SELECT 1 FROM manufacturing.quality_plan WHERE item_id = ?::uuid AND moment = ? AND step IS NOT DISTINCT FROM ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", item, draft.text("moment"),
                draft.get("step") == null ? null : ((Number) draft.get("step")).intValue(), draft.isNew() ? null : draft.before().id()) != null) draft.problem("moment", "This item already has a plan for this moment. Add your questions there.");
    }

    void check(Draft draft) {
        if (!draft.isNew()) return;
        var today = companies.get().today();
        draft.setIfEmpty("moment", "STOCK");
        draft.set("state", "WAITING");
        if (draft.get("itemId") != null && draft.number("quantity") != null) lists.wrongAmount(draft.link("itemId"), draft.number("quantity")).ifPresent(p -> draft.problem("quantity", p));
        if (draft.get("planId") != null) {
            var questions = new ArrayList<Map<String, Object>>();
            for (var q : db.fetch("SELECT question, least, most, gauge_id FROM manufacturing.quality_question WHERE parent_id = ?::uuid ORDER BY position", draft.get("planId"))) {
                var line = new LinkedHashMap<String, Object>();
                line.put("question", q.get(0));
                line.put("least", q.get(1));
                line.put("most", q.get(2));
                line.put("measured", null);
                line.put("ok", null);
                line.put("note", null);
                line.put("gaugeId", q.get(3));
                questions.add(line);
            }
            draft.set("answers", questions);
            var sample = draft.number("quantity") == null ? null : Samples.of(db.fetchSingle("SELECT sample FROM manufacturing.quality_plan WHERE id = ?::uuid", draft.get("planId")).get(0, String.class), draft.number("quantity"));
            if (sample != null) {
                draft.set("sampleSize", sample.size());
                draft.set("mostBad", sample.most());
            }
        }
        if (draft.problems().isEmpty()) draft.set("number", numbers.next("QC", today));
    }

    /** Someone put goods aside by hand. Goods from a receipt or an order are aside already. */
    void saved(Rec check) {
        if (!check.is("moment", "STOCK") || !check.is("state", "WAITING") || check.version() > 1) return;
        var held = workshop.hold(doc(check), check.link("warehouseId"), check.link("itemId"), check.number("quantity"), lots(check));
        db.execute("UPDATE manufacturing.quality_check SET lots = ?::text[] WHERE id = ?::uuid", held.stream().map(Workshop.Moved::lotNumber).filter(java.util.Objects::nonNull).distinct().toArray(String[]::new), check.id());
    }

    private Doc doc(Rec check) { return new Doc(CHECK, check.id(), check.text("number"), companies.get().today()); }

    static List<String> lots(Rec check) { return check.get("lots") == null ? List.of() : List.of((String[]) check.get("lots")); }

    /** Goods that have to be checked never reach the shelf, so no order can take them first. */
    @EventListener
    @org.springframework.core.annotation.Order(0)
    void received(Goods.Done done) {
        if (done.cancelled() || !done.type().equals(Inventory.RECEIPT)) return;
        var receipt = db.fetchOne("SELECT warehouse_id, kind, contact_id FROM inventory.receipt WHERE id = ?::uuid", done.id());
        if (receipt == null || receipt.get(1, String.class).equals("OPENING")) return;
        var warehouse = receipt.get(0, UUID.class);
        var supplier = receipt.get(1, String.class).equals("SUPPLIER") && receipt.get(2) != null ? done.id() : null;
        var came = done.lines().stream().filter(l -> l.quantity().signum() > 0).map(Goods.DoneLine::item).distinct().toList();
        for (var item : came) {
            var plan = db.fetchOne("SELECT id FROM manufacturing.quality_plan WHERE item_id = ?::uuid AND moment = 'RECEIPT' AND archived_at IS NULL ORDER BY id LIMIT 1", item);
            if (plan == null) continue;
            var held = workshop.holdReceived(new Doc(done.type(), done.id(), done.number(), done.date()), item);
            if (workshop.tracking(item).equals("BATCH")) for (var h : held) from(supplier, production.askForCheck("RECEIPT", plan.get(0, UUID.class), item, warehouse, h.quantity(), h.lotNumber() == null ? List.of() : List.of(h.lotNumber()), done.number(), null, null));
            else if (!held.isEmpty()) from(supplier, production.askForCheck("RECEIPT", plan.get(0, UUID.class), item, warehouse, held.stream().map(Workshop.Moved::quantity).reduce(BigDecimal.ZERO, BigDecimal::add), held.stream().map(Workshop.Moved::lotNumber).filter(java.util.Objects::nonNull).toList(), done.number(), null, null));
        }
    }

    private void from(UUID receipt, UUID check) {
        if (receipt != null) db.execute("UPDATE manufacturing.quality_check SET receipt_id = ?::uuid WHERE id = ?::uuid", receipt, check);
    }

    /** Leaves with a delivery of its own. Goods from a purchase order go back on that order, which then asks for the credit. */
    private void sendBack(Rec check, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots) {
        var receipt = check.link("receiptId");
        workshop.accept(doc(check), warehouse, item, quantity, lots);
        var bought = returns.getIfAvailable();
        if (bought != null && bought.sendBack(receipt, warehouse, item, quantity, lots, check.text("number"))) return;
        var supplier = db.fetchSingle("SELECT contact_id FROM inventory.receipt WHERE id = ?::uuid", receipt).get(0, UUID.class);
        var started = goods.getObject().start(new Goods.Order(Goods.Way.SUPPLIER_RETURN, supplier, companies.get().today(), warehouse, null, check.text("number"), null, false, List.of(new Goods.Line(item, null, quantity, null, lots))));
        goods.getObject().finish(started.type(), started.id());
    }

    private static BigDecimal amount(String field, BigDecimal n) {
        if (n == null) return BigDecimal.ZERO;
        if (n.signum() < 0) throw Problem.invalidField(field, "This cannot be below zero.");
        return n;
    }

    /** @return the order that makes them better, or null */
    UUID decide(Rec check, Decision d) {
        if (!check.is("state", "WAITING")) throw Problem.conflict("Somebody decided about this already.");
        var accept = amount("accept", d.accept());
        var rework = amount("rework", d.rework());
        var scrap = amount("scrap", d.scrap());
        var back = amount("back", d.back());
        if (back.signum() > 0 && check.get("receiptId") == null) throw Problem.invalidField("back", "Only goods that a supplier brought can go back to them.");
        var all = check.number("quantity");
        if (accept.add(rework).add(scrap).add(back).compareTo(all) != 0) throw Problem.invalidField("accept", "Together this has to be " + companies.get().number(all) + ".");
        for (var n : List.of(accept, rework, scrap, back)) if (n.signum() > 0) lists.wrongAmount(check.link("itemId"), n).ifPresent(p -> { throw Problem.invalidField("accept", p); });
        if (rework.add(scrap).add(back).signum() > 0 && d.reason() == null && (d.note() == null || d.note().isBlank())) throw Problem.invalidField("reason", "Say what is wrong.");
        if (check.get("sampleSize") instanceof Number size) {
            if (d.bad() == null || d.bad() < 0 || d.bad() > size.intValue()) throw Problem.invalidField("bad", "Enter how many of the " + size + " were bad.");
            // The rest was never looked at, so a bad sample speaks against all of them.
            if (d.bad() > ((Number) check.get("mostBad")).intValue() && accept.signum() > 0 && (d.note() == null || d.note().isBlank())) throw Problem.invalidField("note", "Too many of the sample were bad. To accept some anyway, write why, such as that all were sorted by hand.");
        }
        answers(check, d.answers() == null ? List.of() : d.answers());

        UUID made = null;
        if (check.is("moment", "STEP")) {
            var order = production.working(check.link("orderId"));
            var job = production.jobs(order.id()).stream().filter(j -> j.id().equals(check.link("workOrderId"))).findFirst().orElseThrow(Problem::notFound);
            // The check has to count as decided before the steps are worked out again.
            db.execute("UPDATE manufacturing.work_order SET good = good - ?, scrapped = scrapped + ? WHERE id = ?::uuid", rework.add(scrap), scrap, job.id());
            close(check, d, accept, rework, scrap, back, null);
            if (scrap.signum() > 0) production.scrap(order, job, scrap, job.share(), d.reason(), d.note(), List.of());
            production.refresh(order);
            return null;
        }
        var lots = lots(check);
        var reworkLots = chosen(check, lots, d.reworkLots(), rework, "reworkLots");
        var scrapLots = chosen(check, lots, d.scrapLots(), scrap, "scrapLots");
        var backLots = chosen(check, lots, d.backLots(), back, "backLots");
        var warehouse = check.link("warehouseId");
        var item = check.link("itemId");
        var acceptLots = lots;
        if (workshop.tracking(item).equals("SERIAL")) {
            if (reworkLots.size() + scrapLots.size() + backLots.size() != java.util.stream.Stream.of(reworkLots, scrapLots, backLots).flatMap(List::stream).distinct().count()) throw Problem.invalidField("scrapLots", "A number can only go one way.");
            acceptLots = lots.stream().filter(l -> !reworkLots.contains(l) && !scrapLots.contains(l) && !backLots.contains(l)).toList();
        }
        if (scrap.signum() > 0) workshop.scrap(doc(check), warehouse, item, scrap, scrapLots);
        if (back.signum() > 0) sendBack(check, warehouse, item, back, backLots);
        if (rework.signum() > 0) made = production.rework(check, rework, reworkLots, d.note());
        if (accept.signum() > 0) {
            workshop.accept(doc(check), warehouse, item, accept, acceptLots);
            production.reserveWaiting(warehouse, List.of(item));
        }
        close(check, d, accept, rework, scrap, back, made);
        return made;
    }

    private List<String> chosen(Rec check, List<String> lots, List<String> wanted, BigDecimal amount, String field) {
        if (!workshop.tracking(check.link("itemId")).equals("SERIAL")) return lots;
        if (amount.signum() == 0) return List.of();
        var found = wanted == null ? List.<String>of() : wanted.stream().distinct().toList();
        if (!lots.containsAll(found)) throw Problem.invalidField(field, "Choose numbers from this check.");
        if (BigDecimal.valueOf(found.size()).compareTo(amount) != 0) throw Problem.invalidField(field, "Choose " + companies.get().number(amount) + " serial numbers.");
        return found;
    }

    private void answers(Rec check, List<Answer> given) {
        var lines = check.lines("answers");
        var today = companies.get().today();
        for (var line : lines) {
            if (line.get("gaugeId") == null) continue;
            var tool = db.fetchSingle("SELECT name, state, due_on FROM manufacturing.gauge WHERE id = ?::uuid", line.get("gaugeId"));
            if (tool.get(1, String.class).equals("GOOD") && !tool.get(2, LocalDate.class).isBefore(today)) continue;
            throw Problem.conflict("The measuring tool " + tool.get(0) + (tool.get(1, String.class).equals("FAILED") ? " did not pass its last check." : " has to be checked first.") + " Add a calibration, or choose another tool in the quality plan.");
        }
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var a = given.stream().filter(g -> line.get("id").equals(g.id())).findFirst().orElse(null);
            var least = (BigDecimal) line.get("least");
            var most = (BigDecimal) line.get("most");
            boolean number = least != null || most != null;
            if (a == null || (number ? a.measured() == null : a.ok() == null)) throw Problem.invalidField("answers." + i, "Answer this.");
            boolean ok = number ? (least == null || a.measured().compareTo(least) >= 0) && (most == null || a.measured().compareTo(most) <= 0) : a.ok();
            db.execute("UPDATE manufacturing.quality_answer SET measured = ?, ok = ?, note = ? WHERE id = ?::uuid", number ? a.measured() : null, ok, a.note(), line.get("id"));
        }
    }

    private void close(Rec check, Decision d, BigDecimal accept, BigDecimal rework, BigDecimal scrap, BigDecimal back, UUID made) {
        var values = new HashMap<String, Object>(Map.of("state", "DONE", "accepted", accept, "reworked", rework, "scrapped", scrap, "returned", back, "decidedById", Actor.current().userId(), "decidedOn", companies.get().today()));
        if (check.get("sampleSize") != null) values.put("foundBad", d.bad());
        values.put("reasonId", d.reason());
        if (d.note() != null && !d.note().isBlank()) values.put("note", d.note());
        values.put("reworkId", made);
        Actor.withModuleRights(() -> {
            records.getObject().set(CHECK, check.id(), values, "decided");
            return null;
        });
    }
}
