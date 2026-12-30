package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Spreadsheet;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Bank statements: bring them in and match each line to the books. */
@RestController
@RequestMapping("/api/accounting/bank")
class BankController {

    /** @param type accounting.entry, or an open invoice or bill of the same amount */
    record Suggestion(String type, UUID id, String number, String about, LocalDate date) {}
    record BankLine(UUID id, LocalDate date, String description, String reference, BigDecimal amount, List<Suggestion> suggestions, List<Before> before) {}
    /** What a person chose for lines with the same words before. @param times how often */
    record Before(UUID accountId, String account, UUID taxGroupId, String tax, int times) {}
    record BookEntry(UUID id, LocalDate date, String number, String description, BigDecimal amount) {}
    /** @param statement what the bank should say, once everything here is matched */
    record View(String currency, BigDecimal books, BigDecimal statement, List<BankLine> lines, long waiting, List<BookEntry> entries, List<BankLine> done) {}
    record Imported(int added, int known) {}
    record Preview(String currency, int transactions, LocalDate from, LocalDate to, BigDecimal inflow, BigDecimal outflow) {}
    record Match(String type, UUID id) {}
    record Record(UUID accountId, String description, UUID taxGroupId) {}

    private static final String FREE_ENTRIES = """
            SELECT e.id, e.date, e.number, e.description, e.source_number, sum(CASE WHEN a.currency IS NULL THEN coalesce(l.debit, 0) - coalesce(l.credit, 0) ELSE coalesce(l.foreign_amount, 0) END) AS amount
              FROM accounting.entry e JOIN accounting.entry_line l ON l.parent_id = e.id JOIN accounting.account a ON a.id = l.account_id
             WHERE e.state = 'POSTED' AND e.journal <> 'OPENING' AND l.account_id = ?::uuid
               AND NOT EXISTS (SELECT 1 FROM accounting.bank_line b WHERE b.account_id = l.account_id AND b.entry_id = e.id)
             GROUP BY e.id HAVING sum(CASE WHEN a.currency IS NULL THEN coalesce(l.debit, 0) - coalesce(l.credit, 0) ELSE coalesce(l.foreign_amount, 0) END) <> 0""";

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final Exchange exchange;

    BankController(DSLContext db, Records records, Company.Current companies, Exchange exchange) {
        this.exchange = exchange;
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    static void bank(DSLContext db, UUID account) {
        Actor.current().require(AccountingTypes.BANK);
        var kind = db.fetchOne("SELECT kind FROM accounting.account WHERE id = ?::uuid", account);
        if (kind == null) throw Problem.notFound();
        if (!kind.get(0, String.class).equals("BANK")) throw Problem.invalid("Choose a cash or bank account.");
    }

    @GetMapping("/{account}")
    @Transactional(readOnly = true)
    public View view(@PathVariable UUID account) {
        bank(db, account);
        var books = db.fetchSingle("SELECT coalesce(sum(CASE WHEN a.currency IS NULL THEN coalesce(l.debit, 0) - coalesce(l.credit, 0) ELSE coalesce(l.foreign_amount, 0) END), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id JOIN accounting.entry e ON e.id = l.parent_id WHERE e.state = 'POSTED' AND l.account_id = ?::uuid", account).get(0, BigDecimal.class);
        var free = db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM (" + FREE_ENTRIES + ") f", account).get(0, BigDecimal.class);
        var waiting = db.fetchSingle("SELECT count(*), coalesce(sum(amount), 0) FROM accounting.bank_line WHERE account_id = ?::uuid AND state = 'NEW'", account);
        var lines = lines(account, "NEW", "date, id", 100);
        suggest(account, lines);
        remember(account, lines);
        var entries = db.resultQuery("SELECT * FROM (" + FREE_ENTRIES + ") f ORDER BY date DESC, id DESC LIMIT 100", account)
                .fetch(r -> new BookEntry(r.get("id", UUID.class), r.get("date", LocalDate.class), r.get("number", String.class), r.get("description", String.class), r.get("amount", BigDecimal.class)));
        return new View(exchange.of(account), books, books.subtract(free).add(waiting.get(1, BigDecimal.class)), lines, waiting.get(0, Long.class), entries, lines(account, "MATCHED", "date DESC, id DESC", 20));
    }

    private List<BankLine> lines(UUID account, String state, String order, int most) {
        return db.resultQuery("SELECT id, date, description, reference, amount FROM accounting.bank_line WHERE account_id = ?::uuid AND state = ? ORDER BY " + order + " LIMIT ?", account, state, most)
                .fetch(r -> new BankLine(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), new ArrayList<>(), new ArrayList<>()));
    }

