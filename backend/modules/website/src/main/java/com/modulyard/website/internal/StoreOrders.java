package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.OnlineSubject;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import com.modulyard.sales.Sales;
import com.modulyard.website.internal.Basket.Cart;
import com.modulyard.website.internal.Basket.Sum;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** An order from the store, from the last click until it is paid and sent. The sales order behind it does the real work. */
@Component
class StoreOrders implements OnlineSubject {

    record Invoice(UUID id, String number, String kind) {}
    record Checkout(String code, PurchaseRequests.Request request) {}

    private static final int AFTER_SALES = OrderLinks.FIRST + 20;
    /** Somebody at a payment page is still there, so this is short. */
    private static final int TEST_MINUTES = 30, CARD_MINUTES = 60;
    private static final String BILL = "website.bill", EXPIRE = "website.expire";
    record Work(UUID order) {}

    private final DSLContext db;
    private final OrderRules rules;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderDesk> desk;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Settlements> settlements;
    private final ObjectProvider<Jobs> jobs;
    private final Basket basket;
    private final Customers customers;
    private final Sites sites;
    private final Shop shop;
    private final Company.Current companies;

    private final Extras extras;
    private final ObjectProvider<OnlinePayments> online;
    private final org.springframework.transaction.support.TransactionTemplate transaction;

    private final Buyers buyers;
    private final PurchaseRequests purchases;

    private final Market market;

    StoreOrders(Market market, Buyers buyers, Extras extras, DSLContext db, ObjectProvider<Records> records, ObjectProvider<OrderDesk> desk, ObjectProvider<OrderLinks> links, ObjectProvider<Settlements> settlements, ObjectProvider<Jobs> jobs, Basket basket, Customers customers, Sites sites,
            Shop shop, Company.Current companies, OrderRules rules, PurchaseRequests purchases, ObjectProvider<OnlinePayments> online, org.springframework.transaction.support.TransactionTemplate transaction) {
        this.online = online;
        this.transaction = transaction;
        this.extras = extras;
        this.buyers = buyers;
        this.purchases = purchases;
        this.market = market;
        this.rules = rules;
        this.db = db;
        this.records = records;
        this.desk = desk;
        this.links = links;
        this.settlements = settlements;
        this.jobs = jobs;
        this.basket = basket;
        this.customers = customers;
        this.sites = sites;
        this.shop = shop;
        this.companies = companies;
    }

    /** What is given at once cannot be paid at the door. */
    static List<String> waysToPay(Site site, Sum sum, Buyers.Buyer buyer, boolean card) {
        var ways = new ArrayList<String>();
        if (buyer != null && buyer.onAccount() && !sum.payFirst()) ways.add("ACCOUNT");
        if (site.payCash() && !sum.payFirst()) ways.add("CASH");
        if (card) ways.add("CARD");
        if (site.payBank()) ways.add("BANK");
        if (site.payTest()) ways.add("TEST");
        return ways;
    }

    private Rec get(UUID id) { return Actor.withModuleRights(() -> records.getObject().get(STORE_ORDER, id)); }
    private Rec lock(UUID id) { return Actor.withModuleRights(() -> records.getObject().lock(STORE_ORDER, id)); }
    private void set(UUID id, Map<String, Object> values, String action) { records.getObject().set(STORE_ORDER, id, values, action); }

    /** @param code the secret part of the address the customer got */
    Rec find(String code) {
        var row = db.fetchOne("SELECT id FROM website.store_order WHERE code = ?", code);
        if (row == null) throw Problem.notFound();
        return get(row.get(0, UUID.class));
    }

    /** What somebody who signed in ordered before, the newest first. */
    List<Rec> of(Customers.Customer customer) {
        return db.fetch("SELECT id FROM website.store_order WHERE lower(email) = ? AND archived_at IS NULL ORDER BY id DESC LIMIT 100", customer.email()).getValues(0, UUID.class).stream().map(this::get).toList();
    }

