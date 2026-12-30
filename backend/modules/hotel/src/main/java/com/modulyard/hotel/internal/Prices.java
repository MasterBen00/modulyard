package com.modulyard.hotel.internal;

import com.modulyard.platform.Company;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What each night costs, and which rules a stay breaks. */
@Component
class Prices {

    record Type(UUID id, String name, int people, int most, BigDecimal adult, BigDecimal child, UUID item) {}
    record Price(BigDecimal price, BigDecimal weekend) {}
    record Longer(int nights, BigDecimal percent) {}
    record Plan(UUID id, String name, String about, UUID base, BigDecimal change, String board, BigDecimal boardAdult, BigDecimal boardChild, UUID boardItem, Integer leastNights, Integer mostNights, Integer leastAhead, Integer mostAhead, LocalDate from, LocalDate to, Integer freeDays, String fee, BigDecimal deposit, String code, boolean online,
            Map<UUID, Price> prices, List<Longer> longer) {}
    record Season(String name, LocalDate first, LocalDate last, UUID type, UUID plan, BigDecimal percent, BigDecimal price, Integer leastNights, boolean closed, boolean noArrival, boolean noDeparture, List<String> days) {
        boolean on(LocalDate day, UUID type, UUID plan) { return !day.isBefore(first) && !day.isAfter(last) && (this.type == null || this.type.equals(type)) && (this.plan == null || this.plan.equals(plan)) && (days.isEmpty() || days.contains(day.getDayOfWeek().name())); }
        long length() { return ChronoUnit.DAYS.between(first, last); }
    }
    record Night(LocalDate date, BigDecimal room, BigDecimal board) {}
    /** @param why the first rule this stay breaks, or null; @param nights empty when there is no price */
    record Quote(List<Night> nights, String why) {
        BigDecimal room() { return nights.stream().map(Night::room).reduce(BigDecimal.ZERO, BigDecimal::add); }
        BigDecimal board() { return nights.stream().map(Night::board).reduce(BigDecimal.ZERO, BigDecimal::add); }
        BigDecimal total() { return room().add(board()); }
    }

    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;

    Prices(DSLContext db, Company.Current companies, Settings settings) {
        this.db = db;
        this.companies = companies;
        this.settings = settings;
    }