    /** The words of a bank line without numbers, dates and signs, which differ each month. */
    private static final String WORDS = "btrim(regexp_replace(lower(%s.description), '[0-9 ./:#*_,-]+', ' ', 'g'))";

    /** Learns from what people chose themselves. It only offers this, and a person still confirms each line. */
    private void remember(UUID account, List<BankLine> lines) {
        var byId = new HashMap<UUID, BankLine>();
        lines.forEach(l -> byId.put(l.id(), l));
        db.resultQuery("""
                WITH old AS MATERIALIZED (SELECT %s AS words, sign(b.amount) AS way, c.account_id, c.tax_group_id, count(*)::integer AS times, max(b.date) AS last
                       FROM accounting.bank_line b JOIN accounting.cash_entry c ON c.entry_id = b.entry_id WHERE b.account_id = ?::uuid AND b.state = 'MATCHED' AND c.state = 'POSTED' GROUP BY 1, 2, 3, 4)
                SELECT DISTINCT ON (b.id) b.id, a.id, a.name, t.id, t.name, o.times FROM accounting.bank_line b JOIN old o ON o.words = %s AND o.way = sign(b.amount) AND length(o.words) > 2
                  JOIN accounting.account a ON a.id = o.account_id AND a.archived_at IS NULL LEFT JOIN catalogue.tax_group t ON t.id = o.tax_group_id
                 WHERE b.id = ANY(?::uuid[]) ORDER BY b.id, o.times DESC, o.last DESC""".formatted(WORDS.formatted("b"), WORDS.formatted("b")), account, byId.keySet().toArray(UUID[]::new))
                .fetch().forEach(r -> byId.get(r.get(0, UUID.class)).before().add(new Before(r.get(1, UUID.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, Integer.class))));
    }

