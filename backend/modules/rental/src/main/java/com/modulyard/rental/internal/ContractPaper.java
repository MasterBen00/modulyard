package com.modulyard.rental.internal;

import static org.springframework.web.util.HtmlUtils.htmlEscape;

import com.modulyard.platform.Company;
import com.modulyard.platform.Paper;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.ZonedDateTime;
import java.util.HexFormat;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The contract on paper: who, what, when, the price of each period, the late fee, the deposit and the terms. */
@Component
class ContractPaper {

    private final DSLContext db;
    private final Paper paper;
    private final Settings settings;
    private final Charges charges;
    private final Company.Current companies;

    ContractPaper(DSLContext db, Paper paper, Settings settings, Charges charges, Company.Current companies) {
        this.db = db;
        this.paper = paper;
        this.settings = settings;
        this.charges = charges;
        this.companies = companies;
    }

    static String hash(String page) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(page.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String when(ZonedDateTime at) { return companies.get().date(at.toLocalDate()) + " " + at.toLocalTime().toString().substring(0, 5); }
    private String money(BigDecimal amount) { return htmlEscape(companies.get().money(amount)); }

    /** What the customer agrees to besides the price. Shown before they accept, too. */
    String rules(java.util.UUID contract, List<Contracts.Hire> hires) {
        var c = companies.get();
        var all = new java.util.LinkedHashSet<String>();
        for (var h : hires) {
            var t = h.terms();
            if (!t.free() && t.meter() != null) all.add(t.item() + ": " + (t.meterFree() == null || t.meterFree() == 0 ? c.money(t.meterPrice()) + " for each of the " + t.meter().word + "."
                    : c.number(BigDecimal.valueOf(t.meterFree())) + " " + t.meter().word + " are free each day, then " + c.money(t.meterPrice()) + " for each one more."));
            if (!t.free() && t.fuelPrice() != null) all.add(t.item() + " comes back with as much fuel as it left with, or each missing eighth of the tank costs " + c.money(t.fuelPrice()) + ".");
            if (!t.free() && t.buyPrice() != null) all.add("You may keep " + t.item() + " for " + c.money(t.buyPrice()) + (t.rentCounts() == null || t.rentCounts().signum() == 0 ? "." : ". " + t.rentCounts().stripTrailingZeros().toPlainString() + "% of the rent for it counts for this."));
            if (t.free() || t.latePer() == null) continue;
            all.add("Late return of " + t.item() + ": " + c.money(t.latePrice()) + " for each late " + t.latePer().word + (t.grace() > 0 ? " after " + t.grace() + " free minutes" : "")
                    + (t.lateMostDay() == null ? "" : ", at most " + c.money(t.lateMostDay()) + " a day") + (t.lateMost() == null ? "" : ", at most " + c.money(t.lateMost()) + " in total") + ".");
        }
        if (!hires.isEmpty()) all.add(hires.getFirst().terms().early().equals("KEEP") ? "The price stays the same when something comes back early." : "When something comes back early, the price is calculated again for the shorter time.");
        if (db.fetchOne("SELECT 1 FROM rental.contract WHERE id = ?::uuid AND billed = 'MONTHLY' LIMIT 1", contract) != null) all.add("The rent is billed each month ahead, in parts by the length of the month.");
        var cover = charges.cover(contract);
        if (cover != null) all.add(cover.name() + ": when something is damaged" + (cover.missing() ? ", lost or stolen" : "") + ", you pay at most " + c.money(cover.most()) + " for each case." + (cover.missing() ? "" : " Lost and stolen things are not covered.") + (cover.about() == null ? "" : " " + cover.about()));
        var terms = settings.get().terms();
        return String.join("\n", all) + (terms == null ? "" : "\n\n" + terms);
    }

    private String oneWay(Rec r) {
        if (r.link("branchId") == null) return "";
        var names = db.fetchSingle("SELECT (SELECT name FROM platform.branch WHERE id = ?::uuid), (SELECT name FROM platform.branch WHERE id = ?::uuid)", r.link("branchId"), Contracts.end(r));
        return "<br>Picked up in " + htmlEscape(names.get(0, String.class)) + ", brought back to " + htmlEscape(names.get(1, String.class)) + (r.number("onewayEach") == null || r.number("onewayEach").signum() == 0 ? "" : ": <b>" + money(r.number("onewayEach")) + "</b> more for each unit or kit");
    }

    /** @param signer null while it is only a quote */
    String make(Rec r, List<Contracts.Hire> hires, String signer) {
        var contact = db.fetchSingle("SELECT name, coalesce(email, ''), coalesce(phone, '') FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        var first = hires.getFirst();
        var b = new StringBuilder("<p><b>").append(htmlEscape(contact.get(0, String.class))).append("</b><br>").append(htmlEscape((contact.get(1, String.class) + "  " + contact.get(2, String.class)).strip())).append("</p><p>From <b>").append(when(first.from())).append("</b> to <b>").append(when(first.to())).append("</b> (")
                .append(htmlEscape(first.from().getZone().getId())).append(")</p><table><thead><tr><th>Item</th><th>Price for one</th><th class=\"n\">Pieces</th><th class=\"n\">Amount</th></tr></thead><tbody>");
        for (var h : hires) {
            var blocks = h.terms().blocks(h.from(), h.to());
            var each = blocks == null ? BigDecimal.ZERO : Pricing.total(blocks);
            b.append("<tr><td>").append(htmlEscape(h.terms().item() + (h.unitName() == null ? "" : ", " + h.unitName()))).append("</td><td>");
            if (h.terms().free()) b.append("Included");
            else for (var block : blocks) b.append(htmlEscape(block.text())).append(" at ").append(money(block.price())).append("<br>");
            b.append("</td><td class=\"n\">").append(h.quantity()).append("</td><td class=\"n\">").append(h.terms().free() ? "" : money(each.multiply(BigDecimal.valueOf(h.quantity())))).append("</td></tr>");
        }
        b.append("</tbody></table><p>Rent: <b>").append(money(r.number("rent"))).append("</b>").append(r.number("coverPrice") == null ? "" : "<br>" + htmlEscape(charges.cover(r.id()).name()) + ": <b>" + money(r.number("coverPrice")) + "</b>").append(oneWay(r)).append("<br>Deposit, given back after the return: <b>").append(money(r.number("deposit"))).append("</b></p>");
        b.append("<h2>Rules</h2><p>").append(htmlEscape(rules(r.id(), hires)).replace("\n", "<br>")).append("</p>");
        if (signer != null) b.append("<p>Signed by <b>").append(htmlEscape(signer)).append("</b> on ").append(when(ZonedDateTime.now(first.from().getZone()))).append(".</p>");
        return paper.page(signer == null ? "Rental quote" : "Rental contract", r.text("number"), b.toString());
    }
}