    /**
     * @param token of the basket; @param seen the total the customer agreed to
     * @return the code of the order. Pressing twice gives the same one.
     */
    Checkout place(String token, Site site, Customers.Customer customer, String pay, String seen) {
        // Locked, so a second press waits here and then finds the order.
        var cart = basket.find(token, true);
        if (cart == null) throw Problem.conflict("Your basket is empty.");
        if (cart.state().equals("ORDERED")) return new Checkout(db.fetchSingle("SELECT code FROM website.cart WHERE id = ?::uuid", cart.id()).get(0, String.class), null);
        if (!cart.known()) throw Problem.conflict("Tell us first who you are and where this goes.");
        var sum = basket.sum(cart, site, customers.contact(customer), true);
        if (!sum.ok()) throw Problem.conflict("Something in your basket changed. Please look at it again.");
        if (sum.couponProblem() != null) throw Problem.conflict(sum.couponProblem());
        var buyer = buyers.of(customer);
        if (site.closed() && buyer == null) throw Problem.conflict("Only business customers can order here. Please sign in.");
        if (buyer != null && buyer.most() != null && sum.total().compareTo(buyer.most()) > 0) throw Problem.conflict("Your orders can be up to " + shop.money(buyer.most()) + ". Please contact us for a larger one.");
        if (buyer != null && "ACCOUNT".equals(pay) && buyers.why(buyer, sum.total()) != null) throw Problem.conflict(buyers.why(buyer, sum.total()));
        if (sum.giftProblem() != null) throw Problem.conflict(sum.giftProblem());
        if (sum.total().signum() == 0) pay = "BANK";
        else if (!waysToPay(site, sum, buyer, site.payCard() && online.getObject().ready()).contains(pay)) throw Problem.invalidField("pay", "Choose how you want to pay.");
        if (sum.way() == null && needsWay(sum)) throw Problem.conflict(cart.at() == null ? "Choose how you want to get it." : "The time you chose is not free any more. Please choose another one.");
        if (!sum.total().toPlainString().equals(seen)) throw Problem.conflict("A price changed while you were here. Please look at the total again.");
        var purchase = purchases.gate(buyer, cart, sum, site, pay);
        if (purchase != null && !purchase.state().equals("APPROVED")) return new Checkout(null, purchase);
        var contact = buyer != null ? buyer.contact() : customers.buyer(cart);
        var lines = new ArrayList<OrderDesk.Line>();
        for (var l : sum.lines()) lines.add(new OrderDesk.Line(l.item(), null, l.name(), l.quantity(), l.price(), l.discount(), l.taxGroup()));
        if (sum.delivery() != null && sum.delivery().signum() > 0) lines.add(new OrderDesk.Line(null, null, sum.way().name(), BigDecimal.ONE, sum.delivery(), null, sum.way().taxGroup()));
        var today = companies.get().today();
        boolean collect = cart.kind().equals("COLLECT");
        var address = sum.noParcel() ? "Nothing has to be sent" : collect ? "The customer collects this" + (sum.way() == null ? "." : ": " + sum.way().name()) : cart.name() + ", " + cart.address() + (cart.phone() == null ? "" : ", " + cart.phone());
        var placed = desk.getObject().place(new OrderDesk.Ask(contact, today, site.taxIncluded(), site.warehouse(), address, cart.reference() == null || buyer == null ? "Online" : cart.reference(), cart.note(), lines, sum.way() == null ? null : sum.way().on()));
        for (var l : sum.lines()) if (placed.missing().contains(l.item()) && !shop.sold(l.item()).withoutStock() && !shop.ahead(l.item())) throw Problem.conflict("Somebody else just bought the last " + l.name() + ". Please look at your basket again.");
        var whole = sum.gift() == null ? sum.total() : sum.total().add(sum.gift().amount());
        if (placed.total().compareTo(whole) != 0) throw new IllegalStateException("The store says " + whole + " and the order " + placed.total());
        if (sum.coupon() != null) db.execute("UPDATE website.coupon SET used = used + 1 WHERE id = ?::uuid", sum.coupon().id());
        boolean free = sum.total().signum() == 0, waits = !free && !List.of("CASH", "ACCOUNT").contains(pay);
        var payBy = !waits ? null : pay.equals("TEST") ? OffsetDateTime.now().plusMinutes(TEST_MINUTES) : pay.equals("CARD") ? OffsetDateTime.now().plusMinutes(CARD_MINUTES) : OffsetDateTime.now().plusHours(site.holdHours());
        var code = Tokens.make();
        var values = new HashMap<String, Object>(Map.of("number", placed.number(), "code", code, "orderId", placed.id(), "contactId", contact, "date", today, "state", waits ? "WAITING" : "OPEN", "pay", pay, "name", cart.name(), "email", cart.email()));
        values.putAll(Map.of("collect", collect && !sum.noParcel(), "noParcel", sum.noParcel(), "saved", sum.saved(), "delivery", sum.delivery() == null ? BigDecimal.ZERO : sum.delivery(), "total", sum.total(), "how", String.join("\n", sum.how()), "byStock", placed.byStock()));
        values.put("phone", cart.phone());
        values.put("address", collect ? null : cart.address());
        values.put("note", cart.note());
        values.put("siteId", sites.now());
        values.put("reference", buyer == null ? null : cart.reference());
        values.put("way", sum.way() == null ? null : sum.way().name());
        values.put("wayId", sum.way() == null ? null : sum.way().id());
        values.put("collectAt", sum.way() == null || sum.way().times() == null ? null : cart.at());
        values.put("couponId", sum.coupon() == null ? null : sum.coupon().id());
        values.put("payBy", payBy);
        if (sum.gift() != null) values.putAll(Map.of("giftCode", sum.gift().code(), "giftAmount", sum.gift().amount()));
        if (free) values.put("paidOn", today);
        var why = rules.why(cart.email(), cart.phone(), sum.total());
        if (why != null) values.putAll(Map.of("review", "WAITING", "reviewWhy", why));
        var id = Actor.withModuleRights(() -> records.getObject().make(STORE_ORDER, values));
        purchases.ordered(purchase, id);
        market.split(get(id), site.taxIncluded(), collect);
        if (sum.gift() != null) set(id, Map.of("giftEntryId", extras.pay(get(id))), "paid with a gift card");
        db.execute("UPDATE website.cart SET state = 'ORDERED', code = ?, updated_at = now() WHERE id = ?::uuid", code, cart.id());
        customers.remember(customer, cart);
        if (waits) jobs.getObject().addAt(EXPIRE, new Work(id), payBy);
        // At a payment page the customer hears from us once they paid.
        if (!List.of("TEST", "CARD").contains(pay) || free) confirmMail(get(id), site, sum);
        if (site.email() != null) mail(site.email(), "New order " + placed.number() + " in the store", cart.name() + " ordered for " + shop.money(sum.total()) + "." + (why == null ? "" : "\n\nPlease look at it before it goes out:\n" + why), null);
        give(id);
        return new Checkout(code, null);
    }

