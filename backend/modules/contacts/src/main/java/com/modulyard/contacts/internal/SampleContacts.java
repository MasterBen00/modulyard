package com.modulyard.contacts.internal;

import static com.modulyard.contacts.Contacts.CONTACT;

import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Invented people and businesses for local work. */
@Component
class SampleContacts implements SampleData.Part {

    private final Records records;

    SampleContacts(Records records) {
        this.records = records;
    }

    @Override public int order() { return 10; }

    @Override
    public void load(String company) {
        boolean wholesale = company.startsWith("Harbour");
        var first = organisation(wholesale ? "Karim Traders" : "Oak and Ash Cafe", true, false, List.of("Regular"), wholesale ? "Chattogram" : "Leeds");
        organisation(wholesale ? "Meghna Stores" : "Northside Gym", true, false, List.of("New"), wholesale ? "Cumilla" : "York");
        organisation(wholesale ? "Padma Packaging" : "Paperworks Printing", false, true, List.of("Packaging"), wholesale ? "Dhaka" : "Bradford");
        records.create(CONTACT, Map.of("name", wholesale ? "Nadia Karim" : "Alex Turner", "kind", "PERSON", "organisationId", first, "jobTitle", "Buyer", "email", "buyer@example.test"));
    }

    private java.util.UUID organisation(String name, boolean customer, boolean supplier, List<String> tags, String city) {
        return records.create(CONTACT, Map.of("name", name, "kind", "ORGANISATION", "customer", customer, "supplier", supplier, "tags", tags, "paymentDays", 30,
                "email", name.toLowerCase(java.util.Locale.ROOT).replace(' ', '.') + "@example.test",
                "addresses", List.of(Map.of("purpose", "BILLING", "line1", "12 Market Road", "city", city))));
    }
}
