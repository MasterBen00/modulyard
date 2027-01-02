package com.modulyard.subscriptions.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.subscriptions.CustomerPage;
import com.modulyard.subscriptions.internal.Billing.Bill;
import com.modulyard.subscriptions.internal.Billing.Saved;
import com.modulyard.subscriptions.internal.Payments.Owed;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Emails to customers. Each one ends with the private page, where they can see and change everything. */
@Component
class Messages implements CustomerPage {

    private static final int LINK_DAYS = 400;

    private final DSLContext db;
    private final Jobs jobs;
    private final Settings settings;
    private final Company.Current companies;
    private final String webUrl;

    Messages(DSLContext db, Jobs jobs, Settings settings, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.jobs = jobs;
        this.settings = settings;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    // ---- the private page

    /** A new address. Older ones keep working. */
    @Override
    public String link(UUID subscription) {
        var token = Tokens.make();
        db.execute("DELETE FROM subscriptions.link WHERE subscription_id = ?::uuid AND ends_at < now()", subscription);
        db.execute("INSERT INTO subscriptions.link (company_id, subscription_id, token_hash, ends_at) VALUES (?::uuid, ?::uuid, ?, now() + make_interval(days => ?))", Actor.current().requireCompany(), subscription, Tokens.hash(token), LINK_DAYS);
        return address(token);
    }

    String address(String token) { return webUrl + "/open/subscriptions/" + token; }

    void stopLinks(UUID subscription) { db.execute("DELETE FROM subscriptions.link WHERE subscription_id = ?::uuid", subscription); }

    UUID opened(String token) {
        var row = db.fetchOne("SELECT subscription_id FROM subscriptions.link WHERE token_hash = ? AND ends_at > now()", Tokens.hash(token));
        if (row == null) throw Problem.notFound();
        return row.get(0, UUID.class);
    }

    // ---- emails

    private String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }

    private String date(LocalDate date) { return companies.get().date(date); }

    /** @return false when the customer has no email address */
    private boolean mail(Sub s, String subject, String text) {
        if (s.test() || s.quiet()) return false;
        var c = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", s.payer());
        if (c.get(1) == null) return false;
        var note = settings.get().emailNote();
        jobs.add(Email.KIND, new Email(c.get(1, String.class), (subject + ": " + s.main().plan().name()).replaceAll("\\s+", " "), "Hello " + c.get(0) + ",\n\n" + text + (note == null || note.isBlank() ? "" : "\n\n" + note)
                + "\n\nSee your invoices, or change, pause or cancel here:\n" + link(s.id()) + "\n\nSubscription " + s.number() + "\n" + companies.get().name()));
        return true;
    }

    /** What was billed, or an empty text when nothing was. */
    private String paper(Sub s, Saved saved) {
        if (saved == null || saved.invoice() == null) return "";
        var i = db.fetchSingle("SELECT number, total, balance, due_on FROM accounting.invoice WHERE id = ?::uuid", saved.invoice());
        if (saved.total().signum() < 0) return "\n\nYou get " + money(i.get(1, BigDecimal.class)) + " back with credit note " + i.get(0) + ". It is used for your next invoice.";
        var left = i.get(2, BigDecimal.class);
        return "\n\nInvoice " + i.get(0) + ": " + money(i.get(1, BigDecimal.class)) + (left.signum() == 0 ? ", already paid." : settings.automatic(s.payRef()) ? ". We collect " + money(left) + " for you, so you do not have to do anything."
                : ", " + money(left) + " to pay by " + date(i.get(3, LocalDate.class)) + ".");
    }

    private static String until(Sub s, String text) { return s.nextOn() == null ? "" : text; }

    void planned(Sub s) { mail(s, "Your subscription", "Your subscription to " + s.main().plan().name() + " starts on " + date(s.startsOn()) + "."); }

    void started(Sub s, Bill bill, Saved saved) {
        mail(s, "Your subscription has started", bill == null ? "Your free trial of " + s.main().plan().name() + " has started. It is free until " + date(s.end()) + ". After that you pay for each " + s.main().plan().period() + ", unless you cancel before."
                : "Your subscription to " + s.main().plan().name() + " has started." + paper(s, saved) + "\n\nThe next period starts on " + date(s.nextOn()) + ".");
    }

    void billed(Sub s, Bill bill, Saved saved, String text) { mail(s, "Your new period", text + "\n\nThis period: " + date(bill.from()) + " to " + date(bill.to()) + "." + paper(s, saved)); }

