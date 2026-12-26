package com.modulyard.platform.reports;

import com.modulyard.platform.Problem;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs heavy reading a few at a time, with a time limit, so it cannot slow down daily work. It reads from the copy for reports, when there is one. */
@Component
public class Careful {

    private static final int AT_ONCE = 4;

    private final Semaphore places = new Semaphore(AT_ONCE, true);
    private final TransactionTemplate reading;
    private final DSLContext db;

    Careful(PlatformTransactionManager transactions, DSLContext db) {
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
        this.db = db;
    }

    /** Not inside a transaction. */
    public <T> T read(Supplier<T> work) {
        try {
            if (!places.tryAcquire(20, TimeUnit.SECONDS)) throw Problem.tooMany("Many reports are being made right now. Try again in a minute.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Problem.tooMany("This was stopped. Try again.");
        }
        try {
            return ReportsCopy.reading(() -> reading.execute(s -> {
                db.execute("SET LOCAL statement_timeout = '30s'");
                return work.get();
            }));
        } catch (DataAccessException | org.jooq.exception.DataAccessException e) {
            for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof java.sql.SQLException s && "57014".equals(s.getSQLState())) throw Problem.invalid("This takes too long to work out. Choose fewer days, or add a filter.");
            throw e;
        } finally {
            places.release();
        }
    }
}
