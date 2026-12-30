package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.PurchaseAccounts;
import com.modulyard.accounting.Settlements;
import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What an asset is worth: its purchase or opening value, depreciation, and its end. Every change is one line here and one entry in the books. */
@Component
class Values {

    static final String SEE = "assets.money.see", POST = "assets.money.post";
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final List<String> METHODS = List.of("NONE", "STRAIGHT", "DECLINING", "UNITS");

    /** How it loses value. Whatever is left empty comes from the category. */
    record Terms(String method, BigDecimal residual, LocalDate depreciateFrom, String startRule, Integer lifeMonths, BigDecimal ratePercent, UUID meterId, BigDecimal lifeUnits) {}
    /** @param building it is not in use yet, so it loses no value and more costs may come; @param from BILL or OPENING; @param againstId the account an opening value was in until now; @param depreciated before, for an opening value */
    record Start(boolean building, String from, UUID billLineId, BigDecimal cost, BigDecimal depreciated, UUID againstId, LocalDate date, Terms terms) {}
    /**
     * A change after the first value.
     * @param kind IMPROVEMENT, LOSS, REVALUED or READY; @param amount what is added, or for a loss and a new value what it is worth now; @param terms only what changes
     */
    record Adjust(String kind, LocalDate date, BigDecimal amount, UUID billLineId, UUID againstId, String reason, Terms terms) {}
    /** @param accountId where the money went; empty when the buyer still owes it */
    record Leave(String kind, LocalDate date, BigDecimal amount, UUID accountId, UUID buyerId, String reason) {}

    record Change(UUID id, String kind, LocalDate date, BigDecimal cost, BigDecimal depreciation, BigDecimal bookValue, String about, UUID entryId, String entry, UUID billId, LocalDate undoneOn, String undoEntry, UUID undoEntryId, String person) {}
    record Planned(LocalDate month, BigDecimal amount, BigDecimal bookValue) {}
    record View(BigDecimal cost, BigDecimal depreciated, BigDecimal residual, BigDecimal bookValue, Terms terms, boolean started, List<Change> changes, List<Planned> plan, String note, boolean canPost, String canUndo, boolean building, BigDecimal surplus) {}
    record BillLine(UUID id, String bill, LocalDate date, UUID supplierId, String supplier, String description, BigDecimal left) {}
    /** @param problem why some or all could not be posted, or null */
    record Run(int posted, BigDecimal amount, String problem) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Settings settings;
    private final Holding holding;
    private final ItemLookup items;
    private final ItemAccounts itemAccounts;
    private final ObjectProvider<PurchaseAccounts> purchaseAccounts;
    private final Totals totals;
    private final Numbers numbers;
    private final Company.Current companies;

    Values(DSLContext db, ObjectProvider<Records> records, Ledger ledger, ObjectProvider<Settlements> settlements, Settings settings, Holding holding, ItemLookup items, ItemAccounts itemAccounts, ObjectProvider<PurchaseAccounts> purchaseAccounts, Totals totals, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.settings = settings;
        this.holding = holding;
        this.items = items;
        this.itemAccounts = itemAccounts;
        this.purchaseAccounts = purchaseAccounts;
        this.totals = totals;
        this.numbers = numbers;
        this.companies = companies;
    }

    private int decimals() { return Company.decimals(companies.get().currencyCode()); }

    private BigDecimal amount(BigDecimal amount, String field, boolean aboveZero) {
        if (amount == null || amount.signum() < 0 || (aboveZero && amount.signum() == 0)) throw Problem.invalidField(field, aboveZero ? "Enter an amount above zero." : "Enter zero or more.");
        if (amount.stripTrailingZeros().scale() > decimals()) throw Problem.invalidField(field, "This has too many decimals.");
        return amount;
    }

    private static void live(Rec asset) {
        if (asset.is("state", "DISPOSED")) throw Problem.conflict("This asset was sold or disposed. Its value cannot change any more.");
        if (asset.archived()) throw Problem.conflict("Restore this asset first.");
    }

    private void insert(Rec asset, String kind, LocalDate date, YearMonth month, BigDecimal cost, BigDecimal depreciation, String about, UUID billLine, UUID bill, UUID entry) {
        db.execute("""
                INSERT INTO assets.value_change (company_id, asset_id, kind, date, month, cost, depreciation, about, bill_line_id, bill_id, entry_id, created_by, created_at)
                VALUES (?::uuid, ?::uuid, ?, ?::date, ?::date, ?, ?, ?, ?::uuid, ?::uuid, ?::uuid, ?::uuid, clock_timestamp())""",
                Actor.current().requireCompany(), asset.id(), kind, date, month == null ? null : month.atDay(1), cost, depreciation, about, billLine, bill, entry, Actor.current().userId());
    }

    private UUID post(Rec asset, LocalDate date, String journal, String about, Map<UUID, BigDecimal> amounts, UUID contact) {
        var receivable = contact == null ? null : ledger.account("RECEIVABLE");
        var lines = amounts.entrySet().stream().filter(e -> e.getValue().signum() != 0).map(e -> {
            var line = Ledger.Line.of(e.getKey(), e.getValue());
            return e.getKey().equals(receivable) ? line.contact(contact, date) : line;
        }).toList();
        if (lines.isEmpty()) return null;
        return ledger.post(new Ledger.Posting(date, journal, about + ", " + asset.text("number") + " " + asset.text("name"), new Ledger.Source(ASSET, asset.id(), asset.text("number")), lines, List.of()));
    }

    // ---- the first value

    private record Source(UUID line, UUID bill, UUID entry, String number, LocalDate date, UUID account, BigDecimal left) {}

    private static final String LINKED = "(SELECT coalesce(sum(v.cost), 0) FROM assets.value_change v WHERE v.bill_line_id = l.id AND v.undone_on IS NULL AND v.kind IN ('PURCHASE', 'IMPROVEMENT'))";

