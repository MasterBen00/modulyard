package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** What the help desk knows counts for the health of a customer in the CRM. */
class CustomerSignsTest extends IntegrationTest {

    @Test
    void anOpenComplaintCountsAgainstTheHealthOfACustomer() {
        var owner = signUp("Signs");
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Big buyer", "kind", "ORGANISATION", "email", newEmail()));
        var care = Fill.add(owner, "crm.care", Map.of("contactId", customer, "feeling", "GOOD"));
        var path = "/api/m/crm/care/" + care;
        assertThat(owner.get(path).ok().body().get("score").asInt()).isEqualTo(100);
        Fill.add(owner, "helpdesk.ticket", Map.of("subject", "It broke again", "kind", "COMPLAINT", "contactId", customer));
        var view = owner.get(path).ok().body();
        assertThat(view.get("score").asInt()).isEqualTo(85);
        assertThat(view.get("reasons").get(0).get("text").asString()).isEqualTo("A complaint is open");

        // Somebody who may not see tickets sees that there is something, but not what.
        owner.post("/api/roles", Map.of("name", "Carer", "permissions", Map.of("crm.care.view", "ALL"))).ok();
        var carer = addMember(owner, "Carer");
        view = carer.get(path).ok().body();
        assertThat(view.get("score").asInt()).isEqualTo(85);
        assertThat(view.get("reasons").get(0).get("text").asString()).isEqualTo("Something you may not see");
    }
}
