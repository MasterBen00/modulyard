package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.GUARANTEE;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Letters of credit and bank guarantees. Only what the bank keeps and charges is in the books; the promise itself is not a debt. */
@Configuration
class Guarantees {

    private static final String POST = GUARANTEE + ".post";
    private static final List<String> FIXED = List.of("direction", "kind", "contactId", "amount", "startsOn", "bankId", "margin", "fee");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Ledger> ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Company.Current companies;

    Guarantees(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Ledger> ledger, ObjectProvider<Settlements> settlements, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.companies = companies;
    }

    @Bean static PersonalData guaranteePersonalData() { return new PersonalData(PersonalData.Place.of("Bank guarantees", "accounting.guarantee")); }

    @Bean
    RecordType bankGuarantee() {
        return new RecordType(GUARANTEE, "Bank guarantee", "Bank guarantees and letters of credit", "accounting.guarantee", "name", Field.text("name", "What it is for").asRequired().searchable(),
                Field.choice("direction", "Whose bank promises", "GIVEN", "Ours, for us", "RECEIVED", "Theirs, for them").asRequired().startingWith("GIVEN"),
                Field.choice("kind", "Kind", "LETTER", "Letter of credit", "TENDER", "For a tender", "PERFORMANCE", "For work done well", "ADVANCE", "For money paid ahead", "PAYMENT", "For a payment", "OTHER", "Other").asRequired().startingWith("LETTER"),
                Field.link("contactId", "The other side", Contacts.CONTACT).asRequired(), Field.text("bankName", "Bank").asRequired().searchable(), Field.text("reference", "Number of the bank").searchable().hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Draft", "OPEN", "Open", "ENDED", "Ended").asReadOnly(), Field.of("amount", "Amount", Kind.MONEY).asRequired(), Field.of("startsOn", "From", Kind.DATE).asRequired().startingWith("TODAY").hiddenInList(), Field.of("endsOn", "Until", Kind.DATE),
                Field.link("bankId", "Our bank account", Accounting.ACCOUNT).choosingFrom("kind=BANK").hiddenInList(), Field.of("margin", "Money the bank keeps until the end", Kind.MONEY).startingWith("0").hiddenInList(), Field.of("fee", "What the bank charges", Kind.MONEY).startingWith("0").hiddenInList(),
                Field.choice("outcome", "How it ended", "RETURNED", "Not needed, the paper came back", "USED", "The bank paid").asReadOnly().hiddenInList(), Field.of("endedOn", "Ended on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.link("entryId", "Entry", Accounting.ENTRY).asReadOnly().hiddenInList(), Field.link("endEntryId", "Entry at the end", Accounting.ENTRY).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("endsOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "ENDED") ? Optional.of("This has ended. Take that back to change it.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "OPEN")) throw Problem.conflict("Say how it ended first."); })
                .action(new Action("open", "The bank gave it", POST, true, r -> r.is("state", "DRAFT"), this::open))
                .action(new Action("returned", "Not needed any more", POST, true, r -> r.is("state", "OPEN"), r -> end(r, "RETURNED")))
                .action(new Action("used", "The bank paid", POST, true, r -> r.is("state", "OPEN"), r -> end(r, "USED")))
                .action(new Action("back", "Take the last step back", POST, true, r -> !r.is("state", "DRAFT"), this::back));
    }

    private static boolean same(Object a, Object b) { return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b); }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        d.setIfEmpty("margin", BigDecimal.ZERO);
        d.setIfEmpty("fee", BigDecimal.ZERO);
        // The end may still move, because banks extend.
        if (!d.isNew() && d.before().is("state", "OPEN") && d.text("state").equals("OPEN")) for (var name : FIXED) if (!same(d.get(name), d.before().get(name))) d.problem(name, "The bank gave it like this. Take that step back first.");
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before it starts.");
        if (d.number("amount") == null || d.number("margin") == null || d.number("fee") == null) return;
        if (d.number("amount").signum() <= 0) d.problem("amount", "Enter an amount above zero.");
        if (d.number("fee").signum() < 0) d.problem("fee", "This cannot be below zero.");
        if (d.number("margin").signum() < 0 || d.number("margin").compareTo(d.number("amount")) > 0) d.problem("margin", "Enter zero up to the whole amount.");
        boolean money = d.number("margin").add(d.number("fee")).signum() != 0;
        if (money && "RECEIVED".equals(d.text("direction"))) d.problem("margin", "Their bank keeps their money, not ours.");
        else if (money && d.get("bankId") == null) d.problem("bankId", "Choose the account the money leaves.");
        if (d.get("bankId") != null && !db.fetchSingle("SELECT kind FROM accounting.account WHERE id = ?::uuid", d.get("bankId")).get(0, String.class).equals("BANK")) d.problem("bankId", "Choose a bank account.");
    }

    private UUID margins() { return ledger.getObject().accountOrAdd("BANK_MARGINS", "1250", "Money banks keep for guarantees", "CURRENT_ASSET"); }

    private UUID post(Rec r, LocalDate day, String what, BigDecimal margin, BigDecimal fee) {
        if (margin.signum() == 0 && fee.signum() == 0) return null;
        var book = ledger.getObject();
        var lines = new ArrayList<Ledger.Line>();
        if (margin.signum() != 0) lines.add(Ledger.Line.of(margins(), margin));
        if (fee.signum() != 0) lines.add(Ledger.Line.of(book.account("BANK_FEES"), fee));
        lines.add(Ledger.Line.of(r.link("bankId"), margin.add(fee).negate()));
        return book.post(new Ledger.Posting(day, "GENERAL", what + ", " + r.text("name"), new Ledger.Source(GUARANTEE, r.id(), r.text("name")), lines, List.of()));
    }

    private void open(Rec r) {
        if (r.date("startsOn").isAfter(companies.get().today())) throw Problem.conflict("It starts on " + companies.get().date(r.date("startsOn")) + ". Do this then.");
        var values = new HashMap<String, Object>(Map.of("state", "OPEN"));
        values.put("entryId", post(r, r.date("startsOn"), "Guarantee opened", r.number("margin"), r.number("fee")));
        records.getObject().set(GUARANTEE, r.id(), values, "opened");
    }

    /** The money comes back to the account either way. What the bank paid is a payment of its own, so the debt it settles is right. */
    private void end(Rec r, String how) {
        var today = companies.get().today();
        var values = new HashMap<String, Object>(Map.of("state", "ENDED", "outcome", how, "endedOn", today));
        values.put("endEntryId", post(r, today, "Guarantee ended", r.number("margin").negate(), BigDecimal.ZERO));
        records.getObject().set(GUARANTEE, r.id(), values, how.equals("USED") ? "the bank paid" : "ended");
    }

    private void back(Rec r) {
        boolean ended = r.is("state", "ENDED");
        var field = ended ? "endEntryId" : "entryId";
        if (r.get(field) != null) ledger.getObject().reverse(r.link(field), companies.get().today(), settlements.getObject());
        var values = new HashMap<String, Object>(Map.of("state", ended ? "OPEN" : "DRAFT"));
        for (var name : List.of(field, "outcome", "endedOn")) values.put(name, null);
        records.getObject().set(GUARANTEE, r.id(), values, "last step taken back");
    }
}
