package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jooq.DSLContext;
import org.springframework.http.ContentDisposition;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Everything a company typed in, as spreadsheets, so nobody is ever locked in. Only for its owners. */
@RestController
class CompanyDataController {

    private static final String ABOUT = """
            All data of your company, one file for each kind of information. Open them in any spreadsheet program.

            - The first folder is the part of the app, and the file is the kind of record. Files that end in "line" or the like hold the lines of a record: their "parent_id" is the "id" of that record.
            - Every column that ends in "_id" holds the "id" of a row in another file.
            - Times are in UTC. An empty cell means that nothing was filled in.
            - Not in here: attached files and pictures, passwords, keys and other secrets, and amounts that are kept locked, such as those of payslips.
            - These files cannot be read back in. To move the whole app to another computer, use "node dev.mjs backup".
            """;

    private final DSLContext db;
    private final TransactionTemplate oneMoment;
    private final History history;
    private final Company.Current companies;

    CompanyDataController(DSLContext db, TransactionTemplate transaction, History history, Company.Current companies) {
        this.db = db;
        // Everything is as it was at one moment, also when people work on.
        this.oneMoment = new TransactionTemplate(transaction.getTransactionManager());
        this.oneMoment.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.history = history;
        this.companies = companies;
    }

    @GetMapping("/api/company/data")
    void data(HttpServletResponse response) throws IOException {
        var actor = Actor.current();
        actor.requireCompany();
        if (!actor.everything() || actor.userId() == null) throw Problem.notAllowed("Only an owner can download all data of the company.");
        // First into a file: when something fails, the person gets a message and not half a download.
        var file = Files.createTempFile("company-data", ".zip");
        try {
            oneMoment.executeWithoutResult(t -> {
                if (!actor.held()) history.add("company", actor.companyId(), "downloaded all data");
                write(file, actor);
            });
            response.setContentType("application/zip");
            response.setContentLengthLong(Files.size(file));
            response.setHeader("Content-Disposition", ContentDisposition.attachment().filename("company data.zip").build().toString());
            Files.copy(file, response.getOutputStream());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private void write(Path file, Actor actor) {
        try (var zip = new ZipOutputStream(Files.newOutputStream(file), StandardCharsets.UTF_8)) {
            var out = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8), 1 << 16);
            zip.putNextEntry(new ZipEntry("Read me.txt"));
            out.write(companies.get().name() + "\r\n\r\n" + ABOUT.replace("\n", "\r\n"));
            out.flush();
            zip.closeEntry();
            var tables = db.fetch("""
                    SELECT n.nspname::text, c.relname::text, format('%I.%I', n.nspname, c.relname),
                           (SELECT array_agg(a.attname::text ORDER BY a.attnum) FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped AND a.atttypid <> 'bytea'::regtype
                               AND a.attname <> 'company_id' AND a.attname !~ '(hash|secret|token|sealed|password)' AND has_column_privilege(c.oid, a.attnum, 'SELECT'))
                      FROM platform.company_tables() t JOIN pg_class c ON c.oid = t.tab JOIN pg_namespace n ON n.oid = c.relnamespace
                     WHERE c.oid::regclass::text NOT IN ('platform.job', 'platform.session', 'platform.api_key', 'platform.assistant_token', 'platform.connection', 'platform.connection_call', 'platform.push_device', 'platform.own_calendar', 'platform.own_calendar_busy', 'platform.own_calendar_sent') ORDER BY 1, 2""");
            for (var table : tables) {
                var columns = table.get(3, String[].class);
                if (columns == null) continue;
                var select = new StringBuilder("SELECT ");
                for (int i = 0; i < columns.length; i++) select.append(i == 0 ? "" : ", ").append("\"").append(columns[i]).append("\"::text");
                select.append(" FROM ").append(table.get(2, String.class)).append(" WHERE company_id = ?::uuid ORDER BY ctid");
                try (var rows = db.resultQuery(select.toString(), actor.companyId()).fetchSize(500).fetchLazy()) {
                    if (!rows.hasNext()) continue;
                    zip.putNextEntry(new ZipEntry(table.get(0, String.class) + "/" + table.get(1, String.class).replace('_', ' ') + ".csv"));
                    out.write('\uFEFF');
                    line(out, columns);
                    for (var row : rows) line(out, row.intoArray());
                    out.flush();
                    zip.closeEntry();
                }
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void line(BufferedWriter out, Object[] cells) throws IOException {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) out.write(',');
            var text = cells[i] == null ? "" : cells[i].toString();
            // A text that starts like a formula would run as one in a spreadsheet.
            if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 && !text.matches("-?[0-9.]+")) text = "'" + text;
            if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) text = "\"" + text.replace("\"", "\"\"") + "\"";
            out.write(text);
        }
        out.write("\r\n");
    }
}