    /** Only exact amounts are suggested. A number found in the bank's text comes first, then the closest day. */
    private void suggest(UUID account, List<BankLine> lines) {
        if (lines.isEmpty()) return;
        var byId = new HashMap<UUID, BankLine>();
        lines.forEach(l -> byId.put(l.id(), l));
        var ids = byId.keySet().toArray(UUID[]::new);
        db.resultQuery("""
                WITH free AS MATERIALIZED (%s)
                SELECT b.id, f.id, f.number, f.description, f.date FROM accounting.bank_line b CROSS JOIN LATERAL (
                    SELECT * FROM free WHERE free.amount = b.amount AND abs(free.date - b.date) <= 14
                     ORDER BY strpos(lower(b.description || ' ' || coalesce(b.reference, '')), lower(coalesce(free.source_number, free.number))) > 0 DESC, abs(free.date - b.date), free.id LIMIT 3) f
                 WHERE b.id = ANY(?::uuid[])""".formatted(FREE_ENTRIES), account, ids)
                .fetch().forEach(r -> byId.get(r.get(0, UUID.class)).suggestions().add(new Suggestion(Accounting.ENTRY, r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class))));
        db.resultQuery("""
                SELECT b.id, o.source_type, o.source_id, o.number, o.name, o.date FROM accounting.bank_line b CROSS JOIN LATERAL (
                    SELECT i.*, c.name FROM accounting.open_item i JOIN contacts.contact c ON c.id = i.contact_id
                     WHERE i.owed AND i.currency IS NOT DISTINCT FROM (SELECT currency FROM accounting.account WHERE id = b.account_id) AND coalesce(i.foreign_balance, i.balance) = abs(b.amount) AND i.side = CASE WHEN b.amount > 0 THEN 'CUSTOMER' ELSE 'SUPPLIER' END
                       AND i.source_type IN ('accounting.invoice', 'accounting.bill')
                     ORDER BY strpos(lower(b.description || ' ' || coalesce(b.reference, '')), lower(i.number)) > 0 DESC, abs(i.date - b.date), i.id LIMIT 3) o
                 WHERE b.id = ANY(?::uuid[])""", (Object) ids)
                .fetch().forEach(r -> byId.get(r.get(0, UUID.class)).suggestions().add(new Suggestion(r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class))));
    }

    @PostMapping("/{account}/import")
    @Transactional
    public Imported read(@PathVariable UUID account, @RequestParam("file") MultipartFile file) throws IOException {
        bank(db, account);
        var lines = statementLines(file);
        int added = keep(db, account, lines);
        return new Imported(added, lines.size() - added);
    }

    /** Adds what is not here yet. Two payments that look the same on one day are counted, so both come in and neither comes twice. */
    static int keep(DSLContext db, UUID account, List<BankFiles.Line> lines) {
        var company = Actor.current().requireCompany();
        var seen = new HashMap<List<Object>, Integer>();
        int added = 0;
        for (var line : lines) {
            int repeat = seen.merge(java.util.Arrays.<Object>asList(line.date(), line.amount().stripTrailingZeros(), line.description(), line.reference()), 1, Integer::sum);
            added += db.execute("INSERT INTO accounting.bank_line (company_id, account_id, date, description, reference, amount, repeat) VALUES (?::uuid, ?::uuid, ?::date, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
                    company, account, line.date(), line.description(), line.reference(), line.amount(), repeat);
        }
        return added;
    }

    @PostMapping("/{account}/preview")
    @Transactional(readOnly = true)
    public Preview preview(@PathVariable UUID account, @RequestParam("file") MultipartFile file) throws IOException {
        bank(db, account);
        var lines = statementLines(file);
        LocalDate from = lines.getFirst().date();
        LocalDate to = from;
        BigDecimal inflow = BigDecimal.ZERO;
        BigDecimal outflow = BigDecimal.ZERO;
        for (var line : lines) {
            if (line.date().isBefore(from)) from = line.date();
            if (line.date().isAfter(to)) to = line.date();
            if (line.amount().signum() > 0) inflow = inflow.add(line.amount());
            else outflow = outflow.subtract(line.amount());
        }
        String currency = exchange.of(account);
        return new Preview(currency == null ? companies.get().currencyCode() : currency, lines.size(), from, to, inflow, outflow);
    }

    private List<BankFiles.Line> statementLines(MultipartFile file) throws IOException {
        var known = BankFiles.read(file.getBytes());
        if (known != null && known.isEmpty()) throw Problem.invalidField("file", "No payments were found in this file.");
        if (known != null) return known;
        var rows = Spreadsheet.read(file.getOriginalFilename(), file.getBytes());
        // Banks often put a few lines about the account above the table.
        int top = 0;
        while (top < rows.size() && find(rows.get(top), "date", "transaction date", "value date", "posting date") < 0) top++;
        if (top == rows.size()) throw Problem.invalidField("file", "No column called Date was found.");
        var head = rows.get(top);
        int date = find(head, "date", "transaction date", "value date", "posting date");
        int text = find(head, "description", "details", "particulars", "narration", "transaction details");
        int reference = find(head, "reference", "ref", "cheque no", "cheque number", "transaction id");
        int amount = find(head, "amount");
        int in = find(head, "money in", "deposit", "deposits", "credit", "paid in");
        int out = find(head, "money out", "withdrawal", "withdrawals", "debit", "paid out");
        if (text < 0) throw Problem.invalidField("file", "No column called Description was found.");
        if (amount < 0 && (in < 0 || out < 0)) throw Problem.invalidField("file", "The file needs an Amount column, or both Money in and Money out.");
        var lines = new ArrayList<BankFiles.Line>();
        for (int i = top + 1; i < rows.size(); i++) {
            var row = rows.get(i);
            if (cell(row, date) == null) continue;
            var day = day(cell(row, date), i + 1);
            var money = amount >= 0 ? money(cell(row, amount), i + 1) : money(cell(row, in), i + 1).abs().subtract(money(cell(row, out), i + 1).abs());
            if (money.signum() == 0) continue;
            var description = cell(row, text) == null ? "No description" : cell(row, text);
            lines.add(new BankFiles.Line(day, description, cell(row, reference), money));
        }
        if (lines.isEmpty()) throw Problem.invalidField("file", "No payments were found in this file.");
        return lines;
    }

    private static int find(List<String> row, String... names) {
        for (var name : names) for (int i = 0; i < row.size(); i++) if (row.get(i) != null && row.get(i).strip().toLowerCase(Locale.ROOT).equals(name)) return i;
        return -1;
    }

    private static String cell(List<String> row, int column) {
        return column < 0 || column >= row.size() || row.get(column) == null || row.get(column).isBlank() ? null : row.get(column).strip();
    }

    private LocalDate day(String text, int row) {
        var slashes = companies.get().dateFormat().equals("MM/dd/yyyy") ? "M/d/yyyy" : "d/M/yyyy";
        for (var pattern : List.of("yyyy-M-d", slashes, slashes.replace('/', '-'), "d MMM yyyy", "d-MMM-yyyy", "d.M.yyyy")) {
            try {
                return LocalDate.parse(text.length() > 10 && text.charAt(4) == '-' ? text.substring(0, 10) : text, DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH));
            } catch (DateTimeParseException e) {
                // Try the next way of writing it.
            }
        }
        throw Problem.invalidField("file", "Row " + row + ": \"" + text + "\" is not a date.");
    }

    private static BigDecimal money(String text, int row) {
        if (text == null || text.equals("-")) return BigDecimal.ZERO;
        try {
            var plain = text.replace(",", "").replace(" ", "");
            return plain.startsWith("(") ? new BigDecimal(plain.substring(1, plain.length() - 1)).negate() : new BigDecimal(plain);
        } catch (NumberFormatException e) {
            throw Problem.invalidField("file", "Row " + row + ": \"" + text + "\" is not an amount.");
        }
    }

    private org.jooq.Record line(UUID id, String state) {
        Actor.current().require(AccountingTypes.BANK);
        var line = db.fetchOne("SELECT account_id, date, description, reference, amount, state FROM accounting.bank_line WHERE id = ?::uuid FOR UPDATE", id);
        if (line == null) throw Problem.notFound();
        if (!line.get(5, String.class).equals(state)) throw Problem.conflict("Someone already changed this line.");
        return line;
    }

    private void matched(UUID line, UUID entry) {
        db.execute("UPDATE accounting.bank_line SET state = 'MATCHED', entry_id = ?::uuid WHERE id = ?::uuid", entry, line);
    }

    /** Matches a line to an entry, or pays the invoice or bill first and then matches it. */
    @PostMapping("/lines/{id}/match")
    @Transactional
    public void match(@PathVariable UUID id, @RequestBody Match match) {
        var line = line(id, "NEW");
        var amount = line.get(4, BigDecimal.class);
        if (Accounting.ENTRY.equals(match.type())) {
            var found = db.fetchOne("SELECT amount FROM (" + FREE_ENTRIES + ") f WHERE id = ?::uuid", line.get(0), match.id());
            if (found == null) throw Problem.conflict("This entry is already matched.");
            if (found.get(0, BigDecimal.class).compareTo(amount) != 0) throw Problem.invalid("The amounts differ.");
            matched(id, match.id());
            return;
        }
        boolean sales = Accounting.INVOICE.equals(match.type());
        if (!sales && !Accounting.BILL.equals(match.type())) throw Problem.invalid("Choose something to match.");
        if (sales != amount.signum() > 0) throw Problem.invalid("The money went the other way.");
        var document = records.get(match.type(), match.id());
        var values = new LinkedHashMap<String, Object>(Map.of("contactId", document.link("contactId"), "date", line.get(1, LocalDate.class), "accountId", line.get(0, UUID.class), "method", "BANK",
                exchange.of(line.get(0, UUID.class)) == null ? "amount" : "foreignAmount", amount.abs(), "lines", List.of(new LinkedHashMap<>(Map.of("documentId", match.id(), "amount", amount.abs())))));
        values.put("reference", line.get(3, String.class));
        post(id, Payments.type(sales), values);
    }

    /** Books a line that has no document, such as a bank charge. */
    @PostMapping("/lines/{id}/record")
    @Transactional
    public void record(@PathVariable UUID id, @RequestBody Record ask) {
        var line = line(id, "NEW");
        var amount = line.get(4, BigDecimal.class);
        if (ask.accountId() == null) throw Problem.invalidField("accountId", "Choose what this was for.");
        var values = new LinkedHashMap<String, Object>(Map.of("direction", amount.signum() > 0 ? "RECEIVED" : "SPENT", "date", line.get(1, LocalDate.class), "bankId", line.get(0, UUID.class), "accountId", ask.accountId(),
                "description", ask.description() == null || ask.description().isBlank() ? line.get(2, String.class) : ask.description(), "amount", amount.abs()));
        var currency = exchange.of(line.get(0, UUID.class));
        if (currency != null) {
            var rate = exchange.rate(currency, line.get(1, LocalDate.class));
            if (rate == null) throw Problem.invalid("Enter an exchange rate for " + currency + " first.");
            values.put("foreignAmount", amount.abs());
            values.put("amount", Exchange.ours(amount.abs(), rate, Company.decimals(companies.get().currencyCode())));
        }
        values.put("taxGroupId", ask.taxGroupId());
        values.put("reference", line.get(3, String.class));
        post(id, Accounting.CASH_ENTRY, values);
    }

    private void post(UUID line, String type, Map<String, Object> values) {
        var made = records.create(type, values);
        records.act(type, made, "post");
        matched(line, records.get(type, made).link("entryId"));
    }

    @PostMapping("/lines/{id}/unmatch")
    @Transactional
    public void unmatch(@PathVariable UUID id) {
        line(id, "MATCHED");
        db.execute("UPDATE accounting.bank_line SET state = 'NEW', entry_id = NULL WHERE id = ?::uuid", id);
    }

    /** For lines that belong to nothing, such as a statement line the bank itself corrected. */
    @PostMapping("/lines/{id}/leave-out")
    @Transactional
    public void leaveOut(@PathVariable UUID id) {
        line(id, "NEW");
        db.execute("UPDATE accounting.bank_line SET state = 'LEFT_OUT' WHERE id = ?::uuid", id);
    }
}
