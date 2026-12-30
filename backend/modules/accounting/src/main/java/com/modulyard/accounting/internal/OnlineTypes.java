package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.ONLINE_PAYMENT;
import static com.modulyard.accounting.Accounting.ONLINE_PAYOUT;
import static com.modulyard.accounting.Accounting.ONLINE_REFUND;
import static com.modulyard.accounting.Accounting.RECEIPT;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OnlineSubject;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** What people see of online payments, and the ways in from outside. */
@Configuration
class OnlineTypes {

    @Bean static NumberSeries onlineNumbers() { return new NumberSeries("ONL", "Online payments"); }
    @Bean static NumberSeries onlineRefundNumbers() { return new NumberSeries("ORF", "Money given back online"); }
    @Bean static NumberSeries onlinePayoutNumbers() { return new NumberSeries("OPO", "Money from the payment service"); }

    @Bean
    static PersonalData onlinePersonalData() {
        return new PersonalData(PersonalData.Place.of("Online payments", "accounting.online_payment").busyWhen("t.state = 'PENDING'", "An online payment is still on its way."),
                PersonalData.Place.of("Money given back online", "accounting.online_refund").busyWhen("t.state = 'ASKED'", "Money is being given back online."));
    }

    @Bean
    RecordType onlinePayment(ObjectProvider<Online> online) {
        return new RecordType(ONLINE_PAYMENT, "Online payment", "Online payments", "accounting.online_payment", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.text("about", "For").asReadOnly().searchable(),
                Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(), Field.choice("state", "State", "OPEN", "Page is open", "PENDING", "Waiting for the bank", "PAID", "Paid", "REVIEW", "Needs a look", "ENDED", "Not paid").asReadOnly(),
                Field.of("date", "Started", Kind.DATE).asReadOnly(), Field.of("paidOn", "Paid on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly(), Field.of("refunded", "Given back", Kind.MONEY).asReadOnly(),
                Field.of("fee", "Fee of the service", Kind.MONEY).asReadOnly(), Field.of("problem", "What to look at", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.link("receiptId", "Receipt", RECEIPT).asReadOnly().hiddenInList(),
                Field.link("payoutId", "Arrived at the bank with", ONLINE_PAYOUT).asReadOnly().hiddenInList(), Field.text("paymentRef", "Number at the service").asReadOnly().searchable().hiddenInList())
                .sortedBy("-date").lockedWhen(r -> Optional.of("The payment service keeps this. Give money back to change it.")).createdBySystem()
                .action(new Action("look", "Ask the service again", AccountingTypes.BANK, false, r -> r.is("state", "OPEN") || r.is("state", "PENDING"), r -> online.getObject().askAgain(r)))
                .action(new Action("reviewed", "I looked at it", AccountingTypes.BANK, true, r -> r.is("state", "REVIEW"), r -> online.getObject().reviewed(r)));
    }

    @Bean
    RecordType onlineRefund(ObjectProvider<Online> online) {
        return new RecordType(ONLINE_REFUND, "Money given back online", "Money given back online", "accounting.online_refund", "number", Field.text("number", "Number").asReadOnly().searchable(),
                Field.link("paymentId", "Online payment", ONLINE_PAYMENT).choosingFrom("state=PAID").asRequired(), Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(),
                Field.choice("state", "State", "DRAFT", "Draft", "ASKED", "Asked the service", "DONE", "Given back", "REFUSED", "Refused").asReadOnly(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"),
                Field.of("amount", "Amount, or empty for all that is left", Kind.MONEY), Field.text("reason", "Why"), Field.of("problem", "Why it was refused", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.link("receiptId", "Refund in the books", RECEIPT).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(d -> online.getObject().checkRefund(d)).lockedWhen(AccountingTypes::notDraft)
                .action(new Action("send", "Give the money back", ONLINE_REFUND + ".post", true, AccountingTypes::draft, r -> online.getObject().sendRefund(r)));
    }

    @Bean
    RecordType onlinePayout(ObjectProvider<Online> online) {
        return new RecordType(ONLINE_PAYOUT, "Payout from the payment service", "Payouts from the payment service", "accounting.online_payout", "number", Field.text("number", "Number").asReadOnly().searchable(),
                Field.choice("state", "State", "REVIEW", "Needs a look", "POSTED", "Posted", "RETURNED", "Sent back by the bank").asReadOnly(), Field.of("arrives", "At the bank on", Kind.DATE).asReadOnly(), Field.of("taken", "Payments and refunds", Kind.MONEY).asReadOnly(),
                Field.of("fees", "Fees", Kind.MONEY).asReadOnly(), Field.of("amount", "Arrives at the bank", Kind.MONEY).asReadOnly(), Field.of("problem", "What to look at", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(),
                Field.text("outsideId", "Number at the service").asReadOnly().searchable().hiddenInList(),
                Field.lines("lines", "What is in it", "accounting.online_payout_line", Field.choice("kind", "Kind", "PAYMENT", "Payment", "REFUND", "Given back", "OTHER", "Something else"), Field.link("paymentId", "Online payment", ONLINE_PAYMENT), Field.link("refundId", "Given back with", ONLINE_REFUND),
                        Field.text("about", "Text of the service"), Field.of("amount", "Amount", Kind.MONEY), Field.of("fee", "Fee", Kind.MONEY), Field.text("problem", "What to look at"), Field.text("outsideId", "Number at the service")).asReadOnly())
                .sortedBy("-arrives").lockedWhen(r -> Optional.of("The payment service made this list.")).createdBySystem()
                .action(new Action("post", "Post it as it is", ONLINE_PAYOUT + ".post", true, r -> r.is("state", "REVIEW"), r -> online.getObject().post(r)));
    }

    /** Invoices, wherever the customer found the link. */
    @Bean
    OnlineSubject payInvoiceOnline(ObjectProvider<Online> online) {
        return new OnlineSubject() {
            @Override public String key() { return Online.INVOICE; }
            @Override public UUID paid(UUID id, Money money) { return online.getObject().invoicePaid(id, money); }
        };
    }

    @Component
    static class Checks implements Jobs.Handler<Online.Check>, Daily {
        private final ObjectProvider<Online> online;
        private final TransactionTemplate transaction;

        Checks(ObjectProvider<Online> online, TransactionTemplate transaction) {
            this.online = online;
            this.transaction = transaction;
        }

        @Override public String kind() { return Online.KIND; }
        @Override public Class<Online.Check> payloadType() { return Online.Check.class; }
        @Override public void run(Online.Check check) { transaction.executeWithoutResult(s -> online.getObject().check(check)); }
        @Override public void run(LocalDate today) { online.getObject().daily(today); }
    }

    /** Where the payment service sends the customer. Nothing it says is believed: the service is asked what happened. */
    @RestController
    static class Back {
        private final Online online;
        private final Throttle throttle;

        Back(Online online, Throttle throttle) {
            this.online = online;
            this.throttle = throttle;
        }

        @RequestMapping(path = "/api/open/paid/{company}/{payment}", method = {RequestMethod.GET, RequestMethod.POST})
        ResponseEntity<Void> back(@PathVariable UUID company, @PathVariable UUID payment, HttpServletRequest request) {
            throttle.use("online payment", request.getRemoteAddr(), 120);
            try (var ignored = Actor.enter(Actor.system(company))) {
                return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(online.returned(payment))).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").build();
            } catch (Problem p) {
                return ResponseEntity.status(p.status()).build();
            }
        }
    }
}