    /** Files and cards are there at once when an order is paid. With nothing else in it the order is done. */
    void give(UUID id) {
        var order = lock(id);
        extras.give(order);
        if (order.is("state", "OPEN") && order.get("paidOn") != null && !order.is("review", "WAITING")) market.release(order);
        if (order.yes("noParcel") && order.is("state", "OPEN") && order.get("paidOn") != null && !order.is("review", "WAITING")) sent(order);
    }

    boolean needsWay(Sum sum) { return !sum.noParcel() && anyWay(); }

    boolean anyWay() { return db.fetchOne("SELECT 1 FROM website.delivery_way WHERE archived_at IS NULL LIMIT 1") != null; }

    // ---- mails

    private void mail(String to, String subject, String text, Rec order) {
        var site = order == null ? sites.need() : sites.of(order.link("siteId"));
        jobs.getObject().add(Email.KIND, new Email(to, subject, text + (order == null ? "" : "\n\nSee your order here:\n" + sites.url(site) + "/order/" + order.text("code")) + "\n\n" + site.name()));
    }

    private void confirmMail(Rec order, Site site, Sum sum) {
        var company = companies.get();
        var text = new StringBuilder("Hello " + order.text("name") + ",\n\nThank you for your order " + order.text("number") + ".\n\n");
        for (var l : sum.lines()) text.append(company.number(l.quantity())).append(" x ").append(l.name()).append(": ").append(shop.money(l.full())).append('\n');
        if (sum.saved().signum() > 0) text.append("Coupon ").append(sum.coupon().code()).append(": -").append(shop.money(sum.saved())).append('\n');
        if (sum.gift() != null) text.append("Gift card: -").append(shop.money(sum.gift().amount())).append('\n');
        if (sum.way() != null) text.append(sum.way().name()).append(": ").append(sum.delivery().signum() == 0 ? "free" : shop.money(sum.delivery())).append('\n');
        text.append("Total: ").append(shop.money(sum.total())).append("\n\n");
        if (sum.files()) text.append("You asked to get your download right after payment, and agreed that it cannot be sent back after that. ");
        text.append(sum.noParcel() ? "You find everything on the page of your order once it is paid." : order.yes("collect") ? "You collect it" + (sum.way() == null || sum.way().place() == null ? "." : " here: " + sum.way().place()) + (order.get("collectAt") == null ? "" : "\nYour time: " + company.moment((OffsetDateTime) order.get("collectAt")) + ".") : "It goes to: " + order.text("address")).append(sum.way() == null || sum.way().on() == null ? "" : "\nWe plan to bring it on " + company.date(sum.way().on()) + ".").append("\n\n");
        if (order.is("state", "WAITING")) text.append("Please pay by ").append(company.moment((OffsetDateTime) order.get("payBy"))).append(" and write ").append(order.text("number")).append(" with the payment:\n").append(site.bankText());
        else if (order.is("pay", "ACCOUNT")) text.append("We send you an invoice.");
        else if (order.get("paidOn") == null) text.append(order.yes("collect") ? "You pay when you collect it." : "You pay in cash when it arrives.");
        else text.append("There is nothing to pay.");
        mail(order.text("email"), "Your order " + order.text("number"), text.toString(), order);
    }

