package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.ONLINE_PAYMENT;
import static com.modulyard.accounting.Accounting.ONLINE_PAYOUT;
import static com.modulyard.accounting.Accounting.ONLINE_REFUND;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.OnlineSubject;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Money that comes in through a payment service. A message from the service or a customer who returns only makes us ask the service again,
 * so nobody can pretend that something was paid. The money waits on its own account until the service sends it to the bank.
 */
@Component
class Online implements OnlinePayments, Connections.Listener, Connections.Receiver {

    static final String CLEARING = "ONLINE_CLEARING";
    private static final String REFUND = "online refund ", LOOK = "online payment ";
    private static final Logger log = LoggerFactory.getLogger(Online.class);
    /** Asked again after so many minutes when no message came. After the last one it is asked once a day. */
    private static final int[] AGAIN = {5, 20, 60, 360};

    record Check(UUID payment, int step) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Connections> connections;
    private final ObjectProvider<OnlineSubject> subjects;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final ObjectProvider<Jobs> jobs;
    private final Ledger ledger;
    private final Numbers numbers;
    private final Notifications notifications;
    private final Company.Current companies;
    private final String webUrl;

    Online(DSLContext db, TransactionTemplate transaction, ObjectProvider<Connections> connections, ObjectProvider<OnlineSubject> subjects, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, ObjectProvider<Jobs> jobs,
            Ledger ledger, Numbers numbers, Notifications notifications, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.connections = connections;
        this.subjects = subjects;
        this.records = records;
        this.settlements = settlements;
        this.jobs = jobs;
        this.ledger = ledger;
        this.numbers = numbers;
        this.notifications = notifications;
        this.companies = companies;
        this.webUrl = webUrl.replaceAll("/+$", "");
    }

    // ---- paying

    @Override
    public boolean ready() {
        return Boolean.TRUE.equals(transaction.execute(s -> db.fetchOne("SELECT 1 FROM accounting.settings WHERE pay_online LIMIT 1") != null)) && connections.getObject().ready(Connector.Kind.PAYMENT);
    }