    /** Locks the line, so two assets cannot take the same money. */
    private Source source(UUID id) {
        var r = id == null ? null : db.fetchOne("SELECT l.id, b.id, b.entry_id, b.number, b.date, l.account_id, l.item_id, l.quantity, l.amount, l.tax, l.tax_group_id, b.tax_included FROM accounting.bill_line l JOIN accounting.bill b ON b.id = l.parent_id WHERE l.id = ?::uuid AND b.kind = 'NORMAL' AND b.state IN ('OPEN', 'PAID') FOR UPDATE OF l", id);
        if (r == null) throw Problem.invalidField("billLineId", "Choose a line of a posted bill.");
        var used = db.fetchSingle("SELECT " + LINKED + " FROM accounting.bill_line l WHERE l.id = ?::uuid", id).get(0, BigDecimal.class);
        return new Source(id, r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, LocalDate.class), account(r.get(5, UUID.class), r.get(6, UUID.class)), cost(r, 7).subtract(used));
    }

    /** What a bill line cost us in the books. @param at where quantity, amount, tax, tax group and "with tax" start */
    private BigDecimal cost(org.jooq.Record r, int at) {
        var line = new HashMap<String, Object>();
        line.put("quantity", BigDecimal.ONE);
        line.put("amount", r.get(at + 1, BigDecimal.class));
        line.put("tax", holding.zero(r.get(at + 2, BigDecimal.class)));
        line.put("taxGroupId", r.get(at + 3, UUID.class));
        return totals.unitCost(line, r.get(at + 4, Boolean.class)).setScale(decimals(), RoundingMode.HALF_UP);
    }

    /** Where the bill put the cost of this line. */
    private UUID account(UUID own, UUID item) {
        if (own != null) return own;
        if (item != null) {
            var info = items.get(item);
            var chosen = itemAccounts.chosen(info, false);
            if (chosen.isPresent()) return chosen.get();
            for (var chooser : purchaseAccounts) if (chooser.accountFor(info).isPresent()) return chooser.accountFor(info).get();
        }
        return ledger.account("PURCHASES");
    }

    List<BillLine> billLines(String search) {
        var text = "%" + (search == null ? "" : search.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        return db.fetch("SELECT l.id, b.number, b.date, c.id, c.name, coalesce(l.description, i.name), " + LINKED + ", l.quantity, l.amount, l.tax, l.tax_group_id, b.tax_included FROM accounting.bill_line l JOIN accounting.bill b ON b.id = l.parent_id JOIN contacts.contact c ON c.id = b.contact_id LEFT JOIN catalogue.item i ON i.id = l.item_id"
                        + " WHERE b.kind = 'NORMAL' AND b.state IN ('OPEN', 'PAID') AND b.archived_at IS NULL AND l.amount > 0 AND (b.number ILIKE ? OR c.name ILIKE ? OR l.description ILIKE ? OR i.name ILIKE ?) ORDER BY b.date DESC, b.id DESC, l.position LIMIT 60", text, text, text, text)
                .map(r -> new BillLine(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, String.class), cost(r, 7).subtract(r.get(6, BigDecimal.class))))
                .stream().filter(l -> l.left().signum() > 0).toList();
    }

    /** @param asset locked */
    void start(Rec asset, Start s) {
        live(asset);
        if (asset.get("valueFrom") != null) throw Problem.conflict("This asset has a value already. Undo it first when it is wrong.");
        if (s.date() != null && s.date().isAfter(companies.get().today())) throw Problem.invalidField("date", "Choose today or earlier.");
        var accounts = settings.accounts(asset.link("categoryId"));
        if (s.building()) accounts = new Settings.Accounts(settings.building(), accounts.depreciation(), accounts.expense());
        boolean bill = "BILL".equals(s.from());
        if (!bill && !"OPENING".equals(s.from())) throw Problem.invalidField("from", "Choose a bill or an opening value.");
        var line = bill ? source(s.billLineId()) : null;
        if (bill && line.left().signum() <= 0) throw Problem.invalidField("billLineId", "All of this line belongs to other assets already.");
        var cost = amount(bill && s.cost() == null ? line.left() : s.cost(), "cost", true);
        if (bill && cost.compareTo(line.left()) > 0) throw Problem.invalidField("cost", "Only " + companies.get().money(line.left()) + " of this line is left.");
        var before = bill || s.depreciated() == null ? BigDecimal.ZERO : amount(s.depreciated(), "depreciated", false);
        if (s.building() && before.signum() > 0) throw Problem.invalidField("depreciated", "Something that is still being built has lost nothing yet.");
        if (before.compareTo(cost) > 0) throw Problem.invalidField("depreciated", "This cannot be more than the price.");
        var date = s.date() != null ? s.date() : bill ? line.date() : companies.get().today();
        if (bill && date.isBefore(line.date())) throw Problem.invalidField("date", "This is before the bill.");
        if (!bill && (s.againstId() == null || settings.kind(s.againstId()) == null)) throw Problem.invalidField("againstId", "Choose the account this value was in until now.");
        if (!bill && List.of("RECEIVABLE", "PAYABLE").contains(settings.kind(s.againstId()))) throw Problem.invalidField("againstId", "Choose an account without customers or suppliers.");
        var values = terms(asset, s.building() ? new Terms("NONE", BigDecimal.ZERO, null, null, null, null, null, null) : s.terms(), cost, before, date);
        values.put("building", s.building());

        var amounts = new LinkedHashMap<UUID, BigDecimal>();
        amounts.put(accounts.asset(), cost);
        amounts.merge(accounts.depreciation(), before.negate(), BigDecimal::add);
        amounts.merge(bill ? line.account() : s.againstId(), before.subtract(cost), BigDecimal::add);
        var about = bill ? "Bought with " + line.number() : before.signum() > 0 ? "Opening value, with " + companies.get().money(before) + " depreciated before" : "Opening value";
        var entry = post(asset, date, bill ? "GENERAL" : "OPENING", about, amounts, null);
        // The bill itself posted to this account already, so there is nothing to move.
        insert(asset, bill ? "PURCHASE" : "OPENING", date, null, cost, before, about, bill ? line.line() : null, bill ? line.bill() : null, entry != null || !bill ? entry : line.entry());

        values.putAll(Map.of("valueFrom", s.from(), "valuedOn", date, "cost", cost, "depreciated", before, "bookValue", cost.subtract(before), "assetAccountId", accounts.asset(), "depreciationAccountId", accounts.depreciation(), "expenseAccountId", accounts.expense()));
        if (bill) {
            if (asset.get("boughtOn") == null) values.put("boughtOn", line.date());
            if (asset.get("supplierId") == null) values.put("supplierId", db.fetchSingle("SELECT contact_id FROM accounting.bill WHERE id = ?::uuid", line.bill()).get(0, UUID.class));
        }
        records.getObject().set(ASSET, asset.id(), values, "value recorded");
    }

    /** Changes how it loses value. Only while nothing was depreciated, because the months build on each other. */
    void change(Rec asset, Terms t) {
        live(asset);
        if (asset.get("valueFrom") == null) throw Problem.conflict("Record the value of this asset first.");
        if (asset.yes("building")) throw Problem.conflict("Say that it is ready for use first.");
        if (asset.get("planValue") != null) throw Problem.conflict("Its value was changed since. Undo that first, or change its value again.");
        if (last(asset.id()) != null) throw Problem.conflict("Depreciation is posted already. Undo it month by month first, newest first.");
        records.getObject().set(ASSET, asset.id(), terms(asset, t, asset.number("cost"), asset.number("depreciated"), asset.date("valuedOn")), "depreciation changed");
    }

    private Map<String, Object> terms(Rec asset, Terms given, BigDecimal cost, BigDecimal before, LocalDate valued) {
        var t = given == null ? new Terms(null, null, null, null, null, null, null, null) : given;
        var c = db.fetchSingle("SELECT method, life_months, rate_percent, residual_percent, start_rule FROM assets.category WHERE id = ?::uuid", asset.link("categoryId"));
        var method = t.method() != null ? t.method() : c.get(0, String.class);
        if (!METHODS.contains(method)) throw Problem.invalidField("method", "Choose one from the list.");
        var life = t.lifeMonths() != null ? t.lifeMonths() : c.get(1, Integer.class);
        var rate = t.ratePercent() != null ? t.ratePercent() : c.get(2, BigDecimal.class);
        var rule = t.startRule() != null ? t.startRule() : c.get(4, String.class);
        if (!List.of("MONTH", "DAYS").contains(rule)) throw Problem.invalidField("startRule", "Choose one from the list.");
        var residual = amount(t.residual() != null ? t.residual() : cost.multiply(c.get(3, BigDecimal.class)).divide(BigDecimal.valueOf(100), decimals(), RoundingMode.HALF_UP).min(cost.subtract(before)), "residual", false);
        if (residual.compareTo(cost.subtract(before)) > 0) throw Problem.invalidField("residual", "This is more than the asset is worth now.");
        var from = t.depreciateFrom() != null ? t.depreciateFrom() : valued;
        if (YearMonth.from(from).isBefore(YearMonth.from(valued))) throw Problem.invalidField("depreciateFrom", "This is before the month of its value, " + valued.format(MONTH) + ".");
        boolean byTime = List.of("STRAIGHT", "DECLINING").contains(method);
        if (byTime && (life == null || life < 1 || life > 1200)) throw Problem.invalidField("lifeMonths", "Enter between 1 and 1200 months.");
        if (method.equals("DECLINING") && (rate == null || rate.signum() <= 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0)) throw Problem.invalidField("ratePercent", "Enter a yearly percentage above 0 and at most 100.");
        if (method.equals("UNITS")) {
            if (t.lifeUnits() == null || t.lifeUnits().signum() <= 0) throw Problem.invalidField("lifeUnits", "Enter how much it can be used in all, such as 200000 km.");
            if (t.meterId() == null || db.fetchOne("SELECT 1 FROM assets.meter WHERE id = ?::uuid AND asset_id = ?::uuid AND archived_at IS NULL LIMIT 1", t.meterId(), asset.id()) == null) throw Problem.invalidField("meterId", "Choose a meter of this asset. Add one first when there is none.");
            if (total(t.meterId(), from) == null) throw Problem.invalidField("meterId", "Record what the meter showed on or before " + companies.get().date(from) + " first.");
        }
        var values = new HashMap<String, Object>();
        values.put("method", method);
        values.put("residual", residual);
        values.put("startRule", rule);
        values.put("depreciateFrom", method.equals("NONE") ? null : from);
        values.put("lifeMonths", byTime ? life : null);
        values.put("ratePercent", method.equals("DECLINING") ? rate : null);
        values.put("meterId", method.equals("UNITS") ? t.meterId() : null);
        values.put("lifeUnits", method.equals("UNITS") ? t.lifeUnits() : null);
        return values;
    }

    // ---- depreciation

    /** The meter's total use at the end of a day, or null when nothing was read until then. */
    private BigDecimal total(UUID meter, LocalDate day) {
        var row = db.fetchOne("SELECT total FROM assets.meter_reading WHERE meter_id = ?::uuid AND read_on <= ?::date ORDER BY read_on DESC, created_at DESC, id DESC LIMIT 1", meter, day);
        return row == null ? null : row.get(0, BigDecimal.class);
    }

    private YearMonth last(UUID asset) {
        var row = db.fetchSingle("SELECT max(month) FROM assets.value_change WHERE asset_id = ?::uuid AND undone_on IS NULL", asset).get(0, LocalDate.class);
        return row == null ? null : YearMonth.from(row);
    }

    /** What was depreciated before we started, which only an opening value has. */
    private BigDecimal before(UUID asset) { return db.fetchSingle("SELECT coalesce(sum(depreciation), 0) FROM assets.value_change WHERE asset_id = ?::uuid AND kind = 'OPENING' AND undone_on IS NULL", asset).get(0, BigDecimal.class); }

    /** What its plan spreads, before the value at the end is taken off. */
    private BigDecimal base(Rec a) { return a.get("planValue") != null ? a.number("planValue") : a.number("cost").subtract(before(a.id())); }

    /** What the meter showed when its plan began. A plan that started anew begins with the end of the month before. */
    private BigDecimal first(Rec a) {
        var from = a.date("depreciateFrom");
        var earlier = a.get("planValue") != null && from.getDayOfMonth() == 1 ? total(a.link("meterId"), from.minusDays(1)) : null;
        return earlier != null ? earlier : total(a.link("meterId"), from);
    }

    /** All months of an asset that loses value with time, whether posted or not. */
    List<Depreciation.Entry> schedule(Rec a) {
        if (!List.of("STRAIGHT", "DECLINING").contains(String.valueOf(a.get("method")))) return List.of();
        return Depreciation.schedule(new Depreciation.Plan(a.text("method"), base(a), a.number("residual"), a.date("depreciateFrom"), a.is("startRule", "DAYS"), (Integer) a.get("lifeMonths"), a.number("ratePercent"), decimals()));
    }

    /** The months that are still to post, up to and including this one. */
    private List<Planned> due(Rec a, YearMonth until) {
        var found = new ArrayList<Planned>();
        if (a.get("valueFrom") == null || a.is("method", "NONE") || a.is("state", "DISPOSED")) return found;
        var from = last(a.id()) == null ? YearMonth.from(a.date("depreciateFrom")) : last(a.id()).plusMonths(1);
        if (from.isBefore(YearMonth.from(a.date("depreciateFrom")))) from = YearMonth.from(a.date("depreciateFrom"));
        var book = a.number("bookValue");
        var rest = book.subtract(a.number("residual"));
        if (a.is("method", "UNITS")) {
            var first = first(a);
            var all = base(a).subtract(a.number("residual"));
            for (var m = from; !m.isAfter(until) && rest.signum() > 0; m = m.plusMonths(1)) {
                var target = Depreciation.byUse(all, total(a.link("meterId"), m.atEndOfMonth()).subtract(first), a.number("lifeUnits"), decimals());
                var amount = target.subtract(all.subtract(rest)).max(BigDecimal.ZERO);
                rest = rest.subtract(amount);
                book = book.subtract(amount);
                found.add(new Planned(m.atDay(1), amount, book));
            }
            return found;
        }
        var schedule = schedule(a);
        for (int i = 0; i < schedule.size() && rest.signum() > 0; i++) {
            var e = schedule.get(i);
            if (e.month().isBefore(from) || e.month().isAfter(until)) continue;
            var amount = i == schedule.size() - 1 ? rest : e.amount().min(rest);
            rest = rest.subtract(amount);
            book = book.subtract(amount);
            found.add(new Planned(e.month().atDay(1), amount, book));
        }
        return found;
    }

    /** @param day of the entry: the last of the month, unless the asset left or that month is closed */
    private void depreciate(Rec a, Planned p, LocalDate day, String about) {
        var amounts = new LinkedHashMap<UUID, BigDecimal>();
        amounts.put(a.link("expenseAccountId"), p.amount());
        amounts.merge(a.link("depreciationAccountId"), p.amount().negate(), BigDecimal::add);
        insert(a, "DEPRECIATION", day, YearMonth.from(p.month()), BigDecimal.ZERO, p.amount(), p.amount().signum() == 0 ? about + ", no use recorded" : about, null, null, post(a, day, "GENERAL", about, amounts, null));
    }

    private static String about(LocalDate month) { return "Depreciation of " + month.format(MONTH); }

    /** Posts these months and gives the asset as it is then. */
    private Rec depreciate(Rec a, List<Planned> months, LocalDate postOn, LocalDate closed) {
        if (months.isEmpty()) return a;
        for (var p : months) {
            var end = YearMonth.from(p.month()).atEndOfMonth();
            depreciate(a, p, closed != null && !end.isAfter(closed) ? postOn : end, about(p.month()));
        }
        var sum = months.stream().map(Planned::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        records.getObject().set(ASSET, a.id(), Map.of("depreciated", a.number("depreciated").add(sum), "bookValue", a.number("bookValue").subtract(sum)), months.size() == 1 ? "depreciation of " + months.getFirst().month().format(MONTH) + " posted" : "depreciation of " + months.size() + " months posted");
        return records.getObject().lock(ASSET, a.id());
    }

    /** Assets with a month to post, locked from the first to the last, so two runs never wait for each other. */
    private Map<Rec, List<Planned>> open(YearMonth until) {
        var found = new LinkedHashMap<Rec, List<Planned>>();
        for (var id : db.fetch("SELECT id FROM assets.asset WHERE method IN ('STRAIGHT', 'DECLINING', 'UNITS') AND state <> 'DISPOSED' AND book_value > residual AND archived_at IS NULL ORDER BY id FOR UPDATE").getValues(0, UUID.class)) {
            var asset = records.getObject().lock(ASSET, id);
            var months = due(asset, until);
            if (!months.isEmpty()) found.put(asset, months);
        }
        return found;
    }

    private String closedText(LocalDate closed, YearMonth first) {
        return "The books are closed until " + companies.get().date(closed) + ", so the depreciation of " + first.format(MONTH) + " cannot be posted there. Open that month again, or choose a later day to post it on.";
    }

    private YearMonth first(Map<Rec, List<Planned>> open) { return open.values().stream().map(l -> YearMonth.from(l.getFirst().month())).min(YearMonth::compareTo).orElse(null); }

    Run preview(YearMonth until) {
        if (!settings.booksReady()) return new Run(0, BigDecimal.ZERO, "Accounting is not set up yet. Open Accounting settings and choose a chart of accounts.");
        var open = open(until);
        var first = first(open);
        var closed = settings.closedUntil();
        return new Run(open.values().stream().mapToInt(List::size).sum(), open.values().stream().flatMap(List::stream).map(Planned::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                first != null && closed != null && !first.atEndOfMonth().isAfter(closed) ? closedText(closed, first) : null);
    }

    /**
     * Posts every month that has ended. All of it or nothing, and never a month twice.
     * @param postOn a day for months that are closed, or null to stop at them
     */
    Run run(YearMonth until, LocalDate postOn) {
        var today = companies.get().today();
        if (!until.isBefore(YearMonth.from(today))) throw Problem.invalidField("month", "That month has not ended yet.");
        if (postOn != null && postOn.isAfter(today)) throw Problem.invalidField("postOn", "Choose today or earlier.");
        if (!settings.booksReady()) return new Run(0, BigDecimal.ZERO, "Accounting is not set up yet. Open Accounting settings and choose a chart of accounts.");
        var open = open(until);
        if (open.isEmpty()) return new Run(0, BigDecimal.ZERO, null);
        // Read after the locks. Closing the month right now waits for us, or we for it, when the first entry is posted.
        var closed = settings.closedUntil();
        var first = first(open);
        if (closed != null && !first.atEndOfMonth().isAfter(closed)) {
            if (postOn == null) return new Run(0, BigDecimal.ZERO, closedText(closed, first));
            if (!postOn.isAfter(closed)) throw Problem.invalidField("postOn", "The books are closed until " + companies.get().date(closed) + ". Choose a later day.");
        }
        int count = 0;
        var sum = BigDecimal.ZERO;
        for (var e : open.entrySet()) {
            depreciate(e.getKey(), e.getValue(), postOn, closed);
            count += e.getValue().size();
            for (var p : e.getValue()) sum = sum.add(p.amount());
        }
        return new Run(count, sum, null);
    }

    // ---- changes after the first value

    private static final List<String> BY_HAND = List.of("IMPROVEMENT", "LOSS", "REVALUED", "READY");
    private static final List<String> TERMS = List.of("residual", "method", "startRule", "depreciateFrom", "lifeMonths", "ratePercent", "meterId", "lifeUnits", "planValue", "building", "assetAccountId");

    /** What is left in equity from higher values, and what losses cost the profit until now. */
    private BigDecimal so(UUID asset, String what) { return db.fetchSingle("SELECT coalesce(sum(" + what + "), 0) FROM assets.value_change WHERE asset_id = ?::uuid AND undone_on IS NULL", asset).get(0, BigDecimal.class); }

    /**
     * Improves, writes down, gives a new value, or says that something under construction is ready. The plan starts anew with the month of the change.
     * A higher value goes to equity, unless it makes good an earlier loss; a lower one first uses what is in equity. That is how IAS 16 and IAS 36 have it.
     * @param asset locked
     */
    void adjust(Rec asset, Adjust c) {
        live(asset);
        if (asset.get("valueFrom") == null) throw Problem.conflict("Record the value of this asset first.");
        if (c.kind() == null || !BY_HAND.contains(c.kind())) throw Problem.invalidField("kind", "Say what changed.");
        boolean building = asset.yes("building"), ready = c.kind().equals("READY"), added = c.kind().equals("IMPROVEMENT");
        if (ready && !building) throw Problem.conflict("This asset is in use already.");
        if (building && c.kind().equals("REVALUED")) throw Problem.conflict("Say that it is ready for use first.");
        var today = companies.get().today();
        var date = c.date() == null ? today : c.date();
        if (date.isAfter(today)) throw Problem.invalidField("date", "Choose today or earlier.");
        var newest = db.fetchSingle("SELECT max(date) FROM assets.value_change WHERE asset_id = ?::uuid AND undone_on IS NULL AND kind <> 'DEPRECIATION'", asset.id()).get(0, LocalDate.class);
        if (date.isBefore(newest)) throw Problem.invalidField("date", "Its value changed on " + companies.get().date(newest) + ". Choose that day or a later one.");
        var month = YearMonth.from(date);
        var last = last(asset.id());
        if (last != null && !last.isBefore(month)) throw Problem.invalidField("date", "Depreciation is posted until " + last.format(MONTH) + " already. Choose a later month, or undo it first.");

        var open = due(asset, month.minusMonths(1));
        var closed = settings.closedUntil();
        if (!open.isEmpty() && closed != null && !date.isAfter(closed)) ledger.checkOpen(date);
        asset = depreciate(asset, open, date, closed);

        BigDecimal cost = asset.number("cost"), depreciated = asset.number("depreciated"), book = asset.number("bookValue"), surplus = BigDecimal.ZERO, loss = BigDecimal.ZERO, newCost = cost, newDepreciated = depreciated;
        var amounts = new LinkedHashMap<UUID, BigDecimal>();
        Source line = null;
        String about;
        if (ready) {
            var account = settings.accounts(asset.link("categoryId")).asset();
            amounts.put(account, cost);
            amounts.merge(asset.link("assetAccountId"), cost.negate(), BigDecimal::add);
            about = "Ready for use";
        } else if (added) {
            line = c.billLineId() == null ? null : source(c.billLineId());
            var amount = amount(line != null && c.amount() == null ? line.left() : c.amount(), "amount", true);
            if (line != null && amount.compareTo(line.left()) > 0) throw Problem.invalidField("amount", "Only " + companies.get().money(line.left()) + " of this line is left.");
            if (line != null && date.isBefore(line.date())) throw Problem.invalidField("date", "This is before the bill.");
            var kind = line != null ? null : settings.kind(c.againstId());
            if (line == null && kind == null) throw Problem.invalidField("againstId", "Choose the account this cost is in until now.");
            if (line == null && List.of("RECEIVABLE", "PAYABLE").contains(kind)) throw Problem.invalidField("againstId", "Choose an account without customers or suppliers.");
            newCost = cost.add(amount);
            amounts.put(asset.link("assetAccountId"), amount);
            amounts.merge(line != null ? line.account() : c.againstId(), amount.negate(), BigDecimal::add);
            about = (building ? "Cost added" : "Improved") + (line == null ? "" : " with " + line.number());
        } else {
            var worth = amount(c.amount(), "amount", c.kind().equals("REVALUED"));
            var change = worth.subtract(book);
            if (change.signum() == 0) throw Problem.invalidField("amount", "This is what it is worth in the books already.");
            if (change.signum() > 0 && c.kind().equals("LOSS")) throw Problem.invalidField("amount", "It is worth only " + companies.get().money(book) + " in the books. For a higher value choose a new value.");
            if (c.reason() == null || c.reason().isBlank()) throw Problem.invalidField("reason", "Write down where this value comes from.");
            // Losses are kept above zero and the surplus too, so each has a floor of zero.
            var part = change.signum() > 0 ? change.min(so(asset.id(), "loss")) : change.negate().min(so(asset.id(), "surplus"));
            surplus = change.signum() > 0 ? change.subtract(part) : part.negate();
            loss = change.signum() > 0 ? part.negate() : change.negate().subtract(part);
            if (surplus.signum() != 0) amounts.put(settings.surplus(), surplus.negate());
            if (loss.signum() != 0) amounts.put(settings.losses(), loss);
            if (c.kind().equals("LOSS")) {
                newDepreciated = depreciated.subtract(change);
                amounts.merge(asset.link("depreciationAccountId"), change, BigDecimal::add);
                about = "Lost value";
            } else {
                newCost = worth;
                newDepreciated = BigDecimal.ZERO;
                amounts.merge(asset.link("depreciationAccountId"), depreciated, BigDecimal::add);
                amounts.merge(asset.link("assetAccountId"), worth.subtract(cost), BigDecimal::add);
                about = "New value of " + companies.get().money(worth);
            }
        }
        if (c.reason() != null && c.reason().length() > 200) throw Problem.invalidField("reason", "Use at most 200 characters.");
        if (c.reason() != null && !c.reason().isBlank()) about += ": " + c.reason().strip();

        var after = newCost.subtract(newDepreciated);
        var values = ready ? terms(asset, c.terms(), newCost, newDepreciated, date) : building || asset.is("method", "NONE") ? new HashMap<String, Object>(Map.of("residual", asset.number("residual").min(after))) : anew(asset, c.terms(), month, after);
        if (ready) values.putAll(Map.of("building", false, "assetAccountId", settings.accounts(asset.link("categoryId")).asset()));
        if (ready || (!building && !asset.is("method", "NONE"))) values.put("planValue", after);
        var entry = post(asset, date, "GENERAL", about, amounts, null);
        insert(asset, c.kind(), date, null, newCost.subtract(cost), newDepreciated.subtract(depreciated), about, line == null ? null : line.line(), line == null ? null : line.bill(), entry != null || line == null ? entry : line.entry());
        db.execute("UPDATE assets.value_change SET surplus = ?, loss = ?, before = (SELECT to_jsonb(a) FROM assets.asset a WHERE a.id = asset_id) WHERE id = (SELECT id FROM assets.value_change WHERE asset_id = ?::uuid ORDER BY created_at DESC, id DESC LIMIT 1)", surplus, loss, asset.id());
        values.putAll(Map.of("cost", newCost, "depreciated", newDepreciated, "bookValue", after));
        records.getObject().set(ASSET, asset.id(), values, about.length() > 100 ? about.substring(0, 100) : about);
    }

    /** The same way of losing value, for what it is worth now and the time or use that is left. */
    private Map<String, Object> anew(Rec a, Terms given, YearMonth month, BigDecimal worth) {
        var residual = given == null || given.residual() == null ? a.number("residual").min(worth) : amount(given.residual(), "residual", false);
        if (residual.compareTo(worth) > 0) throw Problem.invalidField("residual", "This is more than the asset is worth now.");
        var values = new HashMap<String, Object>(Map.of("residual", residual));
        boolean later = month.isAfter(YearMonth.from(a.date("depreciateFrom")));
        if (later) values.put("depreciateFrom", month.atDay(1));
        if (a.is("method", "UNITS")) {
            var left = given != null && given.lifeUnits() != null ? given.lifeUnits() : later ? a.number("lifeUnits").subtract(total(a.link("meterId"), month.atDay(1).minusDays(1)).subtract(first(a))) : a.number("lifeUnits");
            if (left.signum() <= 0) throw Problem.invalidField("lifeUnits", "Its planned use is over. Enter how much it can still be used.");
            values.put("lifeUnits", left);
            return values;
        }
        var left = given != null && given.lifeMonths() != null ? given.lifeMonths() : later ? (int) schedule(a).stream().filter(e -> !e.month().isBefore(month)).count() : (Integer) a.get("lifeMonths");
        if (left < 1 && worth.compareTo(residual) > 0) throw Problem.invalidField("lifeMonths", "Its planned life is over. Enter how many more months it will be used.");
        if (left > 1200) throw Problem.invalidField("lifeMonths", "Enter between 1 and 1200 months.");
        values.put("lifeMonths", Math.max(1, left));
        return values;
    }

    // ---- the end

    /** Sells, scraps or writes off. @param asset locked */
    UUID leave(Rec asset, Leave l) {
        if (asset.is("state", "DISPOSED")) throw Problem.conflict("This asset was sold or disposed already.");
        live(asset);
        var today = companies.get().today();
        var date = l.date() == null ? today : l.date();
        if (l.kind() == null || !List.of("SOLD", "SCRAPPED", "LOST", "GIVEN_AWAY").contains(l.kind())) throw Problem.invalidField("kind", "Say what happened to it.");
        if (date.isAfter(today)) throw Problem.invalidField("date", "Choose today or earlier.");
        if (asset.get("valuedOn") != null && date.isBefore(asset.date("valuedOn"))) throw Problem.invalidField("date", "This is before the day its value was recorded.");
        var amount = l.amount() == null ? BigDecimal.ZERO : amount(l.amount(), "amount", false);
        if (l.kind().equals("SOLD") && amount.signum() == 0) throw Problem.invalidField("amount", "Enter what you got for it.");
        UUID money = null;
        if (amount.signum() > 0) {
            if (l.accountId() == null && l.buyerId() == null) throw Problem.invalidField("accountId", "Choose where the money went, or the buyer who still owes it.");
            money = l.accountId() == null ? ledger.account("RECEIVABLE") : l.accountId();
            if (settings.kind(money) == null) throw Problem.invalidField("accountId", "Choose one from the list.");
            if (l.accountId() != null && List.of("RECEIVABLE", "PAYABLE").contains(settings.kind(money))) throw Problem.invalidField("accountId", "Leave this empty when the buyer still owes the money.");
        }
        if (l.buyerId() != null && db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid LIMIT 1", l.buyerId()) == null) throw Problem.invalidField("buyerId", "Choose one from the list.");
        var parts = db.fetch("SELECT number FROM assets.asset WHERE parent_id = ?::uuid AND state <> 'DISPOSED' AND archived_at IS NULL ORDER BY number", asset.id()).getValues(0, String.class);
        if (!parts.isEmpty()) throw Problem.conflict("Other assets are part of this one: " + String.join(", ", parts) + ". Take them off or dispose of them first.");
        var orders = db.fetch("SELECT number FROM assets.work_order WHERE asset_id = ?::uuid AND state IN ('OPEN', 'STARTED') AND archived_at IS NULL ORDER BY number", asset.id()).getValues(0, String.class);
        if (!orders.isEmpty()) throw Problem.conflict("There is still work open on this asset: " + String.join(", ", orders) + ". Finish or cancel it first.");

        var month = YearMonth.from(date);
        var last = last(asset.id());
        if (last != null && !last.isBefore(month)) throw Problem.invalidField("date", "Depreciation is posted until " + last.format(MONTH) + " already. Choose a later month, or undo it first.");
        var before = due(asset, month.minusMonths(1));
        var closed = settings.closedUntil();
        if (!before.isEmpty() && closed != null && !YearMonth.from(before.getFirst().month()).atEndOfMonth().isAfter(closed) && !date.isAfter(closed)) ledger.checkOpen(date);
        asset = depreciate(asset, before, date, closed);
        if (asset.is("startRule", "DAYS") || asset.is("method", "UNITS")) {
            var now = due(asset, month);
            if (!now.isEmpty()) {
                var p = now.getLast();
                var part = asset.is("method", "UNITS") ? p.amount() : Depreciation.until(p.amount(), asset.date("depreciateFrom"), date, decimals());
                if (part.signum() > 0) {
                    depreciate(asset, new Planned(p.month(), part, null), date, about(p.month()) + " until it left");
                    records.getObject().set(ASSET, asset.id(), Map.of("depreciated", asset.number("depreciated").add(part), "bookValue", asset.number("bookValue").subtract(part)), "depreciation until it left posted");
                    asset = records.getObject().lock(ASSET, asset.id());
                }
            }
        }

        BigDecimal cost = asset.number("cost"), depreciated = asset.number("depreciated"), book = asset.number("bookValue"), gain = amount.subtract(book);
        var words = switch (l.kind()) { case "SOLD" -> "Sold"; case "SCRAPPED" -> "Scrapped"; case "LOST" -> "Lost or stolen"; default -> "Given away"; };
        UUID entry = null;
        // It never went through profit, so it stays in equity.
        var surplus = so(asset.id(), "surplus");
        if (cost.signum() > 0 || amount.signum() > 0) {
            var amounts = new LinkedHashMap<UUID, BigDecimal>();
            if (cost.signum() > 0) {
                amounts.put(asset.link("depreciationAccountId"), depreciated);
                amounts.merge(asset.link("assetAccountId"), cost.negate(), BigDecimal::add);
            }
            if (money != null) amounts.merge(money, amount, BigDecimal::add);
            amounts.merge(settings.gains(), gain.negate(), BigDecimal::add);
            if (surplus.signum() > 0) {
                amounts.merge(settings.surplus(), surplus, BigDecimal::add);
                amounts.merge(settings.realised(), surplus.negate(), BigDecimal::add);
            }
            entry = post(asset, date, "GENERAL", words, amounts, money != null && l.accountId() == null ? l.buyerId() : null);
        }
        if (cost.signum() > 0) insert(asset, "DISPOSAL", date, null, cost.negate(), depreciated.negate(), words + (amount.signum() > 0 ? " for " + companies.get().money(amount) : ""), null, null, entry);
        if (surplus.signum() > 0) db.execute("UPDATE assets.value_change SET surplus = ? WHERE asset_id = ?::uuid AND kind = 'DISPOSAL' AND undone_on IS NULL", surplus.negate(), asset.id());
        holding.left(asset.id());
        var values = new HashMap<String, Object>();
        for (var name : List.of("holderId", "holderContactId", "placeId", "parentId", "missingSince")) values.put(name, null);
        values.putAll(Map.of("state", "DISPOSED", "cost", BigDecimal.ZERO, "depreciated", BigDecimal.ZERO, "bookValue", BigDecimal.ZERO, "residual", BigDecimal.ZERO));
        records.getObject().set(ASSET, asset.id(), values, words.toLowerCase(Locale.ROOT));

        var made = new HashMap<String, Object>(Map.of("assetId", asset.id(), "kind", l.kind(), "date", date, "amount", amount, "bookValue", book, "gain", gain, "residual", holding.zero(asset.number("residual"))));
        made.put("number", numbers.next("DSP", date));
        made.put("buyerId", l.buyerId());
        made.put("accountId", l.accountId());
        made.put("entryId", entry);
        made.put("reason", l.reason());
        return Actor.withModuleRights(() -> records.getObject().make(DISPOSAL, made));
    }

    /** Takes back a disposal that was a mistake. */
    void undoDisposal(Rec disposal) {
        // The asset first, like everyone else. The disposal is locked too, but nobody holds an asset and waits for its disposal.
        var asset = records.getObject().lock(ASSET, disposal.link("assetId"));
        if (!asset.is("state", "DISPOSED")) throw Problem.conflict("This is no longer possible. Reload to see what changed.");
        BigDecimal cost = BigDecimal.ZERO, depreciated = BigDecimal.ZERO;
        var line = db.fetchOne("SELECT id, cost, depreciation FROM assets.value_change WHERE asset_id = ?::uuid AND kind = 'DISPOSAL' AND undone_on IS NULL LIMIT 1", asset.id());
        var opposite = disposal.get("entryId") == null ? null : ledger.reverse(disposal.link("entryId"), companies.get().today(), settlements.getObject());
        if (line != null) {
            cost = line.get(1, BigDecimal.class).negate();
            depreciated = line.get(2, BigDecimal.class).negate();
            undone(line.get(0, UUID.class), opposite);
        }
        records.getObject().set(DISPOSAL, disposal.id(), Map.of("state", "UNDONE"), "undone");
        var values = new HashMap<String, Object>(Map.of("state", "FREE", "cost", cost, "depreciated", depreciated, "bookValue", cost.subtract(depreciated), "residual", disposal.number("residual")));
        values.put("placeId", holding.lastPlace(asset.id()));
        records.getObject().set(ASSET, asset.id(), values, "disposal undone");
    }

    private void undone(UUID change, UUID opposite) {
        db.execute("UPDATE assets.value_change SET undone_on = coalesce((SELECT date FROM accounting.entry WHERE id = ?::uuid), ?::date), undo_entry_id = ?::uuid WHERE id = ?::uuid", opposite, companies.get().today(), opposite, change);
    }

    /** Takes back the newest change, so the ones before it stay right. */
    void undo(Rec asset) {
        live(asset);
        var r = db.fetchOne("SELECT id, kind, entry_id, cost, depreciation, about, bill_id FROM assets.value_change WHERE asset_id = ?::uuid AND undone_on IS NULL ORDER BY created_at DESC, id DESC LIMIT 1 FOR UPDATE", asset.id());
        if (r == null) throw Problem.conflict("There is nothing to undo.");
        var entry = r.get(2, UUID.class);
        // Without a move of our own the entry is that of the bill, which stays.
        boolean ours = entry != null && db.fetchOne("SELECT 1 FROM accounting.entry WHERE id = ?::uuid AND source_type = ? LIMIT 1", entry, ASSET) != null;
        undone(r.get(0, UUID.class), ours ? ledger.reverse(entry, companies.get().today(), settlements.getObject()) : null);
        var values = new HashMap<String, Object>();
        if (r.get(1, String.class).equals("DEPRECIATION")) {
            values.put("depreciated", asset.number("depreciated").subtract(r.get(4, BigDecimal.class)));
            values.put("bookValue", asset.number("bookValue").add(r.get(4, BigDecimal.class)));
        } else if (BY_HAND.contains(r.get(1, String.class))) {
            var old = db.fetchSingle("SELECT a.residual, a.method, a.start_rule, a.depreciate_from, a.life_months, a.rate_percent, a.meter_id, a.life_units, a.plan_value, a.building, a.asset_account_id, a.cost, a.depreciated, a.book_value FROM assets.value_change v, jsonb_populate_record(NULL::assets.asset, v.before) a WHERE v.id = ?::uuid", r.get(0, UUID.class));
            for (int i = 0; i < TERMS.size(); i++) values.put(TERMS.get(i), old.get(i));
            values.putAll(Map.of("cost", old.get(11), "depreciated", old.get(12), "bookValue", old.get(13)));
        } else {
            values.put("building", false);
            for (var name : List.of("cost", "depreciated", "bookValue", "residual")) values.put(name, BigDecimal.ZERO);
            for (var name : List.of("valueFrom", "valuedOn", "method", "startRule", "depreciateFrom", "lifeMonths", "ratePercent", "meterId", "lifeUnits", "assetAccountId", "depreciationAccountId", "expenseAccountId", "planValue")) values.put(name, null);
        }
        records.getObject().set(ASSET, asset.id(), values, "undone: " + r.get(5, String.class));
    }

    // ---- looking

    View view(Rec a) {
        var changes = new ArrayList<Change>();
        var book = BigDecimal.ZERO;
        for (var r : db.fetch("""
                SELECT v.id, v.kind, v.date, v.cost, v.depreciation, v.about, v.entry_id, e.number, v.bill_id, v.undone_on, x.number, v.undo_entry_id, u.name FROM assets.value_change v
                  LEFT JOIN accounting.entry e ON e.id = v.entry_id LEFT JOIN accounting.entry x ON x.id = v.undo_entry_id LEFT JOIN platform.app_user u ON u.id = v.created_by
                 WHERE v.asset_id = ?::uuid ORDER BY v.created_at, v.id""", a.id())) {
            if (r.get(9) == null) book = book.add(r.get(3, BigDecimal.class)).subtract(r.get(4, BigDecimal.class));
            changes.add(new Change(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), book, r.get(5, String.class), r.get(6, UUID.class), r.get(7, String.class), r.get(8, UUID.class),
                    r.get(9, LocalDate.class), r.get(10, String.class), r.get(11, UUID.class), r.get(12, String.class)));
        }
        boolean started = a.get("valueFrom") != null, live = !a.archived() && !a.is("state", "DISPOSED"), byUse = a.is("method", "UNITS");
        var plan = !started || !live || byUse ? List.<Planned>of() : due(a, YearMonth.of(9999, 1));
        var c = db.fetchSingle("SELECT method, life_months, rate_percent, start_rule FROM assets.category WHERE id = ?::uuid", a.link("categoryId"));
        var terms = started ? new Terms(a.text("method"), a.number("residual"), a.date("depreciateFrom"), a.text("startRule"), (Integer) a.get("lifeMonths"), a.number("ratePercent"), a.link("meterId"), a.number("lifeUnits"))
                : new Terms(c.get(0, String.class), null, null, c.get(3, String.class), c.get(1, Integer.class), c.get(2, BigDecimal.class), null, null);
        var note = !started || !live ? null : a.yes("building") ? "It is still being built, so it loses no value yet." : a.is("method", "NONE") ? "This asset does not lose value." : a.number("bookValue").compareTo(a.number("residual")) == 0 ? "This asset is fully depreciated."
                : byUse ? "Each month depends on how much the meter says it was used." : null;
        var newest = changes.reversed().stream().filter(x -> x.undoneOn() == null).findFirst().map(Change::about).orElse(null);
        return new View(a.number("cost"), a.number("depreciated"), a.number("residual"), a.number("bookValue"), terms, started, changes, plan, note, live && Actor.current().can(POST), live && Actor.current().can(POST) ? newest : null, a.yes("building"), so(a.id(), "surplus"));
    }

    /** What is planned for an asset in these months, for reports. */
    List<Planned> planned(Rec a, YearMonth until) { return a.is("method", "UNITS") ? List.of() : due(a, until); }
}
