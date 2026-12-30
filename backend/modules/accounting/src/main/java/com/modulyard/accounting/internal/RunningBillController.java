package com.modulyard.accounting.internal;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The running bill beside a record of any module. The module's own permissions count. */
@RestController
@RequestMapping("/api/accounting/running/{type}/{id}")
class RunningBillController {

    record Extra(String text, BigDecimal quantity, BigDecimal price, UUID itemId, LocalDate date, String reason, UUID requestId) {}
    record Why(String reason) {}
    record Made(UUID id) {}

    private final RunningBills bills;
    private final Records records;
    private final Company.Current companies;
    private final History history;

    RunningBillController(RunningBills bills, Records records, Company.Current companies, History history) {
        this.bills = bills;
        this.records = records;
        this.companies = companies;
        this.history = history;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public RunningBills.Overview overview(@PathVariable String type, @PathVariable UUID id) { return bills.overview(type, records.get(bills.type(type).type(), id)); }

    private com.modulyard.platform.records.Rec mine(String type, UUID id, String permission) {
        Actor.current().require(permission);
        return records.lock(type, id);
    }
    private static String reason(String text) {
        if (text == null || text.isBlank() || text.length() > 1000) throw Problem.invalidField("reason", "Write down why.");
        return text.strip();
    }

    @PostMapping("/charges")
    @Transactional
    public void charge(@PathVariable String type, @PathVariable UUID id, @RequestBody Extra e) {
        var t = bills.type(type);
        var r = mine(type, id, t.charge());
        var closed = t.closed() == null ? null : t.closed().apply(r);
        if (closed != null) throw Problem.conflict(closed);
        if (e.text() == null || e.text().isBlank() || e.text().length() > 200) throw Problem.invalidField("text", "Enter up to 200 characters.");
        if (e.price() == null || e.price().signum() == 0) throw Problem.invalidField("price", "Enter an amount. A minus sign makes it a discount.");
        if (e.price().stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("price", "This has too many decimals.");
        var quantity = e.quantity() == null ? BigDecimal.ONE : e.quantity();
        if (quantity.signum() <= 0) throw Problem.invalidField("quantity", "Enter an amount above zero.");
        if (e.price().signum() < 0) reason(e.reason());
        if (bills.charged(type, id).add(quantity.multiply(e.price())).signum() < 0) throw Problem.invalidField("price", "This is more than everything that was charged.");
        if (bills.charge(type, id, new RunningBills.Charge("extra:" + (e.requestId() == null ? UUID.randomUUID() : e.requestId()), e.text().strip(), e.date() == null ? companies.get().today() : e.date(), quantity, e.price(), e.itemId(), null, e.reason() == null || e.reason().isBlank() ? null : e.reason().strip())))
            history.add(type, id, "charged " + companies.get().money(quantity.multiply(e.price())) + ", " + e.text().strip());
    }
    @PostMapping("/charges/{charge}/undo")
    @Transactional
    public void undo(@PathVariable String type, @PathVariable UUID id, @PathVariable UUID charge, @RequestBody Why why) {
        mine(type, id, bills.type(type).charge());
        bills.undo(type, id, charge, reason(why.reason()));
        history.add(type, id, "charge taken back: " + why.reason().strip());
    }
    @PostMapping("/payments")
    @Transactional
    public void pay(@PathVariable String type, @PathVariable UUID id, @RequestBody RunningBills.Pay pay) { bills.pay(type, mine(type, id, bills.type(type).pay()), pay); }
    @PostMapping("/refunds")
    @Transactional
    public void refund(@PathVariable String type, @PathVariable UUID id, @RequestBody RunningBills.Pay pay) { bills.refund(type, mine(type, id, bills.type(type).pay()), pay); }
    @PostMapping("/invoice")
    @Transactional
    public Made invoice(@PathVariable String type, @PathVariable UUID id) { return new Made(bills.invoice(type, mine(type, id, bills.type(type).bill()))); }
}
