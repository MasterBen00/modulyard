package com.modulyard.pos.internal;

import com.modulyard.platform.Actor;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tables for the people who serve, tickets for the people who cook. */
@RestController
@RequestMapping("/api/pos")
class RestaurantController {

    record Move(int version, UUID tableId) {}
    record Clear(int version, UUID cashierId, UUID shiftId, UUID approvalId) {}
    record Done(boolean done) {}
    record State(String state) {}

    record Answer(boolean take) {}

    private final Restaurant restaurant;
    private final GuestMenu menu;
    private final TransactionTemplate transaction;

    RestaurantController(Restaurant restaurant, GuestMenu menu, TransactionTemplate transaction) {
        this.restaurant = restaurant;
        this.menu = menu;
        this.transaction = transaction;
    }

    private <T> T as(String permission, Supplier<T> work) {
        Actor.current().require(permission);
        return transaction.execute(t -> work.get());
    }

    private void doing(String permission, Runnable work) {
        as(permission, () -> {
            work.run();
            return null;
        });
    }

    @GetMapping("/tables")
    public Restaurant.Room tables() { return as(PosTypes.SELL, restaurant::room); }

    @PutMapping("/tables")
    public void arrange(@RequestBody java.util.List<Restaurant.Stand> stands) { doing(com.modulyard.pos.Pos.TABLE + ".edit", () -> restaurant.arrange(stands)); }

    @PostMapping("/orders")
    public Restaurant.Order open(@RequestBody Restaurant.Opening opening) { return as(PosTypes.SELL, () -> restaurant.open(opening)); }

    @GetMapping("/orders/{id}")
    public Restaurant.Order order(@PathVariable UUID id) { return as(PosTypes.SELL, () -> restaurant.order(id)); }

    @PutMapping("/orders/{id}")
    public Restaurant.Order change(@PathVariable UUID id, @RequestBody Restaurant.Change change) { return as(PosTypes.SELL, () -> restaurant.change(id, change)); }

    @PostMapping("/orders/{id}/move")
    public Restaurant.Order move(@PathVariable UUID id, @RequestBody Move move) { return as(PosTypes.SELL, () -> restaurant.move(id, move.version(), move.tableId())); }

    @PostMapping("/orders/{id}/clear")
    public void clear(@PathVariable UUID id, @RequestBody Clear c) { doing(PosTypes.SELL, () -> restaurant.clear(id, c.version(), c.cashierId(), c.shiftId(), c.approvalId())); }

    @PostMapping("/orders/{id}/served")
    public void served(@PathVariable UUID id) { doing(PosTypes.SELL, () -> restaurant.served(id)); }

    @GetMapping("/asks")
    public List<GuestMenu.Ask> asks() { return as(PosTypes.SELL, menu::waiting); }

    @PostMapping("/asks/{id}")
    public void answer(@PathVariable UUID id, @RequestBody Answer a) { doing(PosTypes.SELL, () -> menu.answer(id, a.take())); }

    /** Printed codes, one for each table. */
    @GetMapping("/menu-cards")
    public List<GuestMenu.Card> cards() { return as(PosTypes.SETTINGS, menu::cards); }

    @GetMapping("/kitchen")
    public Restaurant.Kitchen kitchen(@RequestParam(required = false) UUID station) { return as(PosTypes.KITCHEN, () -> restaurant.kitchen(station)); }

    @PostMapping("/kitchen/dishes/{id}")
    public void dish(@PathVariable UUID id, @RequestBody Done done) { doing(PosTypes.KITCHEN, () -> restaurant.dish(id, done.done())); }

    @PostMapping("/kitchen/tickets/{id}")
    public void ticket(@PathVariable UUID id, @RequestBody State state) { doing(PosTypes.KITCHEN, () -> restaurant.ticket(id, state.state())); }
}
