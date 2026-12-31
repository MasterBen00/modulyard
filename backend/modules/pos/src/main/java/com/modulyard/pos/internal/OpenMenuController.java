package com.modulyard.pos.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The menu for guests, without a sign-in. */
@RestController
@RequestMapping("/api/open/menu/{key}")
class OpenMenuController {

    record Sent(UUID id) {}
    record State(String state) {}

    // All guests of a restaurant come from one address when they use its wifi.
    private static final int LOOKS = 3000, SENDS = 200;

    private final DSLContext db;
    private final GuestMenu menu;
    private final TransactionTemplate transaction;
    private final Throttle throttle;

    OpenMenuController(DSLContext db, GuestMenu menu, TransactionTemplate transaction, Throttle throttle) {
        this.db = db;
        this.menu = menu;
        this.transaction = transaction;
        this.throttle = throttle;
    }

    private <T> ResponseEntity<T> inside(String key, HttpServletRequest request, Supplier<T> work) {
        throttle.use("menu", request.getRemoteAddr(), LOOKS);
        try (var ignored = Actor.enter(Actor.system(GuestMenu.company(key)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'pos' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            }));
        }
    }

    @GetMapping
    ResponseEntity<GuestMenu.Menu> menu(@PathVariable String key, HttpServletRequest request) { return inside(key, request, () -> menu.menu(key)); }

    @PostMapping("/asks")
    ResponseEntity<Sent> ask(@PathVariable String key, @RequestBody GuestMenu.Asking asking, HttpServletRequest request) {
        return inside(key, request, () -> {
            throttle.use("menu ask " + Actor.current().companyId(), request.getRemoteAddr(), SENDS);
            return new Sent(menu.ask(key, asking));
        });
    }

    @GetMapping("/asks/{id}")
    ResponseEntity<State> state(@PathVariable String key, @PathVariable UUID id, HttpServletRequest request) { return inside(key, request, () -> new State(menu.state(key, id))); }
}
