package com.modulyard.contacts.internal;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.MoveIn;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Headings are those that other business suites export, in two common styles. */
@Configuration
class MovingContacts {

    private static final Map<String, List<String>> ADDRESS = Map.of("addresses.line1", List.of("addresses.line2", "addresses.city", "addresses.division", "addresses.postcode", "addresses.countryCode"));
    private static final Map<String, String> YES = Map.of("0", "no", "0.0", "no", "false", "no", "no", "no", "", "", "*", "yes");
    private static final Map<String, String> KIND = Map.of("company", "ORGANISATION", "true", "ORGANISATION", "1", "ORGANISATION", "yes", "ORGANISATION", "partnership", "ORGANISATION",
            "proprietorship", "ORGANISATION", "individual", "PERSON", "*", "PERSON");

    @Bean
    MoveIn contactsMoveIn() {
        return MoveIn.of(Contacts.CONTACT, 10, "Customers, suppliers and people", "First, because invoices, orders and balances name them.",
                new MoveIn.From("SUITE.contacts", "Contacts", "In Contacts, choose the list view, mark all, then Actions, Export. Choose Name, Is a Company, Related Company, Job Position, Email, Phone, Tax ID, Reference, "
                        + "Street, Street2, City, State, Zip, Country, Customer Rank, Supplier Rank, Tags and Notes. Sort by Is a Company, so companies come before their people.",
                        MoveIn.columns("Name", "name", "Display Name", "name", "Complete Name", "name", "Is a Company", "kind", "is_company", "kind", "Company Type", "kind", "Related Company", "organisationId",
                                "parent_id", "organisationId", "Job Position", "jobTitle", "function", "jobTitle", "Email", "email", "Phone", "phone", "Mobile", "phone", "Tax ID", "taxNumber", "vat", "taxNumber",
                                "Customer Rank", "customer", "customer_rank", "customer", "Supplier Rank", "supplier", "supplier_rank", "supplier", "Tags", "tags", "category_id", "tags", "Notes", "notes", "comment", "notes",
                                "Street", "addresses.line1", "Street2", "addresses.line2", "Street 2", "addresses.line2", "City", "addresses.city", "State", "addresses.division", "state_id", "addresses.division",
                                "Zip", "addresses.postcode", "Country", "addresses.countryCode", "country_id", "addresses.countryCode", "Country Code", "addresses.countryCode"))
                        .values(Map.of("kind", KIND, "customer", YES, "supplier", YES)).fixed(Map.of("kind", "ORGANISATION", "addresses.purpose", "BILLING")).instead(ADDRESS),
                new MoveIn.From("SUITE.customers", "Customers", "Open Data Import, choose Customer, then Download Template with All Records. Choose Customer Name, Customer Type, Tax ID, Email Id, Mobile No, Customer Group and Billing Currency.",
                        MoveIn.columns("Customer Name", "name", "Customer Type", "kind", "Tax ID", "taxNumber", "Email Id", "email", "Mobile No", "phone", "Customer Group", "tags", "Billing Currency", "currencyCode",
                                "Disabled", "blocked", "Customer Details", "notes"))
                        .values(Map.of("kind", KIND, "blocked", YES)).fixed(Map.of("kind", "ORGANISATION", "customer", "yes")),
                new MoveIn.From("SUITE.suppliers", "Suppliers", "Open Data Import, choose Supplier, then Download Template with All Records. Choose Supplier Name, Supplier Type, Tax ID, Email Id, Mobile No, Supplier Group, Country and Billing Currency.",
                        MoveIn.columns("Supplier Name", "name", "Supplier Type", "kind", "Tax ID", "taxNumber", "Email Id", "email", "Mobile No", "phone", "Supplier Group", "tags", "Billing Currency", "currencyCode",
                                "Disabled", "blocked", "Supplier Details", "notes", "Country", "addresses.countryCode"))
                        .values(Map.of("kind", KIND, "blocked", YES)).fixed(Map.of("kind", "ORGANISATION", "supplier", "yes", "addresses.purpose", "BILLING")).instead(ADDRESS));
    }
}