    Map<UUID, Type> types() {
        var all = new java.util.LinkedHashMap<UUID, Type>();
        db.fetch("SELECT id, name, people, most, adult_price, child_price, item_id FROM hotel.room_type WHERE archived_at IS NULL ORDER BY place, name").forEach(r -> all.put(r.get(0, UUID.class), new Type(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, UUID.class))));
        return all;
    }

    /** The prices of one moment, for many questions. */
    Book book(LocalDate from, LocalDate to) {
        var prices = new HashMap<UUID, Map<UUID, Price>>();
        db.fetch("SELECT parent_id, type_id, price, weekend FROM hotel.plan_price").forEach(r -> prices.computeIfAbsent(r.get(0, UUID.class), k -> new HashMap<>()).put(r.get(1, UUID.class), new Price(r.get(2, BigDecimal.class), r.get(3, BigDecimal.class))));
        Map<UUID, List<Longer>> longer = db.resultQuery("SELECT parent_id, nights, percent FROM hotel.plan_longer ORDER BY nights DESC").fetchGroups(r -> r.get(0, UUID.class), r -> new Longer(r.get(1, Integer.class), r.get(2, BigDecimal.class)));
        var plans = new java.util.LinkedHashMap<UUID, Plan>();
        db.fetch("""
                SELECT id, name, about, base_id, change_percent, board, board_adult, board_child, board_item_id, least_nights, most_nights, least_ahead, most_ahead, from_day, to_day, free_days, fee, deposit_percent, code, online FROM hotel.plan WHERE archived_at IS NULL ORDER BY place, name""")
                .forEach(r -> plans.put(r.get(0, UUID.class), new Plan(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, UUID.class), r.get(9, Integer.class), r.get(10, Integer.class), r.get(11, Integer.class), r.get(12, Integer.class),
                        r.get(13, LocalDate.class), r.get(14, LocalDate.class), r.get(15, Integer.class), r.get(16, String.class), r.get(17, BigDecimal.class), r.get(18, String.class), r.get(19, Boolean.class), prices.getOrDefault(r.get(0, UUID.class), Map.of()), longer.getOrDefault(r.get(0, UUID.class), List.of()))));
        Map<UUID, List<String>> days = db.resultQuery("SELECT parent_id, weekday FROM hotel.season_day").fetchGroups(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var seasons = db.resultQuery("SELECT id, name, first_day, last_day, type_id, plan_id, percent, price, least_nights, closed, no_arrival, no_departure FROM hotel.season WHERE archived_at IS NULL AND last_day >= ?::date AND first_day <= ?::date", from, to)
                .fetch(r -> new Season(r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, UUID.class), r.get(5, UUID.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, Integer.class), r.get(9, Boolean.class), r.get(10, Boolean.class), r.get(11, Boolean.class), days.getOrDefault(r.get(0, UUID.class), List.of())));
        return new Book(types(), plans, seasons, settings.get().weekendDays(), companies.get().today(), Company.decimals(companies.get().currencyCode()));
    }

    record Book(Map<UUID, Type> types, Map<UUID, Plan> plans, List<Season> seasons, java.util.Set<DayOfWeek> weekend, LocalDate today, int decimals) {

        /** The price of the room on this day before extra people: of the plan itself, or worked out from the plan it follows. */
        private BigDecimal base(Plan plan, UUID type, LocalDate day, int deep) {
            var own = plan.prices().get(type);
            if (own != null) return weekend.contains(day.getDayOfWeek()) && own.weekend() != null ? own.weekend() : own.price();
            if (plan.base() == null || !plans.containsKey(plan.base()) || deep > 5) return null;
            var other = base(plans.get(plan.base()), type, day, deep + 1);
            return other == null ? null : part(other, plan.change());
        }
        private static BigDecimal part(BigDecimal amount, BigDecimal percent) { return percent == null ? amount : amount.add(amount.multiply(percent).movePointLeft(2)); }

        boolean sells(UUID plan, UUID type) { return plans.containsKey(plan) && base(plans.get(plan), type, today, 0) != null; }

        /** @param fixed a price somebody agreed for every night, or null */
        Quote quote(UUID typeId, UUID planId, LocalDate arrival, LocalDate departure, int adults, int children, BigDecimal fixed) {
            var type = types.get(typeId);
            var plan = planId == null ? null : plans.get(planId);
            int nights = (int) ChronoUnit.DAYS.between(arrival, departure);
            if (type == null || nights < 1) return new Quote(List.of(), "There is no such room.");
            if (plan == null && fixed == null) return new Quote(List.of(), "There is no price for this room.");
            var out = new ArrayList<Night>();
            var less = plan == null ? null : plan.longer().stream().filter(l -> nights >= l.nights()).findFirst().map(Longer::percent).orElse(null);
            for (int i = 0; i < nights; i++) {
                var day = arrival.plusDays(i);
                BigDecimal room = fixed;
                if (fixed == null) {
                    var base = base(plan, typeId, day, 0);
                    if (base == null) return new Quote(List.of(), plan.name() + " has no price for " + type.name() + ".");
                    var now = seasons.stream().filter(s -> s.on(day, typeId, planId)).sorted(Comparator.comparingLong(Season::length).thenComparing(s -> (s.type() == null ? 1 : 0) + (s.plan() == null ? 1 : 0))).toList();
                    // The most exact rule sets the price: one night of a fair goes before the whole summer.
                    var set = now.stream().filter(s -> s.price() != null || s.percent() != null).findFirst().orElse(null);
                    room = set == null ? base : set.price() != null ? part(set.price(), set.percent()) : part(base, set.percent());
                    if (less != null) room = part(room, less.negate());
                    room = room.add(type.adult().multiply(BigDecimal.valueOf(Math.max(adults - type.people(), 0)))).add(type.child().multiply(BigDecimal.valueOf(children)));
                }
                var board = plan == null || plan.board().equals("NONE") ? BigDecimal.ZERO : plan.boardAdult().multiply(BigDecimal.valueOf(adults)).add(plan.boardChild().multiply(BigDecimal.valueOf(children)));
                out.add(new Night(day, room.max(BigDecimal.ZERO).setScale(decimals, RoundingMode.HALF_UP), board.setScale(decimals, RoundingMode.HALF_UP)));
            }
            return new Quote(out, why(type, plan, arrival, departure, nights));
        }

        private String why(Type type, Plan plan, LocalDate arrival, LocalDate departure, int nights) {
            UUID planId = plan == null ? null : plan.id();
            for (var day = arrival; day.isBefore(departure); day = day.plusDays(1)) for (var s : seasons) if (s.closed() && s.on(day, type.id(), planId)) return "Closed on " + day + ": " + s.name() + ".";
            for (var s : seasons) {
                if (s.noArrival() && s.on(arrival, type.id(), planId)) return "Nobody can arrive on this day: " + s.name() + ".";
                if (s.noDeparture() && s.on(departure, type.id(), planId)) return "Nobody can leave on this day: " + s.name() + ".";
                if (s.leastNights() != null && s.on(arrival, type.id(), planId) && nights < s.leastNights()) return "Stay at least " + s.leastNights() + " nights: " + s.name() + ".";
            }
            if (plan == null) return null;
            if (plan.leastNights() != null && nights < plan.leastNights()) return plan.name() + " is for at least " + plan.leastNights() + " nights.";
            if (plan.mostNights() != null && nights > plan.mostNights()) return plan.name() + " is for at most " + plan.mostNights() + " nights.";
            var ahead = ChronoUnit.DAYS.between(today, arrival);
            if (plan.leastAhead() != null && ahead < plan.leastAhead()) return plan.name() + " has to be booked " + plan.leastAhead() + " days before.";
            if (plan.mostAhead() != null && ahead > plan.mostAhead()) return plan.name() + " can be booked at most " + plan.mostAhead() + " days before.";
            if (plan.from() != null && arrival.isBefore(plan.from()) || plan.to() != null && departure.minusDays(1).isAfter(plan.to())) return plan.name() + " does not count on these days.";
            return null;
        }
    }
}
