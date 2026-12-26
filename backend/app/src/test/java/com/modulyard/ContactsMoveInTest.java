package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ContactsMoveInTest extends IntegrationTest {

    private static final String CONTACT = "contacts.contact";
    @Autowired JobWorker worker;

    @Test
    void contactsComeFromAnotherSuiteWithTheirAddressAndCompany() {
        var owner = signUp("Owner");
        var desk = new MoveDesk(owner, worker);
        var file = desk.upload(CONTACT, """
                Name,Is a Company,Related Company,Job Position,Email,Phone,Tax ID,Street,City,Country,Customer Rank,Supplier Rank,Notes
                Corner Cafe,True,,,hello@corner.test,+44 20 7946 0000,GB123,1 High Street,London,United Kingdom,3,0,<p>Pays late.<br>Ask &amp; wait</p>
                Ada,False,Corner Cafe,Buyer,ada@corner.test,,,,Dhaka,Bangladesh,0,0,
                Lost,False,No such company,,,,,,,,0,0,
                """);
        assertThat(file.get("source").asString()).isEqualTo("SUITE.contacts");
        var done = desk.bring(file, Map.of());
        assertThat(done.get("added").asInt()).isEqualTo(2);
        assertThat(done.get("problems").toString()).contains("No such company").contains("was not found");

        var cafe = desk.one(CONTACT, "Corner Cafe").get("values");
        assertThat(cafe.get("kind").asString()).isEqualTo("ORGANISATION");
        assertThat(cafe.get("customer").asBoolean()).isTrue();
        assertThat(cafe.get("supplier").asBoolean()).isFalse();
        assertThat(cafe.get("notes").asString()).isEqualTo("Pays late.\nAsk & wait");
        var address = cafe.get("addresses").get(0);
        assertThat(address.get("line1").asString()).isEqualTo("1 High Street");
        assertThat(address.get("countryCode").asString()).isEqualTo("GB");
        assertThat(address.get("purpose").asString()).isEqualTo("BILLING");
        var ada = desk.one(CONTACT, "Ada");
        assertThat(ada.get("values").get("kind").asString()).isEqualTo("PERSON");
        assertThat(ada.toString()).contains("Corner Cafe");
        // The town stands in for a missing street.
        assertThat(ada.get("values").get("addresses").get(0).get("line1").asString()).isEqualTo("Dhaka");
    }

    @Test
    void customersAndSuppliersInTwoFilesAreToldApartAndOurOwnFilesStayOurs() {
        var owner = signUp("Owner");
        var desk = new MoveDesk(owner, worker);
        desk.bring(desk.upload(CONTACT, "ID,Customer Name,Customer Type,Customer Group,Mobile No\nCUST-1,Green Shop,Company,Retail,01711000000\n"), Map.of());
        var suppliers = desk.upload(CONTACT, "ID,Supplier Name,Supplier Type,Country\nSUP-1,Tea Garden,Company,Bangladesh\n");
        assertThat(suppliers.get("source").asString()).isEqualTo("SUITE.suppliers");
        desk.bring(suppliers, Map.of("tags", "Moved"));
        assertThat(desk.one(CONTACT, "Green Shop").get("values").get("customer").asBoolean()).isTrue();
        var tea = desk.one(CONTACT, "Tea Garden").get("values");
        assertThat(tea.get("supplier").asBoolean()).isTrue();
        assertThat(tea.get("customer").asBoolean()).isFalse();
        assertThat(tea.get("tags").toString()).contains("Moved");

        var own = desk.upload(CONTACT, "Name,Kind,Email\nPlain,Person,a@b.test\n");
        assertThat(own.get("source").isNull()).isTrue();
        assertThat(owner.get("/api/move-in").ok().body().toString()).contains("SUITE.customers");
        assertThat(owner.post("/api/imports/run/" + own.get("id").asString() + "/start", Map.of("mapping", Map.of("0", "name"), "fixed", Map.of("mergedIntoId", "x"))).status()).isEqualTo(422);
    }
}