    // ---- money

    private List<UUID> openInvoices(Rec order) {
        return db.fetch("SELECT DISTINCT i.id FROM accounting.order_link l JOIN accounting.invoice i ON i.id = l.document_id WHERE l.order_id = ?::uuid AND l.way = 'BILLED' AND i.kind = 'NORMAL' AND i.state = 'OPEN' AND i.balance > 0 AND i.archived_at IS NULL ORDER BY i.id",
                order.link("orderId")).getValues(0, UUID.class);
    }

    List<Invoice> invoices(Rec order) {
        return db.resultQuery("SELECT DISTINCT i.id, i.number, i.kind FROM accounting.order_link l JOIN accounting.invoice i ON i.id = l.document_id WHERE l.order_id = ?::uuid AND l.way IN ('BILLED', 'CREDITED') AND i.state <> 'DRAFT' AND i.archived_at IS NULL ORDER BY i.number", order.link("orderId"))
                .fetch(r -> new Invoice(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
    }

    /** Money before the invoice is paid ahead, and the invoice uses it later. */
    private void pay(Rec order, Site site) {
        pay(order, order.is("pay", "CASH") ? site.cash() : site.account(), order.is("pay", "CASH") ? "CASH" : "BANK");
    }

    /** Only when it is exactly what the order asks for. Anything else is a part of the invoice, and the order stays open. */
    UUID paidAtTheDoor(UUID id, BigDecimal amount, UUID account) {
        var order = lock(id);
        if (order.get("paidOn") != null || !List.of("OPEN", "SENT").contains(order.text("state"))) return null;
        var asked = order.number("total");
        if (order.is("state", "SENT")) {
            var open = openInvoices(order);
            if (!open.isEmpty()) asked = open.stream().map(i -> settlements.getObject().of(i).balance()).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return asked.compareTo(amount) == 0 ? pay(order, account, "CASH") : null;
    }

    /** @param account where the money is now, @param method how it was paid */
    UUID pay(Rec order, UUID account, String method) {
        if (account == null) throw Problem.conflict("Choose the account for this money first, under Website settings.");
        var settle = settlements.getObject();
        var lines = new ArrayList<Map<String, Object>>();
        var amount = order.number("total");
        if (order.is("state", "SENT")) {
            var open = openInvoices(order);
            var left = open.stream().map(i -> settle.of(i).balance()).reduce(BigDecimal.ZERO, BigDecimal::add);
            // Something may have come back already, so only what the invoices still ask for is taken.
            if (!open.isEmpty()) amount = left;
            for (var invoice : open) lines.add(new HashMap<>(Map.of("documentId", invoice, "amount", settle.of(invoice).balance())));
        }
        var values = new HashMap<String, Object>(Map.of("contactId", order.get("contactId"), "kind", "PAYMENT", "date", companies.get().today(), "accountId", account, "method", method, "reference", order.text("number"), "amount", amount,
                "note", (order.is("pay", "TEST") ? "Test payment of online order " : "Online order ") + order.text("number"), "lines", lines));
        var receipt = Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
        var next = new HashMap<String, Object>(Map.of("receiptId", receipt, "paidOn", companies.get().today()));
        if (order.is("state", "WAITING")) next.put("state", "OPEN");
        next.put("payBy", null);
        set(order.id(), next, "paid");
        give(order.id());
        return receipt;
    }

    // ---- paying by card

    /** The address of the payment page. Not inside a transaction. The goods stay reserved while the page is open. */
    String payOnline(UUID id, String back) {
        var ask = transaction.execute(s -> {
            var order = lock(id);
            if (!order.is("state", "WAITING") || !order.is("pay", "CARD")) throw Problem.conflict("This order cannot be paid any more. Please order again.");
            var first = (OffsetDateTime) order.get("payBy");
            // Asking again and again must not keep the goods from others for ever.
            var last = db.fetchSingle("SELECT created_at + interval '1 day' FROM website.store_order WHERE id = ?::uuid", id).get(0, OffsetDateTime.class);
            var until = OffsetDateTime.now().plusMinutes(CARD_MINUTES);
            if (until.isBefore(last) && until.isAfter(first.plusMinutes(1))) {
                set(id, Map.of("payBy", until), "at the payment page");
                jobs.getObject().addAt(EXPIRE, new Work(id), until);
            }
            return new OnlinePayments.Ask(PAID_ONLINE, id, order.link("contactId"), order.number("total"), "Order " + order.text("number"), order.text("email"), back, CARD_MINUTES - 5, false);
        });
        return online.getObject().start(ask);
    }

    static final String PAID_ONLINE = "store order";

    @Override public String key() { return PAID_ONLINE; }

    @Override
    public UUID paid(UUID id, Money money) {
        var order = lock(id);
        if (order.get("paidOn") != null || !order.is("state", "WAITING")) return null;
        var receipt = pay(order, money.account(), "CARD");
        mail(order.text("email"), "Your order " + order.text("number"), "Hello " + order.text("name") + ",\n\nThank you for your order. We received your payment of " + shop.money(order.number("total")) + (order.yes("noParcel") ? ". You find everything on the page of your order." : " and are getting your order ready."), order);
        return receipt;
    }

    @Override
    public void refunded(UUID id, UUID receipt, BigDecimal amount) {
        var order = lock(id);
        if (!order.yes("refunding")) return;
        set(id, Map.of("refundId", receipt, "refunding", false), "money given back");
        givenBack(order, amount);
    }

    @Override public void notRefunded(UUID id, String why) { if (lock(id).yes("refunding")) set(id, Map.of("refunding", false), "the payment service could not give the money back"); }

    private void givenBack(Rec order, BigDecimal amount) { mail(order.text("email"), "Your money for " + order.text("number"), "Hello " + order.text("name") + ",\n\nWe gave back " + shop.money(amount) + " for your cancelled order.", order); }

    /** The customer pressed pay at the practice page. A second message about the same payment changes nothing. */
    void testPaid(UUID id) {
        var site = sites.need();
        var order = lock(id);
        if (order.get("paidOn") != null) return;
        if (!order.is("pay", "TEST") || !order.is("state", "WAITING")) throw Problem.conflict("This order cannot be paid any more. Please order again.");
        pay(order, site);
        mail(order.text("email"), "Your order " + order.text("number"), "Hello " + order.text("name") + ",\n\nThank you for your order. We received " + shop.money(order.number("total")) + ", as a test payment.", order);
    }

    void paid(Rec order) {
        pay(order, sites.need());
        if (!order.is("state", "SENT") && !order.yes("noParcel")) mail(order.text("email"), "We received your payment for " + order.text("number"), "Hello " + order.text("name") + ",\n\nThank you, your payment is here. We are getting your order ready.", order);
    }

    static boolean canRefund(Rec order) { return List.of("CANCELLED", "EXPIRED").contains(order.text("state")) && order.get("receiptId") != null && order.get("refundId") == null && !order.yes("refunding"); }

    void refund(Rec order) {
        var settle = settlements.getObject();
        var free = settle.of(order.link("receiptId"));
        if (free == null || free.balance().signum() <= 0) throw Problem.conflict("This money was used for another invoice of the customer, or it was given back already.");
        // What was paid by card goes back to the same card, and the customer hears of it when the service has done it.
        if (online.getObject().refund(order.link("receiptId"), free.balance(), "Order " + order.text("number") + " was cancelled")) {
            set(order.id(), Map.of("refunding", true), "asked the payment service to give the money back");
            return;
        }
        var paid = Actor.withModuleRights(() -> records.getObject().get(Accounting.RECEIPT, order.link("receiptId")));
        var values = new HashMap<String, Object>(Map.of("contactId", order.get("contactId"), "kind", "REFUND", "date", companies.get().today(), "accountId", paid.get("accountId"), "method", paid.get("method"), "reference", order.text("number"), "amount", free.balance(),
                "note", "Online order " + order.text("number") + " was cancelled"));
        var refund = Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
        settle.settle(settle.of(refund).id(), free.id(), free.balance(), null, true);
        set(order.id(), Map.of("refundId", refund), "money given back");
        givenBack(order, free.balance());
    }

    /** Money that was paid ahead now pays the invoice. */
    @EventListener
    @Order(AFTER_SALES)
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        var settle = settlements.getObject();
        for (var order : ofDocument(posted.id())) {
            // A gift card paid in the name of the order itself.
            for (var paid : java.util.Arrays.asList(order.get("giftEntryId") == null ? null : order.id(), order.link("receiptId"))) {
                var debt = settle.of(posted.id());
                var money = paid == null ? null : settle.of(paid);
                if (debt == null || !debt.owed() || money == null || !debt.contact().equals(money.contact())) continue;
                var amount = debt.balance().min(money.balance());
                if (amount.signum() > 0) settle.settle(debt.id(), money.id(), amount, null, true);
            }
        }
    }

    // ---- sending

    private List<Rec> ofDocument(UUID document) {
        return links.getObject().ofDocument(document).stream().filter(l -> l.orderType().equals(Sales.ORDER)).map(OrderLinks.Link::order).distinct().toList().stream()
                .flatMap(o -> db.fetch("SELECT id FROM website.store_order WHERE order_id = ?::uuid", o).getValues(0, UUID.class).stream()).toList().stream().map(this::lock).toList();
    }

    @EventListener
    @Order(AFTER_SALES)
    void moved(Goods.Done done) {
        for (var order : ofDocument(done.id())) {
            var all = links.getObject().ofOrder(order.link("orderId")).stream().filter(l -> l.way().equals(OrderLinks.MOVED)).toList();
            if (all.stream().noneMatch(l -> l.document().equals(done.id()))) continue;
            if (done.cancelled() || all.stream().noneMatch(l -> l.state().equals("DONE"))) continue;
            if (order.is("state", "OPEN") && all.stream().noneMatch(l -> l.state().equals("WAITING")) && !market.waits(order.id())) sent(order);
            else if (List.of("OPEN", "SENT").contains(order.text("state"))) bill(order);
        }
    }

    /** A seller sent their part. When nothing else is left the whole order went out. */
    void sellerSent(UUID id, String goods, String tracking) {
        var order = lock(id);
        mail(order.text("email"), "Part of your order " + order.text("number") + " is on its way", "Hello " + order.text("name") + ",\n\nThis was sent to you:\n" + goods + (tracking == null ? "" : "\n\nNumber of the parcel: " + tracking), order);
        if (!order.is("state", "OPEN") || market.waits(id)) return;
        boolean ours = desk.getObject().lines(order.link("orderId")).stream().filter(l -> l.item() != null).anyMatch(l -> db.fetchOne("SELECT 1 FROM website.product p JOIN catalogue.item i ON p.item_id = coalesce(i.variant_of_id, i.id) WHERE i.id = ?::uuid AND p.seller_id IS NOT NULL LIMIT 1", l.item()) == null);
        var moves = links.getObject().ofOrder(order.link("orderId")).stream().filter(l -> l.way().equals(OrderLinks.MOVED)).toList();
        if (!ours || order.yes("byStock") && moves.stream().anyMatch(l -> l.state().equals("DONE")) && moves.stream().noneMatch(l -> l.state().equals("WAITING"))) {
            set(id, Map.of("state", "SENT", "sentOn", companies.get().today()), "sent");
            bill(order);
        }
    }

    void sent(Rec order) {
        if (market.waits(order.id())) throw Problem.conflict("A seller still has to send their part. See Orders of sellers.");
        set(order.id(), Map.of("state", "SENT", "sentOn", companies.get().today()), order.yes("collect") ? "collected" : "sent");
        if (order.yes("noParcel")) mail(order.text("email"), "Your order " + order.text("number") + " is here", "Hello " + order.text("name") + ",\n\nThank you. What you bought is ready for you on the page of your order. Keep the link to yourself: whoever has it can use what is there.", order);
        else if (!order.yes("collect")) mail(order.text("email"), "Your order " + order.text("number") + " is on its way", "Hello " + order.text("name") + ",\n\nYour order left us today and goes to: " + order.text("address")
                + (order.get("paidOn") == null && !order.is("pay", "ACCOUNT") ? "\nPlease have " + shop.money(order.number("total")) + " ready." : ""), order);
        bill(order);
    }

    void ready(Rec order) {
        set(order.id(), Map.of("readyOn", companies.get().today()), "ready to collect");
        mail(order.text("email"), "Your order " + order.text("number") + " is ready", "Hello " + order.text("name") + ",\n\nYour order is ready. Please collect it: " + order.text("way") + (order.get("collectAt") == null ? "" : ", " + companies.get().moment((OffsetDateTime) order.get("collectAt"))) + ".", order);
    }

    /** Later and on its own, so a problem in the books never stops a parcel from leaving. */
    private void bill(Rec order) {
        if (sites.need().invoices()) jobs.getObject().add(BILL, new Work(order.id()));
    }

    // ---- not wanted any more

    static boolean canCancel(Rec order) { return List.of("WAITING", "OPEN").contains(order.text("state")); }

    void cancel(Rec order) {
        if (market.started(order.id())) throw Problem.conflict("A seller sent their part already, so this order cannot be cancelled. Use a return.");
        desk.getObject().cancel(order.link("orderId"));
    }

    /** Somebody may also cancel the sales order itself. Both ways end here. */
    @EventListener
    void changed(RecordChanged change) {
        if (!change.type().equals(Sales.ORDER) || !change.action().equals("cancelled")) return;
        for (var id : db.fetch("SELECT id FROM website.store_order WHERE order_id = ?::uuid", change.id()).getValues(0, UUID.class)) {
            var order = lock(id);
            if (!canCancel(order)) continue;
            end(order, "CANCELLED", "cancelled");
            mail(order.text("email"), "Your order " + order.text("number") + " is cancelled", "Hello " + order.text("name") + ",\n\nYour order was cancelled." + (order.get("receiptId") == null ? "" : " You get your money back."), order);
        }
    }

    private void end(Rec order, String state, String action) {
        var values = new HashMap<String, Object>(Map.of("state", state));
        values.put("payBy", null);
        set(order.id(), values, action);
        extras.takeBack(order);
        market.end(order);
        if (order.get("couponId") != null) db.execute("UPDATE website.coupon SET used = used - 1 WHERE id = ?::uuid AND used > 0", order.get("couponId"));
    }

    private void expire(UUID id) {
        var order = lock(id);
        if (!order.is("state", "WAITING") || order.get("paidOn") != null || ((OffsetDateTime) order.get("payBy")).isAfter(OffsetDateTime.now())) return;
        if (order.is("pay", "CARD")) {
            // Perhaps they paid and the message is late. Money on its way through a bank can take days.
            var state = online.getObject().state(PAID_ONLINE, id);
            var by = (OffsetDateTime) order.get("payBy");
            boolean bank = state == OnlinePayments.State.PENDING && by.plusDays(14).isAfter(OffsetDateTime.now());
            if (bank || state == OnlinePayments.State.OPEN && by.plusHours(1).isAfter(OffsetDateTime.now())) {
                online.getObject().ask(PAID_ONLINE, id);
                jobs.getObject().addAt(EXPIRE, new Work(id), OffsetDateTime.now().plusMinutes(bank ? 720 : 10));
                return;
            }
        }
        end(order, "EXPIRED", "not paid in time");
        desk.getObject().cancel(order.link("orderId"));
        mail(order.text("email"), "Your order " + order.text("number") + " has ended", "Hello " + order.text("name") + ",\n\nWe did not receive a payment in time, so your order has ended. If you did pay, please tell us. You are welcome to order again.", order);
    }

    // ---- returns

    boolean canReturn(Rec order, Site site) {
        return !order.yes("noParcel") && order.is("state", "SENT") && order.get("sentOn") != null && !order.date("sentOn").plusDays(site.returnDays()).isBefore(companies.get().today()) && waitingReturn(order) == null;
    }

    String waitingReturn(Rec order) {
        var row = db.fetchOne("SELECT coalesce(note, '') FROM sales.customer_return WHERE order_id = ?::uuid AND state = 'WAITING' LIMIT 1", order.link("orderId"));
        return row == null ? null : row.get(0, String.class);
    }

    void askReturn(UUID id, Site site, Map<UUID, BigDecimal> quantities, String reason, String note) {
        var order = lock(id);
        if (!canReturn(order, site)) throw Problem.conflict("You cannot send this back here any more. Please contact us.");
        var stays = extras.given(order, desk.getObject().lines(order.link("orderId"))).stays();
        if (desk.getObject().lines(order.link("orderId")).stream().anyMatch(l -> quantities.containsKey(l.line()) && quantities.get(l.line()).signum() > 0 && stays.contains(l.item()))) throw Problem.conflict("Downloads and gift cards cannot be sent back.");
        desk.getObject().askReturn(order.link("orderId"), quantities, reason, note);
        set(id, Map.of(), "customer asked to send something back");
        market.comesBack(order, quantities, note);
        mail(order.text("email"), "Sending back " + order.text("number"), "Hello " + order.text("name") + ",\n\nWe know that you want to send something back. We tell you how once we looked at it.", order);
        if (site.email() != null) mail(site.email(), "A return for " + order.text("number"), order.text("name") + " wants to send something back. See Returns under Sales.", null);
    }

    // ---- later

    /** One handler for each kind of work. */
    @org.springframework.context.annotation.Configuration
    static class Later {

        @org.springframework.context.annotation.Bean
        Jobs.Handler<Work> websiteExpire(StoreOrders orders, TransactionTemplate transaction) { return new Handler(EXPIRE, transaction, orders::expire); }

        @org.springframework.context.annotation.Bean
        Jobs.Handler<Work> websiteBill(StoreOrders orders, TransactionTemplate transaction, DSLContext db) {
            return new Handler(BILL, transaction, id -> {
                // Without a chart of accounts there are no invoices yet. The health check tells about these orders.
                if (db.fetchOne("SELECT 1 FROM accounting.account WHERE kind = 'RECEIVABLE' LIMIT 1") == null) return;
                orders.desk.getObject().bill(orders.get(id).link("orderId"));
            });
        }
    }

    private record Handler(String kind, TransactionTemplate transaction, java.util.function.Consumer<UUID> work) implements Jobs.Handler<Work> {
        @Override public Class<Work> payloadType() { return Work.class; }
        @Override public void run(Work payload) { transaction.executeWithoutResult(s -> work.accept(payload.order())); }
    }
}
