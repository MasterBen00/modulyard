package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.TICKET;
import static com.modulyard.laundry.internal.LaundryStore.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/open/laundry/{company}")
class OpenLaundry {

    private final DSLContext db;
    private final TransactionTemplate tx;
    private final Throttle throttle;
    private final LaundryStore store;
    private final LaundrySettings settings;
    private final Counter counter;
    private final Rounds rounds;
    private final RunningBills bills;

    OpenLaundry(DSLContext db, TransactionTemplate tx, Throttle throttle, LaundryStore store, LaundrySettings settings, Counter counter, Rounds rounds, RunningBills bills) {
        this.db = db;
        this.tx = tx;
        this.throttle = throttle;
        this.store = store;
        this.settings = settings;
        this.counter = counter;
        this.rounds = rounds;
        this.bills = bills;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("laundry pages", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return tx.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'laundry' = ANY(modules_off) LIMIT 1") == null)
                    throw Problem.notFound();
                return work.get();
            });
        }
    }

    private static <T> ResponseEntity<T> page(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").body(data);
    }

    private Rec order(UUID key) {
        var row = db.fetchOne("SELECT id FROM laundry.ticket WHERE public_key = ?::uuid AND archived_at IS NULL", key);
        if (row == null) throw Problem.notFound();
        return store.get(TICKET, row.get(0, UUID.class));
    }

    @GetMapping("/order/{key}")
    ResponseEntity<?> track(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return page(work(company, request, () -> {
            var o = order(key);
            var c = store.companyDetails();
            var left = o.number("total").subtract(counter.paid(o.id())).max(java.math.BigDecimal.ZERO);
            return with("company", c.name(), "number", o.text("number"), "status", o.text("state"), "promisedOn", o.date("promisedOn"),
                    "pieces", o.get("pieceCount"), "left", c.money(left) + " " + c.currencyCode(), "pay", bills.payable(TICKET, o, null) != null,
                    "storageText", settings.get().storageText());
        }));
    }

    @PostMapping("/order/{key}/pay")
    ResponseEntity<?> pay(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        throttle.use("laundry pay", request.getRemoteAddr(), 20);
        var ask = work(company, request, () -> {
            var o = order(key);
            return bills.ask(TICKET, o, null, counter.address(o.id()));
        });
        try (var ignored = Actor.enter(Actor.system(company))) {
            return page(with("address", bills.start(ask)));
        }
    }

    private void booking(UUID key) {
        if (!key.equals(settings.bookingKey())) throw Problem.notFound();
    }

    @GetMapping("/book/{key}")
    ResponseEntity<?> windows(@PathVariable UUID company, @PathVariable UUID key, @RequestParam(required = false) LocalDate from, HttpServletRequest request) {
        return page(work(company, request, () -> {
            booking(key);
            return with("company", store.companyDetails().name(), "today", store.today(), "windows", rounds.windows(from, true));
        }));
    }

    @PostMapping("/book/{key}")
    ResponseEntity<?> book(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Rounds.Visit visit, HttpServletRequest request) {
        throttle.use("laundry book", request.getRemoteAddr(), 20);
        return page(work(company, request, () -> {
            store.gate();
            booking(key);
            rounds.visit(visit, true);
            return with("booked", true);
        }));
    }
}
