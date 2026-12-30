package com.modulyard;

import static com.modulyard.DeliveryDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** A parcel that is booked through a connected courier service, here the practice one. */
class CourierBookingTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static Map<String, Object> ask(String postcode, Object weight) { return with("to", with("name", "Rima Das", "street", "House 1", "town", "Dhaka", "postcode", postcode, "country", "bd"), "weight", weight); }
    private void connect(Browser owner) { owner.post("/api/connections", Map.of("connector", "fake-courier", "settings", Map.of("account", "a", "key", "k"))).ok(); }
    private static String at(String job, String path) { return "/api/delivery/jobs/" + job + "/" + path; }
    private static JsonNode trip(DeliveryDesk d, String job) { return d.owner.get(at(job, "couriers")).ok().body().get("trips").path(0); }
    private static String state(DeliveryDesk d, String job) { return d.text(job, "state"); }

    /** @return the shipment */
    private String book(DeliveryDesk d, String job, String postcode) {
        var prices = d.owner.post(at(job, "courier-prices"), ask(postcode, 2)).ok().body();
        var rate = prices.get("rates").get(0);
        d.owner.post(at(job, "courier-booking"), with("shipment", prices.get("shipment").asString(), "rate", rate.get("id").asString(), "courier", rate.get("courier").asString(), "service", rate.get("service").asString(), "price", 700)).ok();
        return prices.get("shipment").asString();
    }

    private void says(DeliveryDesk d, String id, String shipment, String state, String text) {
        var address = d.owner.get("/api/connections").ok().body().get("connections").findValuesAsString("incoming").getFirst();
        assertThat(ConnectionsTest.send(port, address, "k", "{\"id\":\"" + id + "\",\"operation\":\"parcel\",\"shipment\":\"" + shipment + "\",\"state\":\"" + state + "\",\"text\":\"" + text + "\"}", 0)).isEqualTo(200);
        worker.runWaiting();
    }

    @Test
    void aLabelIsBoughtAndTheCourierSaysWhenItArrived() {
        var d = new DeliveryDesk(signUp("Booked"));
        var job = d.job("weight", 2);
        assertThat(d.owner.get(at(job, "couriers")).ok().body().get("canBook").asBoolean()).isFalse();
        connect(d.owner);
        assertThat(d.owner.get(at(job, "couriers")).ok().body().get("canBook").asBoolean()).isTrue();
        assertThat(d.owner.get(at(job, "courier-booking")).ok().body().get("to").get("street").asString()).isEqualTo("House 1, Road 2, Banani");
        d.owner.post(at(job, "courier-prices"), ask("1213", 0)).is(422);
        var prices = d.owner.post(at(job, "courier-prices"), ask("1213", 2)).ok().body();
        assertThat(prices.get("rates").findValuesAsString("courier")).containsExactly("Practice Post", "Practice Express");
        assertThat(prices.get("rates").get(0).get("ours").asBoolean()).as("dollars in a company with another currency").isFalse();
        d.owner.post(at(job, "courier-booking"), with("shipment", "x", "rate", "slow", "courier", "Practice Post")).is(422);

        var shipment = book(d, job, "1213");
        assertThat(state(d, job)).isEqualTo("OUT");
        assertThat(trip(d, job).get("booked").asString()).isEqualTo("ASKED");
        d.owner.post(at(job, "courier-booking/cancel"), Map.of()).is(409);
        worker.runWaiting();
        var trip = trip(d, job);
        assertThat(trip.get("booked").asString()).isEqualTo("BOOKED");
        assertThat(trip.get("number").asString()).startsWith("PR");
        assertThat(trip.get("link").asString()).isEqualTo("https://practice.example/track");
        assertThat(new BigDecimal(trip.get("price").asString())).isEqualByComparingTo("700");
        var label = d.owner.download("GET", at(job, "courier-label"), null);
        assertThat(label.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(label.body()).startsWith(0x89, 'P', 'N', 'G');

        d.owner.post(at(job, "courier-booking/look"), Map.of()).ok();
        assertThat(trip(d, job).get("heard").asString()).isEqualTo("On its way");
        says(d, "m1", shipment, "PROBLEM", "The courier could not deliver it");
        assertThat(trip(d, job).get("problem").asBoolean()).isTrue();
        assertThat(state(d, job)).isEqualTo("OUT");
        says(d, "m2", shipment, "DONE", "Delivered");
        assertThat(state(d, job)).isEqualTo("DONE");
        // What comes late changes nothing.
        says(d, "m3", shipment, "ON_WAY", "On its way");
        assertThat(state(d, job)).isEqualTo("DONE");
        assertThat(trip(d, job).get("heard").asString()).isEqualTo("Delivered");
    }

    @Test
    void aRefusedOrCancelledLabelFreesTheParcel() {
        var d = new DeliveryDesk(signUp("Free again"));
        connect(d.owner);
        var refused = d.job();
        book(d, refused, "1000");
        worker.runWaiting();
        assertThat(state(d, refused)).isEqualTo("NEW");
        assertThat(d.owner.get(at(refused, "couriers")).ok().body().get("trips").size()).isZero();
        book(d, refused, "1213");
        worker.runWaiting();
        d.owner.post(at(refused, "courier-booking/cancel"), Map.of()).ok();
        worker.runWaiting();
        assertThat(state(d, refused)).isEqualTo("NEW");

        var kept = d.job();
        book(d, kept, "777");
        worker.runWaiting();
        d.owner.post(at(kept, "courier-booking/cancel"), Map.of()).ok();
        worker.runWaiting();
        assertThat(trip(d, kept).get("booked").asString()).isEqualTo("BOOKED");
        assertThat(state(d, kept)).isEqualTo("OUT");
        assertThat(IntegrationTest.everything().sql("SELECT count(*)::int FROM delivery.courier WHERE company_id = ?").param(d.owner.companyId()).query(Integer.class).single()).as("one card for each courier").isEqualTo(1);
    }

    @Test
    void whatCannotBeBookedIsRefusedBeforeAnythingIsBought() {
        var d = new DeliveryDesk(signUp("Not booked"));
        connect(d.owner);
        d.owner.post(at(d.job("cashDue", 50), "courier-prices"), ask("1213", 2)).is(409);
        d.owner.post(at(d.job("kind", "COLLECT"), "courier-prices"), ask("1213", 2)).is(409);
        var job = d.job();
        addMember(d.owner, "Staff").post(at(job, "courier-prices"), ask("1213", 2)).is(403);
        var other = new DeliveryDesk(signUp("Stranger"));
        other.owner.post(at(job, "courier-prices"), ask("1213", 2)).is(404);
        other.owner.get(at(job, "courier-label")).is(404);
        d.owner.get(at(job, "courier-label")).is(404);
        var shipment = book(d, job, "1213");
        d.owner.post(at(d.job(), "courier-booking"), with("shipment", shipment, "rate", "slow", "courier", "Practice Post", "price", 1)).is(409);
        assertThat(List.of(state(d, job))).containsExactly("OUT");
    }
}
