package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.HotelDesk.*;
import static com.modulyard.RentalDesk.with;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class HotelFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var h = new HotelDesk(owner);
        h.settings();
        var extra = add(owner, "hotel.extra", with("name", "Parking", "price", 7, "per", "NIGHT", "online", true));
        add(owner, "hotel.season", with("name", "Fair", "firstDay", day(200), "lastDay", day(210), "percent", 20, "days", List.of(Map.of("weekday", "MONDAY"))));
        var stay = h.book(0, 2, "extras", List.of(Map.of("extraId", extra)));
        h.arrive(stay, h.one).ok();
        h.pay(stay, 50);
        h.act(GROUP, add(owner, GROUP, with("name", "Wedding", "contactId", h.guest, "arrival", day(40), "departure", day(42), "rooms", List.of(with("typeId", h.twin, "rooms", 1)))), "make").ok();
        var calendar = add(owner, "hotel.calendar", with("name", "Other site", "roomId", h.top));
        add(owner, "hotel.block", with("name", "Paint", "roomId", h.two, "firstDay", day(100), "calendarId", calendar));
        add(owner, "hotel.guest_card", with("name", "Ada", "reservationId", stay, "nationality", "Bangladesh"));
        add(owner, "hotel.request", with("kind", "TAXI", "reservationId", stay, "time", "08:00"));
        add(owner, "hotel.found", with("name", "Scarf", "roomId", h.one));
        owner.post("/api/hotel/cleaning/" + h.two, with("state", "DONE")).ok();
        owner.post("/api/hotel/closing", with("noShows", false)).ok();
    }
}
