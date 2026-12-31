package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryStore.*;
import static com.modulyard.laundry.internal.LaundryTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class Linen {

    record Count(UUID contractId, LocalDate onDate, BigDecimal dirty, BigDecimal clean, BigDecimal shrinkage, String note) {}
    record Month(LocalDate month) {}
    record Pocket(BigDecimal stock, String unit, LocalDate nextVisit, List<Map<String, Object>> deliveries, List<Map<String, Object>> bills) {}

    private final DSLContext db;
    private final LaundryStore store;
    private final LaundryMoney money;
    private final Numbers numbers;

    Linen(DSLContext db, LaundryStore store, LaundryMoney money, Numbers numbers) {
        this.db = db;
        this.store = store;
        this.money = money;
        this.numbers = numbers;
    }

    Pocket read(UUID id) {
        Actor.current().require(CONTRACT + ".view");
        var contract = store.get(CONTRACT, id);
        var last = db.fetchSingle("SELECT max(on_date) FROM laundry.linen WHERE contract_id = ?::uuid", id).get(0, LocalDate.class);
        var next = last == null ? contract.date("startsOn") : last.plusDays(1);
        int weekday = (int) contract.get("weekday");
        next = next.plusDays(Math.floorMod(weekday - next.getDayOfWeek().getValue(), 7));
        if (contract.date("endsOn") != null && next.isAfter(contract.date("endsOn"))) next = null;
        return new Pocket(stock(id, contract.number("openingStock")), contract.text("unit"), next,
                db.fetch("""
                        SELECT id,number,on_date AS "onDate",dirty,clean,shrinkage,service_amount + rent_amount + loss_amount AS total
                         FROM laundry.linen WHERE contract_id = ?::uuid ORDER BY on_date DESC LIMIT 52
                        """, id).map(Rows::plain),
                db.fetch("SELECT month,invoice_id AS \"invoiceId\" FROM laundry.linen_month WHERE contract_id = ?::uuid ORDER BY month DESC LIMIT 36", id).map(Rows::plain));
    }

    private BigDecimal stock(UUID contract, BigDecimal opening) {
        return opening.add(db.fetchSingle("SELECT coalesce(sum(clean - dirty - shrinkage),0) FROM laundry.linen WHERE contract_id = ?::uuid", contract).get(0, BigDecimal.class));
    }

    UUID count(Count c) {
        Actor.current().require(COUNTER);
        var contract = store.lock(CONTRACT, c.contractId());
        var day = c.onDate();
        if (day == null || day.isBefore(contract.date("startsOn")) || day.isAfter(store.today()) || contract.date("endsOn") != null && day.isAfter(contract.date("endsOn")))
            throw Problem.invalidField("onDate", "Choose a past or current day within the contract.");
        if (db.fetchOne("SELECT 1 FROM laundry.linen_month WHERE contract_id = ?::uuid AND month = ?::date LIMIT 1", contract.id(), day.withDayOfMonth(1)) != null)
            throw Problem.conflict("This month has been billed.");
        if (db.fetchOne("SELECT 1 FROM laundry.linen WHERE contract_id = ?::uuid AND on_date >= ?::date LIMIT 1", contract.id(), day) != null)
            throw Problem.invalidField("onDate", "Enter deliveries in date order, once a day.");
        int decimals = contract.is("unit", "PIECE") ? 0 : 3;
        var dirty = quantity("dirty", c.dirty(), decimals, false);
        var clean = quantity("clean", c.clean(), decimals, false);
        var loss = quantity("shrinkage", c.shrinkage(), decimals, false);
        if (dirty.add(loss).compareTo(stock(contract.id(), contract.number("openingStock"))) > 0)
            throw Problem.invalidField("dirty", "Dirty and lost linen cannot exceed the linen already at the customer.");
        var wash = store.round(clean.multiply(contract.number("price")));
        var rent = store.round(clean.multiply(contract.number("rent")));
        var lossCharge = store.round(loss.multiply(contract.number("lossPrice")));
        return store.make(LINEN, "number", numbers.next("LNC", day), "contractId", contract.id(), "itemId", contract.link("itemId"), "onDate", day, "dirty", dirty, "clean", clean, "shrinkage", loss,
                "serviceAmount", wash, "rentAmount", rent, "lossAmount", lossCharge, "note", optional("note", c.note(), 1000));
    }

    UUID bill(UUID id, LocalDate month) {
        Actor.current().require(MONEY);
        var contract = store.lock(CONTRACT, id);
        if (month == null || month.getDayOfMonth() != 1 || !month.isBefore(store.today().withDayOfMonth(1)))
            throw Problem.invalidField("month", "Choose the first day of a finished month.");
        var old = db.fetchOne("SELECT invoice_id FROM laundry.linen_month WHERE contract_id = ?::uuid AND month = ?::date", id, month);
        if (old != null) return old.get(0, UUID.class);
        var rows = db.fetch("""
                SELECT number, on_date, service_amount, rent_amount, loss_amount, item_id FROM laundry.linen
                 WHERE contract_id = ?::uuid AND on_date >= ?::date AND on_date < ?::date ORDER BY on_date
                """, id, month, month.plusMonths(1));
        var lines = new ArrayList<Map<String, Object>>();
        for (var row : rows) {
            var label = row.get(0, String.class) + " · " + row.get(1, LocalDate.class);
            var item = row.get(5, UUID.class);
            if (row.get(2, BigDecimal.class).signum() > 0) lines.add(LaundryMoney.line(label + " · Washing", row.get(2, BigDecimal.class), item, null));
            if (row.get(3, BigDecimal.class).signum() > 0) lines.add(LaundryMoney.line(label + " · Linen rent", row.get(3, BigDecimal.class), item, null));
            if (row.get(4, BigDecimal.class).signum() > 0) lines.add(LaundryMoney.line(label + " · Lost linen", row.get(4, BigDecimal.class), item, null));
        }
        if (lines.isEmpty()) throw Problem.conflict("There are no charges in this month.");
        var invoice = money.invoice(contract.link("contactId"), contract.text("name") + " · " + month.toString().substring(0, 7), "NORMAL", lines);
        db.execute("INSERT INTO laundry.linen_month (company_id,contract_id,month,invoice_id) VALUES (?::uuid,?::uuid,?::date,?::uuid)", company(), id, month, invoice);
        return invoice;
    }
}
