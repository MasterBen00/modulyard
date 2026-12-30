package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A company in another country starts with names, rates and leave that fit it. */
class CountriesTest extends IntegrationTest {

    private Browser in(String country, String currency, String zone) {
        var browser = new Browser();
        browser.email = newEmail();
        browser.post("/api/auth/sign-up", Map.of("name", "Owner", "email", browser.email, "password", PASSWORD, "companyName", "From " + country, "countryCode", country, "currencyCode", currency, "timeZone", zone)).ok();
        return browser;
    }

    private static String rates(Browser owner) {
        return String.join(", ", everything().sql("SELECT g.name || '=' || r.percent FROM catalogue.tax_group g JOIN catalogue.tax_rate r ON r.parent_id = g.id WHERE g.company_id = ? ORDER BY g.id").param(owner.companyId()).query(String.class).list());
    }

    private static Map<String, Object> week(List<String> days) { return Map.of("startsOn", "2026-01-01", "shiftStarts", "09:00", "shiftEnds", "17:30", "breakMinutes", 30, "workDays", days); }
    private static final List<String> FIVE = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY");

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "IN | INR | Asia/Kolkata | india | GST 18% (CGST 9% + SGST 9%)=18",
            "GB | GBP | Europe/London | united_kingdom | VAT 5%=5",
            "US | USD | America/New_York | united_states | No sales tax=0",
            "DE | EUR | Europe/Berlin | eu_de | VAT 19%=19, VAT 7%=7",
            "GR | EUR | Europe/Athens | eu_gr | VAT 24%=24",
            "DK | DKK | Europe/Copenhagen | eu_dk | VAT 25%=25"})
    void accountingStartsWithTheRatesOfTheCountry(String country, String currency, String zone, String key, String rate) {
        var owner = in(country, currency, zone);
        var offered = owner.get("/api/accounting/settings").ok().body();
        assertThat(offered.get("suggested").asString()).isEqualTo(key);
        for (var t : offered.get("templates")) if (t.get("key").asString().equals(key)) assertThat(t.get("taxSource").asString()).contains("No accountant has checked this");
        owner.post("/api/accounting/setup", Map.of("template", key)).ok();
        assertThat(rates(owner)).contains(rate);
        // An invoice can be posted with what was made.
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Buyer", "kind", "PERSON", "customer", true));
        var invoice = Fill.add(owner, "accounting.invoice", Map.of("contactId", customer, "date", "2027-01-05", "lines", List.of(Map.of("description", "Work", "price", 100))));
        owner.post("/api/records/accounting.invoice/" + invoice + "/actions/post").ok();
    }

    @Test
    void everyCountryOfTheUnionIsThere() {
        var templates = signUp("Elsewhere").get("/api/accounting/settings").ok().body().get("templates");
        assertThat(java.util.stream.StreamSupport.stream(templates.spliterator(), false).filter(t -> t.get("key").asString().startsWith("eu_"))).hasSize(27);
    }

    @Test
    void leaveStartsWithTheLeastOfTheLaw() {
        var london = in("GB", "GBP", "Europe/London");
        london.post("/api/hr/start", week(List.of())).is(422);
        london.post("/api/hr/start", week(FIVE)).ok();
        london.post("/api/hr/start", week(FIVE)).is(409);
        assertThat(balance(london)).isEqualTo("28");
        var berlin = in("DE", "EUR", "Europe/Berlin");
        berlin.post("/api/hr/start", week(FIVE.subList(0, 3))).ok();
        assertThat(balance(berlin)).isEqualTo("12");
        // Nothing before a year of work, then by the days worked.
        var delhi = in("IN", "INR", "Asia/Kolkata");
        delhi.post("/api/hr/start", week(FIVE)).ok();
        assertThat(balance(delhi)).isEqualTo("0");
        var york = in("US", "USD", "America/New_York");
        york.post("/api/hr/start", week(FIVE)).ok();
        assertThat(york.post("/api/records/hr.leave_type/find", Map.of()).ok().body().get("total").asInt()).isZero();
        assertThat(signUp("Dhaka").get("/api/hr/start").ok().body().get("law").isNull()).isTrue();
    }

    private static String balance(Browser owner) {
        var person = Fill.add(owner, "hr.employee", Map.of("name", "Ada", "joinedOn", "2026-01-01"));
        return owner.get("/api/hr/people/" + person + "/balances?on=2026-01-01").ok().body().get(0).get("balance").asString();
    }
}