    @Override
    public String start(Ask ask) {
        if (!ready()) throw Problem.conflict("Paying online is not possible here. Please pay in another way.");
        record Begun(UUID id, String url) {}
        var begun = transaction.execute(s -> {
            // Pressing the button twice opens the same page, so nobody pays twice.
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "online " + ask.subject() + ask.id());
            for (var r : db.fetch("SELECT id, page_url, amount, state, ends_at > now() + interval '2 minutes', back FROM accounting.online_payment WHERE subject = ? AND subject_id = ?::uuid AND state IN ('OPEN', 'PENDING') AND page_url IS NOT NULL ORDER BY id DESC", ask.subject(), ask.id())) {
                if (r.get(3, String.class).equals("PENDING")) throw Problem.conflict("A payment for this is on its way already. Some banks need a few days.");
                if (r.get(4, Boolean.class) && r.get(2, BigDecimal.class).compareTo(ask.amount()) == 0 && ask.back().equals(r.get(5, String.class))) return new Begun(r.get(0, UUID.class), r.get(1, String.class));
            }
            return new Begun(insert(ask, "OPEN"), null);
        });
        if (begun.url() != null) return begun.url();
        var data = new LinkedHashMap<String, Object>(Map.of("reference", begun.id().toString(), "amount", ask.amount().toPlainString(), "currency", transaction.execute(s -> companies.get().currencyCode()), "text", ask.about(), "save", ask.save(),
                "back", webUrl + "/api/open/paid/" + Actor.current().requireCompany() + "/" + begun.id()));
        if (ask.email() != null) data.put("email", ask.email());
        if (ask.minutes() != null) data.put("minutes", ask.minutes());
        Map<String, Object> page;
        try {
            page = connections.getObject().ask(Connector.Kind.PAYMENT, "page", data);
        } catch (Problem p) {
            transaction.executeWithoutResult(s -> db.execute("UPDATE accounting.online_payment SET state = 'ENDED', problem = ?, version = version + 1, updated_at = now() WHERE id = ?::uuid", p.getMessage(), begun.id()));
            log.warn("No payment page: {}", p.getMessage());
            throw Problem.conflict("Paying online does not work right now. Please try again later, or pay in another way.");
        }
        return transaction.execute(s -> {
            var url = String.valueOf(page.get("url"));
            db.execute("UPDATE accounting.online_payment SET page_id = ?, page_url = ?, ends_at = now() + make_interval(mins => ?::integer) WHERE id = ?::uuid", String.valueOf(page.get("id")), url, ask.minutes() == null ? 1_430 : ask.minutes(), begun.id());
            jobs.getObject().addAt(KIND, new Check(begun.id(), 0), OffsetDateTime.now().plusMinutes(AGAIN[0]));
            return url;
        });
    }

    private UUID insert(Ask ask, String state) {
        var today = companies.get().today();
        return db.fetchSingle("INSERT INTO accounting.online_payment (company_id, number, contact_id, about, subject, subject_id, state, date, amount, back) VALUES (?::uuid, ?, ?::uuid, ?, ?, ?::uuid, ?, ?::date, ?, ?) RETURNING id",
                Actor.current().requireCompany(), numbers.next("ONL", today), ask.contact(), ask.about(), ask.subject(), ask.id(), state, today, ask.amount(), ask.back()).get(0, UUID.class);
    }

    @Override
    public State state(String subject, UUID id) {
        var all = db.fetch("SELECT state FROM accounting.online_payment WHERE subject = ? AND subject_id = ?::uuid AND state IN ('OPEN', 'PENDING') AND page_id IS NOT NULL", subject, id).getValues(0, String.class);
        return all.contains("PENDING") ? State.PENDING : all.isEmpty() ? State.NONE : State.OPEN;
    }

    @Override
    public void ask(String subject, UUID id) {
        for (var payment : db.fetch("SELECT id FROM accounting.online_payment WHERE subject = ? AND subject_id = ?::uuid AND state IN ('OPEN', 'PENDING')", subject, id).getValues(0, UUID.class)) look(payment, "asked " + UUID.randomUUID());
    }

    /** The customer is back. @return where they go now */
    String returned(UUID id) {
        var row = transaction.execute(s -> db.fetchOne("SELECT page_id, back, state FROM accounting.online_payment WHERE id = ?::uuid", id));
        if (row == null || row.get(1) == null) throw Problem.notFound();
        if (row.get(0) != null && List.of("OPEN", "PENDING").contains(row.get(2, String.class))) try {
            var said = connections.getObject().ask(Connector.Kind.PAYMENT, "look", looking(id, row.get(0, String.class)));
            transaction.executeWithoutResult(s -> settle(id, said));
        } catch (Problem e) {
            // The message of the service or the check later finds it.
            log.warn("A payment could not be looked at when the customer came back: {}", e.getMessage());
        }
        var state = transaction.execute(s -> db.fetchSingle("SELECT state FROM accounting.online_payment WHERE id = ?::uuid", id).get(0, String.class));
        var word = switch (state) { case "PAID", "REVIEW" -> "yes"; case "PENDING" -> "soon"; default -> "no"; };
        var back = row.get(1, String.class);
        return back + (back.contains("?") ? "&" : "?") + "paid=" + word;
    }

    private static Map<String, Object> looking(UUID id, String page) { return Map.of("id", page, "reference", id.toString()); }

    private void look(UUID id, String why) {
        var page = db.fetchOne("SELECT page_id FROM accounting.online_payment WHERE id = ?::uuid AND page_id IS NOT NULL AND state IN ('OPEN', 'PENDING')", id);
        if (page != null && connections.getObject().ready(Connector.Kind.PAYMENT)) connections.getObject().queue(Connector.Kind.PAYMENT, "look", looking(id, page.get(0, String.class)), LOOK + id + " " + why);
    }

    void askAgain(Rec payment) { look(payment.id(), "asked " + UUID.randomUUID()); }

    /** Saves what the service said, once. */
    private void settle(UUID id, Map<String, Object> said) {
        var row = db.fetchOne("SELECT state, subject, subject_id, contact_id, amount, number, about FROM accounting.online_payment WHERE id = ?::uuid FOR UPDATE", id);
        if (row == null || !List.of("OPEN", "PENDING").contains(row.get(0, String.class))) return;
        var state = String.valueOf(said.get("state"));
        if (state.equals("OPEN")) {
            // Nothing is on its way after all: the customer can pay again.
            if (row.get(0, String.class).equals("PENDING")) records.getObject().set(ONLINE_PAYMENT, id, Map.of("state", "OPEN"), "can be paid again");
            return;
        }
        if (state.equals("PENDING") || state.equals("ENDED")) {
            if (!state.equals(row.get(0, String.class))) records.getObject().set(ONLINE_PAYMENT, id, Map.of("state", state), state.equals("ENDED") ? "not paid" : "waits for the bank");
            return;
        }
        if (!state.equals("PAID")) throw new IllegalStateException("The payment service said " + state);
        var company = companies.get();
        var amount = new BigDecimal(String.valueOf(said.get("amount")));
        var asked = row.get(4, BigDecimal.class);
        var values = new HashMap<String, Object>(Map.of("state", "PAID", "paidOn", company.today()));
        var payment = said.get("payment") == null ? null : String.valueOf(said.get("payment"));
        db.execute("UPDATE accounting.online_payment SET payment_ref = ? WHERE id = ?::uuid", payment, id);
        if (said.get("fee") != null) values.put("fee", new BigDecimal(String.valueOf(said.get("fee"))));
        if (!company.currencyCode().equals(said.get("currency"))) {
            wrong(id, values, "The service took " + amount.toPlainString() + " " + said.get("currency") + ", not " + company.currencyCode() + ". Book this money yourself.");
            return;
        }
        var contact = row.get(3, UUID.class);
        var money = new OnlineSubject.Money(id, contact, amount, clearing(), row.get(5, String.class), said.get("payRef") == null ? null : String.valueOf(said.get("payRef")));
        var subject = subjects.stream().filter(x -> x.key().equals(row.get(1, String.class))).findFirst().orElse(null);
        var receipt = amount.compareTo(asked) != 0 || subject == null ? null : subject.paid(row.get(2, UUID.class), money);
        String problem = null;
        if (receipt == null) {
            receipt = receipt(money, "PAYMENT", row.get(6, String.class), "Paid online, " + row.get(6), List.of(), null);
            problem = amount.compareTo(asked) != 0 ? "The service took " + company.money(amount) + " and we asked for " + company.money(asked) + ". It is kept as paid ahead." : "This could no longer be paid when the money came. It is kept as paid ahead: use it for something else, or give it back.";
        }
        values.put("receiptId", receipt);
        if (problem == null && said.get("warning") != null) problem = String.valueOf(said.get("warning"));
        if (problem == null) records.getObject().set(ONLINE_PAYMENT, id, values, "paid");
        else wrong(id, values, problem);
    }

    /** The money is here but somebody must look at it. */
    private void wrong(UUID id, Map<String, Object> values, String problem) {
        var all = new HashMap<>(values);
        all.put("state", "REVIEW");
        all.put("problem", problem);
        records.getObject().set(ONLINE_PAYMENT, id, all, "needs a look");
        tell("An online payment needs a look. " + problem, ONLINE_PAYMENT, id);
    }

    private void tell(String text, String type, UUID id) {
        var people = db.fetch("""
                SELECT DISTINCT m.user_id FROM platform.membership m JOIN platform.membership_role x ON x.membership_id = m.id JOIN platform.role r ON r.id = x.role_id
                 WHERE m.company_id = platform.current_company() AND m.active AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = ?))""", AccountingTypes.BANK).getValues(0, UUID.class);
        notifications.remind(Notifications.Kind.ALERT, people, text, type, id);
    }

    UUID clearing() { return ledger.accountOrAdd(CLEARING, "1040", "Online payments on their way", "BANK"); }

    private UUID receipt(OnlineSubject.Money money, String kind, String reference, String note, List<Map<String, Object>> lines, UUID branch) {
        var values = new HashMap<String, Object>(Map.of("contactId", money.contact(), "kind", kind, "date", companies.get().today(), "accountId", money.account(), "method", "CARD", "reference", reference, "amount", money.amount(), "note", note, "lines", lines));
        values.put("branchId", branch);
        return Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
    }

    @Override
    public void charged(String subject, UUID id, UUID contact, BigDecimal amount, String about, String payment, UUID receipt) {
        if (payment == null || db.fetchOne("SELECT 1 FROM accounting.online_payment WHERE payment_ref = ? LIMIT 1", payment) != null) return;
        var made = insert(new Ask(subject, id, contact, amount, about, null, null, null, false), "PAID");
        db.execute("UPDATE accounting.online_payment SET payment_ref = ?, receipt_id = ?::uuid, paid_on = date WHERE id = ?::uuid", payment, receipt, made);
    }

    void reviewed(Rec payment) {
        var values = new HashMap<String, Object>(Map.of("state", "PAID"));
        values.put("problem", null);
        records.getObject().set(ONLINE_PAYMENT, payment.id(), values, "looked at");
    }

    // ---- invoices

    static final String INVOICE = "invoice";

    /** What a customer can pay of an invoice now, or null. */
    BigDecimal owed(Rec invoice) {
        return invoice.is("state", "OPEN") && !invoice.is("kind", "CREDIT") && invoice.get("currency") == null && invoice.number("balance").signum() > 0 ? invoice.number("balance") : null;
    }

    String payInvoice(Rec invoice, String back) {
        var email = transaction.execute(s -> db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", invoice.get("contactId")).get(0, String.class));
        return start(new Ask(INVOICE, invoice.id(), invoice.link("contactId"), owed(invoice), "Invoice " + invoice.text("number"), email, back, null, false));
    }

    /** More than what is still open stays as paid ahead. */
    UUID invoicePaid(UUID id, OnlineSubject.Money money) {
        var invoice = Actor.withModuleRights(() -> records.getObject().lock(Accounting.INVOICE, id));
        var owed = owed(invoice);
        if (owed == null || owed.compareTo(money.amount()) < 0) return null;
        return receipt(money, "PAYMENT", invoice.text("number"), "Paid online", List.of(new HashMap<>(Map.of("documentId", id, "amount", money.amount()))), invoice.link("branchId"));
    }

    // ---- giving back

    void checkRefund(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        d.setIfEmpty("date", companies.get().today());
        if (d.get("paymentId") == null) return;
        var p = db.fetchOne("SELECT contact_id, receipt_id, payment_ref FROM accounting.online_payment WHERE id = ?::uuid", d.get("paymentId"));
        d.set("contactId", p.get(0, UUID.class));
        if (p.get(1) == null || p.get(2) == null) d.problem("paymentId", "Nothing was paid here.");
        var left = left(d.link("paymentId"), d.isNew() ? null : d.before().id());
        d.setIfEmpty("amount", left);
        if (d.number("amount").signum() <= 0) d.problem("amount", left.signum() == 0 ? "Everything was given back already." : "Enter an amount above zero.");
        else if (d.number("amount").compareTo(left) > 0) d.problem("amount", "Only " + companies.get().money(left) + " can still be given back.");
        if (d.isNew()) d.set("number", numbers.next("ORF", companies.get().today()));
    }

    /** What was paid, without what was given back or is being given back. */
    private BigDecimal left(UUID payment, UUID without) {
        return db.fetchSingle("SELECT p.amount - coalesce((SELECT sum(r.amount) FROM accounting.online_refund r WHERE r.payment_id = p.id AND r.state IN ('ASKED', 'DONE') AND r.id IS DISTINCT FROM ?::uuid), 0) FROM accounting.online_payment p WHERE p.id = ?::uuid", without, payment).get(0, BigDecimal.class);
    }

    void sendRefund(Rec refund) {
        var payment = db.fetchSingle("SELECT payment_ref FROM accounting.online_payment WHERE id = ?::uuid FOR UPDATE", refund.get("paymentId")).get(0, String.class);
        if (refund.number("amount").compareTo(left(refund.link("paymentId"), refund.id())) > 0) throw Problem.conflict("Part of this was given back meanwhile. Change the amount first.");
        if (!connections.getObject().ready(Connector.Kind.PAYMENT)) throw Problem.conflict("The payment service is not connected any more.");
        connections.getObject().queue(Connector.Kind.PAYMENT, "refund", Map.of("payment", payment, "amount", refund.number("amount").toPlainString(), "currency", companies.get().currencyCode()), REFUND + refund.id());
        records.getObject().set(ONLINE_REFUND, refund.id(), Map.of("state", "ASKED"), "asked the payment service");
    }

    @Override
    public boolean refund(UUID receipt, BigDecimal amount, String reason) {
        var row = db.fetchOne("SELECT id FROM accounting.online_payment WHERE receipt_id = ?::uuid AND payment_ref IS NOT NULL LIMIT 1", receipt);
        if (row == null) return false;
        Actor.withModuleRights(() -> {
            var made = records.getObject().create(ONLINE_REFUND, new HashMap<>(Map.of("paymentId", row.get(0, UUID.class), "amount", amount, "reason", reason)));
            records.getObject().act(ONLINE_REFUND, made, "send");
            return made;
        });
        return true;
    }

    private void refundFinished(UUID id, Connections.Result result) {
        var refund = Actor.withModuleRights(() -> records.getObject().lock(ONLINE_REFUND, id));
        if (!refund.is("state", "ASKED")) return;
        var paid = db.fetchSingle("SELECT subject, subject_id, receipt_id, number, about FROM accounting.online_payment WHERE id = ?::uuid FOR UPDATE", refund.get("paymentId"));
        var subject = subjects.stream().filter(x -> x.key().equals(paid.get(0, String.class))).findFirst();
        if (result.error() != null) {
            records.getObject().set(ONLINE_REFUND, id, Map.of("state", "REFUSED", "problem", result.error()), "refused");
            tell("Money was not given back for " + paid.get(4) + ". " + result.error(), ONLINE_REFUND, id);
            subject.ifPresent(x -> x.notRefunded(paid.get(1, UUID.class), result.error()));
            return;
        }
        var from = db.fetchSingle("SELECT account_id FROM accounting.receipt WHERE id = ?::uuid", paid.get(2)).get(0, UUID.class);
        var amount = refund.number("amount");
        var receipt = receipt(new OnlineSubject.Money(refund.link("paymentId"), refund.link("contactId"), amount, from, paid.get(3, String.class), null), "REFUND", refund.text("number"), "Given back online, " + paid.get(4) + (refund.text("reason") == null ? "" : ". " + refund.text("reason")), List.of(), null);
        use(receipt, paid.get(2, UUID.class));
        db.execute("UPDATE accounting.online_refund SET outside_id = ? WHERE id = ?::uuid", String.valueOf(result.answer().get("id")), id);
        records.getObject().set(ONLINE_REFUND, id, Map.of("state", "DONE", "receiptId", receipt), "given back");
        var before = db.fetchSingle("SELECT refunded FROM accounting.online_payment WHERE id = ?::uuid", refund.get("paymentId")).get(0, BigDecimal.class);
        records.getObject().set(ONLINE_PAYMENT, refund.link("paymentId"), Map.of("refunded", before.add(amount)), "money given back");
        subject.ifPresent(x -> x.refunded(paid.get(1, UUID.class), receipt, amount));
    }

    /** First what was paid ahead with this very payment, then the customer's credit notes, the oldest first. */
    private void use(UUID refund, UUID first) {
        var settle = settlements.getObject();
        var own = settle.of(first);
        var credits = new ArrayList<>(settle.opposite(settle.of(refund)));
        credits.sort(java.util.Comparator.comparing(i -> own == null || !i.id().equals(own.id())));
        for (var credit : credits) {
            var open = settle.of(refund);
            if (open.balance().signum() == 0) return;
            // Another payment of the customer was meant for something else.
            if (!credit.id().equals(own == null ? null : own.id()) && !Accounting.INVOICE.equals(credit.sourceType())) continue;
            settle.settle(open.id(), credit.id(), open.balance().min(credit.balance()), null, true);
        }
    }

    // ---- what the service sends to the bank

    private void payout(Map<String, Object> said) {
        var outside = String.valueOf(said.get("id"));
        var state = String.valueOf(said.get("state"));
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "payout " + Actor.current().requireCompany() + outside);
        var known = db.fetchOne("SELECT id, state, entry_id FROM accounting.online_payout WHERE outside_id = ?", outside);
        if (List.of("FAILED", "CANCELED").contains(state)) {
            if (known == null || known.get(1, String.class).equals("RETURNED")) return;
            var id = known.get(0, UUID.class);
            if (known.get(2) != null) ledger.reverse(known.get(2, UUID.class), openDay(), settlements.getObject());
            records.getObject().set(ONLINE_PAYOUT, id, Map.of("state", "RETURNED", "problem", "The bank sent this back to the payment service."), "sent back by the bank");
            tell("The bank sent money back to the payment service. Check the bank account there.", ONLINE_PAYOUT, id);
            return;
        }
        if (known != null || !state.equals("PAID")) return;
        var company = companies.get();
        var problems = new ArrayList<String>();
        var lines = new ArrayList<Map<String, Object>>();
        BigDecimal taken = BigDecimal.ZERO, fees = BigDecimal.ZERO;
        boolean ours = company.currencyCode().equals(said.get("currency"));
        if (!ours) problems.add("This is in " + said.get("currency") + ". Book it yourself.");
        for (var each : (List<?>) said.get("lines")) {
            var l = (Map<?, ?>) each;
            var kind = String.valueOf(l.get("kind"));
            BigDecimal amount = new BigDecimal(String.valueOf(l.get("amount"))), fee = new BigDecimal(String.valueOf(l.get("fee")));
            taken = taken.add(amount);
            fees = fees.add(fee);
            var line = new HashMap<String, Object>(Map.of("kind", kind, "amount", amount, "fee", fee));
            line.put("about", l.get("text") == null ? null : String.valueOf(l.get("text")));
            line.put("outsideId", l.get("id") == null ? null : String.valueOf(l.get("id")));
            String wrong = null;
            if (kind.equals("PAYMENT")) {
                var p = l.get("payment") == null ? null : db.fetchOne("SELECT id, amount, number FROM accounting.online_payment WHERE payment_ref = ?", String.valueOf(l.get("payment")));
                if (p == null) wrong = "This payment is not known here.";
                else {
                    line.put("paymentId", p.get(0, UUID.class));
                    if (p.get(1, BigDecimal.class).compareTo(amount) != 0) wrong = p.get(2) + " was " + company.money(p.get(1, BigDecimal.class)) + " here.";
                }
            } else if (kind.equals("REFUND")) {
                var r = l.get("refund") == null ? null : db.fetchOne("SELECT id, payment_id, amount, number FROM accounting.online_refund WHERE outside_id = ? AND state = 'DONE' LIMIT 1", String.valueOf(l.get("refund")));
                if (r == null) wrong = "This money was given back without being booked here.";
                else {
                    line.put("refundId", r.get(0, UUID.class));
                    line.put("paymentId", r.get(1, UUID.class));
                    if (r.get(2, BigDecimal.class).add(amount).signum() != 0) wrong = r.get(3) + " was " + company.money(r.get(2, BigDecimal.class)) + " here.";
                }
            } else wrong = "Look at the payment service what this is.";
            line.put("problem", wrong);
            lines.add(line);
        }
        long open = lines.stream().filter(l -> l.get("problem") != null).count();
        if (open > 0) problems.add(open == 1 ? "One line needs a look." : open + " lines need a look.");
        var amount = new BigDecimal(String.valueOf(said.get("amount")));
        if (taken.subtract(fees).compareTo(amount) != 0) problems.add("The lines add up to " + company.money(taken.subtract(fees)) + ".");
        var arrives = LocalDate.parse(String.valueOf(said.get("arrives")));
        var values = new HashMap<String, Object>(Map.of("number", numbers.next("OPO", company.today()), "state", "REVIEW", "arrives", arrives, "amount", amount, "taken", taken, "fees", fees, "outsideId", outside, "lines", lines));
        if (bank() == null) problems.add("Choose the account it arrives in, under Accounting settings.");
        else if (closed(arrives)) problems.add("The books of that day are closed.");
        values.put("problem", problems.isEmpty() ? null : String.join(" ", problems));
        var id = Actor.withModuleRights(() -> records.getObject().make(ONLINE_PAYOUT, values));
        if (ours) for (var l : lines) if (l.get("paymentId") != null && l.get("kind").equals("PAYMENT")) db.execute("UPDATE accounting.online_payment SET payout_id = ?::uuid, fee = ?, version = version + 1, updated_at = now() WHERE id = ?::uuid", id, l.get("fee"), l.get("paymentId"));
        if (problems.isEmpty()) post(Actor.withModuleRights(() -> records.getObject().get(ONLINE_PAYOUT, id)));
        else tell("Money from the payment service needs a look before it is booked. " + values.get("problem"), ONLINE_PAYOUT, id);
    }

    private UUID bank() {
        var row = db.fetchOne("SELECT a.id FROM accounting.settings s JOIN accounting.account a ON a.archived_at IS NULL AND a.kind = 'BANK' AND a.currency IS NULL AND (a.id = s.payout_account_id OR s.payout_account_id IS NULL AND a.role = 'BANK')");
        return row == null ? null : row.get(0, UUID.class);
    }

    private boolean closed(LocalDate day) { return db.fetchOne("SELECT 1 FROM accounting.settings WHERE locked_until >= ?::date LIMIT 1", day) != null; }
    private LocalDate openDay() { return companies.get().today(); }

    /** The bank gets what arrives, the fees are a cost, and each payment leaves the account it was waiting on. */
    void post(Rec payout) {
        var bank = bank();
        if (bank == null) throw Problem.conflict("Choose the account this money arrives in first, under Accounting settings.");
        var today = companies.get().today();
        var day = closed(payout.date("arrives")) || payout.date("arrives").isAfter(today) ? today : payout.date("arrives");
        var clearing = clearing();
        var from = new LinkedHashMap<UUID, BigDecimal>();
        BigDecimal fees = BigDecimal.ZERO, taken = BigDecimal.ZERO;
        for (var l : payout.lines("lines")) {
            // A payment that is not known here was never booked, so its money stays visible on the account in between.
            var account = l.get("paymentId") == null ? clearing : db.fetchOptional("SELECT r.account_id FROM accounting.online_payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.id = ?::uuid", l.get("paymentId")).map(r -> r.get(0, UUID.class)).orElse(clearing);
            var amount = (BigDecimal) l.get("amount");
            from.merge(account, amount, BigDecimal::add);
            fees = fees.add((BigDecimal) l.get("fee"));
            taken = taken.add(amount);
        }
        var rest = payout.number("amount").add(fees).subtract(taken);
        if (rest.signum() != 0) from.merge(clearing, rest, BigDecimal::add);
        var text = "Payment service, " + payout.text("number");
        var lines = new ArrayList<Ledger.Line>();
        lines.add(Ledger.Line.of(bank, payout.number("amount")).about(text, null));
        if (fees.signum() != 0) lines.add(Ledger.Line.of(ledger.accountOrAdd("BANK_FEES", "6900", "Bank charges", "EXPENSE"), fees).about("Fees of the payment service", null));
        from.forEach((account, amount) -> lines.add(Ledger.Line.of(account, amount.negate()).about(text, null)));
        var entry = ledger.post(new Ledger.Posting(day, "CASH", text, new Ledger.Source(ONLINE_PAYOUT, payout.id(), payout.text("number")), lines, List.of()));
        var values = new HashMap<String, Object>(Map.of("state", "POSTED"));
        values.put("entryId", entry);
        records.getObject().set(ONLINE_PAYOUT, payout.id(), values, "posted");
    }

    // ---- hearing from the service

    /** For both kinds of messages, from us and from them. */
    @Override public Connector.Kind kind() { return Connector.Kind.PAYMENT; }

    @Override
    public void finished(Connections.Result result) {
        if (result.operation().equals("refund") && result.reference().startsWith(REFUND)) refundFinished(UUID.fromString(result.reference().substring(REFUND.length())), result);
        if (result.error() != null) return;
        if (result.operation().equals("look") && result.reference().startsWith(LOOK)) settle(UUID.fromString(result.reference().substring(LOOK.length(), LOOK.length() + 36)), result.answer());
        if (result.operation().equals("payout")) payout(result.answer());
        if (result.operation().equals("payouts")) for (var id : (List<?>) result.answer().get("payouts"))
            if (db.fetchOne("SELECT 1 FROM accounting.online_payout WHERE outside_id = ? LIMIT 1", String.valueOf(id)) == null) read(String.valueOf(id), "found");
    }

    private void read(String payout, String why) { connections.getObject().queue(Connector.Kind.PAYMENT, "payout", Map.of("id", payout), "payout " + payout + " " + why); }

    @Override
    public void arrived(Connections.Arrived message) {
        if (db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var id = String.valueOf(message.data().get("id"));
        switch (message.operation()) {
            case "page" -> {
                var row = db.fetchOne("SELECT id FROM accounting.online_payment WHERE page_id = ?", id);
                if (row != null) look(row.get(0, UUID.class), message.messageId().toString());
            }
            case "payout" -> read(id, message.messageId().toString());
            case "dispute", "refunded" -> {
                var row = message.data().get("payment") == null ? null : db.fetchOne("SELECT id, about FROM accounting.online_payment WHERE payment_ref = ? AND state IN ('PAID', 'REVIEW') FOR UPDATE", String.valueOf(message.data().get("payment")));
                if (row == null) return;
                boolean dispute = message.operation().equals("dispute");
                // Our own refunds come back as a message too. When the service says how much was given back in all, more than ours was done there.
                var ours = db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM accounting.online_refund WHERE payment_id = ?::uuid AND state IN ('ASKED', 'DONE')", row.get(0)).get(0, BigDecimal.class);
                var all = message.data().get("refunded") == null ? null : new BigDecimal(String.valueOf(message.data().get("refunded")));
                if (!dispute && (all == null ? ours.signum() > 0 : ours.compareTo(all) >= 0)) return;
                wrong(row.get(0, UUID.class), Map.of(), dispute ? "The customer asked their bank for the money of " + row.get(1) + " back. Answer at the payment service in time." : "Money for " + row.get(1) + " was given back at the payment service. Book it here too.");
            }
            default -> { }
        }
    }

    // ---- when no message comes

    static final String KIND = "accounting.online";

    void check(Check check) {
        if (db.fetchOne("SELECT 1 FROM accounting.online_payment WHERE id = ?::uuid AND state = 'OPEN' LIMIT 1", check.payment()) == null) return;
        look(check.payment(), "check " + check.step());
        if (check.step() + 1 < AGAIN.length) jobs.getObject().addAt(KIND, new Check(check.payment(), check.step() + 1), OffsetDateTime.now().plusMinutes(AGAIN[check.step() + 1]));
    }

    void daily(LocalDate today) {
        if (db.fetchOne("SELECT 1 FROM accounting.settings WHERE pay_online LIMIT 1") == null || !connections.getObject().ready(Connector.Kind.PAYMENT)) return;
        // A page that is long over and that nobody paid is left alone after a month.
        for (var id : db.fetch("SELECT id FROM accounting.online_payment WHERE state IN ('OPEN', 'PENDING') AND page_id IS NOT NULL AND created_at > now() - interval '30 days' ORDER BY id").getValues(0, UUID.class)) look(id, "day " + today);
        db.execute("UPDATE accounting.online_payment SET state = 'ENDED', version = version + 1, updated_at = now() WHERE state = 'OPEN' AND created_at <= now() - interval '30 days'");
        if (db.fetchOne("SELECT 1 FROM accounting.online_payment WHERE state = 'PAID' AND payout_id IS NULL AND paid_on > ?::date - 60 LIMIT 1", today) != null) connections.getObject().queue(Connector.Kind.PAYMENT, "payouts", Map.of(), "payouts " + today);
    }
}
