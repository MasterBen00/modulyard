package com.modulyard;

import static com.modulyard.PropertyDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PropertyFrontDeskTest extends IntegrationTest {

    private static long mails(String to, String subject) {
        return everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? AND payload->>'subject' LIKE ?").params(to, subject + "%").query(Long.class).single();
    }

    @Test
    void aParcelIsAnnouncedAndGivenToSomebodyWithAName() {
        var p = new PropertyDesk(signUp("Parcels"));
        var tenant = p.person("Tina");
        p.lease(p.a, tenant);
        var parcel = Fill.add(p.owner, PARCEL, Map.of("name", "Post", "unitId", p.a, "addressee", "Tina"));
        assertThat(mails(p.email(tenant), "A parcel for you")).isEqualTo(1);
        p.act(PARCEL, parcel, "give").is(409);
        p.owner.put("/api/records/" + PARCEL + "/" + parcel, Map.of("version", 1, "values", Map.of("takenBy", "Her brother"))).ok();
        p.act(PARCEL, parcel, "give").ok();
        assertThat(p.state(PARCEL, parcel)).isEqualTo("GIVEN");
        assertThat(mails(p.email(tenant), "A parcel for you")).isEqualTo(1);
        p.act(PARCEL, parcel, "back").is(409);
        var found = Fill.add(p.owner, FOUND, Map.of("name", "Umbrella", "propertyId", p.house));
        p.act(FOUND, found, "return").is(409);
        p.act(FOUND, found, "away").ok();
    }

    @Test
    void theGateFindsAVehicleByAPartOfItsNumber() {
        var p = new PropertyDesk(signUp("Cars"));
        var pass = Fill.add(p.owner, PASS, Map.of("name", "AB-12 cde", "unitId", p.a, "space", "7"));
        p.owner.post("/api/records/" + PASS, Map.of("name", "ab12 CDE", "unitId", p.b)).is(422);
        var seen = p.owner.get("/api/property/vehicles?plate=b1 2C".replace(" ", "%20")).ok().body();
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).get("valid").asBoolean()).isTrue();
        assertThat(p.owner.get("/api/property/vehicles?plate=zz").ok().body()).isEmpty();
        p.act(PASS, pass, "end").ok();
        p.act(PASS, pass, "end").is(409);
        Fill.add(p.owner, PASS, Map.of("name", "AB12CDE", "unitId", p.b, "startsOn", TODAY.plusDays(1)));
    }

    @Test
    void aHallHasOnePartyAtATimeAndItsPriceComesWithTheBill() {
        var p = new PropertyDesk(signUp("Hall"));
        var ann = p.person("Ann");
        var hall = Fill.add(p.owner, HALL, with("name", "Room", "propertyId", p.house, "opens", "09:00", "closes", "22:00", "people", 30, "price", 20, "per", "HOUR"));
        p.owner.post("/api/records/" + HALL_BOOKING, booking(p, hall, ann, "08:00", "10:00")).is(422);
        p.owner.post("/api/records/" + HALL_BOOKING, booking(p, hall, ann, "12:00", "11:00")).is(422);
        var one = Fill.add(p.owner, HALL_BOOKING, booking(p, hall, ann, "10:00", "12:30"));
        assertThat(amount(p.values(HALL_BOOKING, one), "price")).isEqualByComparingTo("50");
        // Both may ask. The first yes counts.
        var two = Fill.add(p.owner, HALL_BOOKING, booking(p, hall, ann, "12:00", "13:00"));
        var next = Fill.add(p.owner, HALL_BOOKING, booking(p, hall, ann, "12:30", "13:00"));
        p.act(HALL_BOOKING, one, "book").ok();
        p.act(HALL_BOOKING, two, "book").is(409);
        p.act(HALL_BOOKING, next, "book").ok();
        assertThat(mails(p.email(ann), "Your booking")).isEqualTo(2);
        p.act(HALL_BOOKING, one, "charge").ok();
        p.act(HALL_BOOKING, one, "charge").is(409);
        assertThat(charged(ann)).isEqualByComparingTo("50");
        p.act(HALL_BOOKING, one, "cancel").ok();
        assertThat(charged(ann)).isEqualByComparingTo("0");
        p.act(HALL_BOOKING, two, "book").is(409);
        p.act(HALL_BOOKING, next, "cancel").ok();
        p.act(HALL_BOOKING, two, "book").ok();
    }
    private static Map<String, Object> booking(PropertyDesk p, String hall, String who, String starts, String ends) { return with("hallId", hall, "unitId", p.a, "contactId", who, "date", TODAY.plusDays(5), "starts", starts, "ends", ends); }
    private static java.math.BigDecimal charged(String contact) { return everything().sql("SELECT coalesce(sum(amount), 0) FROM property.charge WHERE contact_id = ?::uuid").param(contact).query(java.math.BigDecimal.class).single(); }

    @Test
    void regularWorkKeepsItsRhythmAndRemindsOnTheDay() {
        var p = new PropertyDesk(signUp("Duties"));
        var late = Fill.add(p.owner, DUTY, with("name", "Generator", "propertyId", p.house, "every", 1, "unit", "WEEK", "nextOn", TODAY.minusDays(7), "memberId", p.owner.me().get("userId").asString()));
        p.owner.daily();
        assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid").param(late).query(Long.class).single()).isEqualTo(1);
        p.act(DUTY, late, "done").ok();
        assertThat(p.values(DUTY, late).get("nextOn").asString()).isEqualTo(TODAY.plusDays(7).toString());
        assertThat(p.values(DUTY, late).get("lastOn").asString()).isEqualTo(TODAY.toString());
        // Done two days early uses up the day it was planned for.
        var early = Fill.add(p.owner, DUTY, with("name", "Stairs", "propertyId", p.house, "every", 3, "unit", "DAY", "nextOn", TODAY.plusDays(2)));
        p.act(DUTY, early, "done").ok();
        assertThat(p.values(DUTY, early).get("nextOn").asString()).isEqualTo(TODAY.plusDays(5).toString());
    }
}