    void changed(Sub s, Bill bill) {
        var parts = new StringBuilder("Your subscription is changed. You have now:");
        for (var p : s.parts()) parts.append("\n- ").append(p.plan().name()).append(p.price().person() || p.quantity() > 1 ? ", " + p.quantity() + (p.price().person() ? " " + (p.price().unit() == null ? "people" : p.price().unit()) : " times") : "");
        var paper = bill == null || bill.total().signum() == 0 ? "" : bill.total().signum() < 0 ? "\n\nYou get " + money(bill.total().negate()) + " back for the time you do not use. It is used for your next invoice." : "\n\nThe difference for the rest of this period is " + money(bill.total()) + ".";
        mail(s, "Your subscription is changed", parts + paper);
    }

    void stopPlanned(Sub s) {
        boolean end = s.atEnd().equals("END");
        mail(s, end ? "Your subscription will end" : "Your subscription will pause", (end ? "You cancelled your subscription. You can use it until " : "Your subscription will pause. You can use it until ") + date(s.end()) + ", and you do not pay for the time after that."
                + (s.resumeOn() == null ? "" : " It starts again on " + date(s.resumeOn()) + ".") + "\n\nDid you change your mind? You can keep it on the page below until that day.");
    }

    void stopped(Sub s, Bill bill, String reason) {
        boolean end = s.is("ENDED");
        mail(s, end ? "Your subscription has ended" : "Your subscription is paused", (Life.NOT_PAID.equals(reason) ? "We did not receive your payment, so your subscription " + (end ? "has ended." : "is paused. It can start again after you pay.") : end ? "Your subscription has ended. Thank you for being with us." : "Your subscription is paused.")
                + until(s, " It starts again on " + (s.nextOn() == null ? "" : date(s.nextOn())) + ".")
                + (bill == null || bill.total().signum() == 0 ? "" : bill.total().signum() < 0 ? "\n\nYou get " + money(bill.total().negate()) + " back for the time you do not use." : "\n\nThere is a last invoice of " + money(bill.total()) + "."));
    }

    void kept(Sub s) { mail(s, "Your subscription goes on", "Good to have you. Your subscription goes on as before, and the next period starts on " + date(s.nextOn()) + "."); }

    void cap(Sub s, java.math.BigDecimal used, java.math.BigDecimal cap) {
        var c = companies.get();
        boolean over = used.compareTo(cap) >= 0;
        mail(s, over ? "You have reached your limit" : "You are near your limit", "In the period from " + date(s.start()) + " you used " + c.money(used) + " of the " + c.money(cap) + " you want to spend at most, before tax." + (over ? "\n\nThe service may stop until the next period. Tell us when you want a higher limit." : ""));
    }

    void box(Sub s, String contents, LocalDate next) {
        mail(s, "Your box is on its way", "We sent your box today. In it:\n- " + contents.replace("\n", "\n- ") + (next == null || !s.is("ACTIVE") || !s.atEnd().equals("RENEW") ? "" : "\n\nThe next one is planned for " + date(next) + ". On the page below you can skip it or choose another day."));
    }

    void priceMoved(Sub s) { mail(s, "New price", "The price of your subscription changes" + (s.nextOn() == null ? "" : " on " + date(s.nextOn())) + ". You see the new amount on the page below."); }

    void renewal(Sub s, Bill next) {
        mail(s, s.is("TRIAL") ? "Your free trial ends soon" : "Your subscription renews soon", (s.is("TRIAL") ? "Your free trial ends on " + date(s.end()) + ". After that your subscription goes on" : "Your subscription renews on " + date(s.nextOn()))
                + ", and we bill " + money(next.total()) + (next.counted().isEmpty() ? "." : ", with your usage until today.") + "\n\nIf you do not want this, cancel before " + date(s.nextOn()) + ".");
    }

    void reminder(Sub s, Owed owed, LocalDate stopsOn) {
        mail(s, "Reminder", "Invoice " + owed.number() + " was due on " + date(owed.dueOn()) + ", and " + money(owed.balance()) + " is still open. If you have paid already, thank you, and please forget this email." + stops(stopsOn));
    }

    void refused(Sub s, Owed owed, LocalDate next, LocalDate stopsOn) {
        mail(s, "We could not collect your payment", "We could not collect " + money(owed.balance()) + " for invoice " + owed.number() + "." + (next == null ? "" : " We try again on " + date(next) + ".") + " Please check your payment details, or contact us." + stops(stopsOn));
    }

    private String stops(LocalDate day) { return day == null ? "" : "\n\nWithout payment your subscription stops on " + date(day) + "."; }

    void sendLink(Sub s) {
        if (s.test()) throw Problem.conflict("A test subscription sends no emails.");
        if (!mail(s, "Your subscription", "Here is the page of your subscription.")) throw Problem.invalid("This customer has no email address. Add one first.");
    }
}
