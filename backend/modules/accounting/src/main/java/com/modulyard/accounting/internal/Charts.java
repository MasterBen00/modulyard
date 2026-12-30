package com.modulyard.accounting.internal;

import java.util.List;

/**
 * Ready-made charts of accounts. Tax rates carry the day they start and where they were published, so a business can check them.
 */
final class Charts {

    private Charts() {}

    record Account(String code, String name, String kind, String role) {}
    record Tax(String name, String percent, boolean claimable) {}
    record Withholding(String name, String percent, boolean withTax) {}
    /** @param country the one it is meant for, or null */
    record Chart(String key, String title, String country, List<Account> accounts, List<Tax> taxes, String taxSource, String taxFrom, List<Withholding> withholdings, String withholdingSource, String withholdingFrom) {}

    /** What a few accounts are called in a country. */
    record Words(String tax, String fromUs, String byUs, String wallet, String capital) {}

    private static Account a(String code, String name, String kind, String... role) {
        return new Account(code, name, kind, role.length == 0 ? null : role[0]);
    }

    static List<Account> accounts(Words words) {
        var tax = words.tax();
        return List.of(
                a("1000", "Cash", "BANK", "CASH"), a("1010", "Petty cash", "BANK"), a("1020", "Bank account", "BANK", "BANK"), a("1030", words.wallet(), "BANK"),
                a("1100", "Customers", "RECEIVABLE", "RECEIVABLE"),
                a("1200", "Deposits and prepayments", "CURRENT_ASSET"), a("1210", tax + " paid on purchases", "CURRENT_ASSET", "TAX_IN"),
                a("1220", words.fromUs(), "CURRENT_ASSET", "WITHHELD_FROM_US"),
                a("1500", "Furniture and equipment", "FIXED_ASSET"), a("1510", "Vehicles", "FIXED_ASSET"), a("1590", "Accumulated depreciation", "FIXED_ASSET"),
                a("2000", "Suppliers", "PAYABLE", "PAYABLE"), a("2100", tax + " charged on sales", "CURRENT_LIABILITY", "TAX_OUT"),
                a("2110", words.byUs(), "CURRENT_LIABILITY", "WITHHELD_BY_US"),
                a("2200", "Costs not yet billed", "CURRENT_LIABILITY"), a("2500", "Loans", "LONG_LIABILITY"),
                a("3000", words.capital(), "EQUITY"), a("3100", "Owner's drawings", "EQUITY"), a("3900", "Opening balances", "EQUITY", "OPENING"),
                a("4000", "Sales", "INCOME", "SALES"), a("4900", "Other income", "OTHER_INCOME"),
                a("5000", "Purchases", "COST_OF_SALES", "PURCHASES"), a("5100", "Freight and delivery in", "COST_OF_SALES"),
                a("6000", "Salaries", "EXPENSE"), a("6100", "Rent", "EXPENSE"), a("6200", "Electricity, water and gas", "EXPENSE"), a("6300", "Phone and internet", "EXPENSE"),
                a("6400", "Travel", "EXPENSE"), a("6500", "Office supplies", "EXPENSE"), a("6600", "Marketing", "EXPENSE"), a("6700", "Repairs", "EXPENSE"),
                a("6800", "Professional fees", "EXPENSE"), a("6900", "Bank charges", "EXPENSE", "BANK_FEES"), a("6950", "Depreciation", "EXPENSE"),
                a("6990", "Rounding differences", "EXPENSE", "ROUNDING"));
    }

    private static final List<Chart> OWN = List.of(
            new Chart("general", "General", null, accounts(new Words("Tax", "Tax withheld by customers", "Tax withheld from suppliers", "Mobile wallet", "Owner's capital")), List.of(), null, null, List.of(), null, null),
            // Standard and reduced VAT rates, and the rule that input tax can be claimed only at the standard or zero rate.
            // The services list is not here: rates differ by service, so each business adds the ones it uses.
            new Chart("bangladesh", "Bangladesh", "BD", accounts(new Words("VAT", "Advance income tax (withheld by customers)", "Income tax withheld from suppliers (TDS)", "Mobile wallet (bKash, Nagad)", "Share capital")),
                    List.of(new Tax("VAT 15%", "15", true), new Tax("VAT 10%", "10", false), new Tax("VAT 7.5%", "7.5", false), new Tax("VAT 5%", "5", false),
                            new Tax("Zero-rated export", "0", true), new Tax("VAT exempt", "0", false)),
                    "PwC Worldwide Tax Summaries, Bangladesh, Other taxes, reviewed 16 December 2026: https://taxsummaries.pwc.com/bangladesh/corporate/other-taxes", "2026-07-01",
                    List.of(new Withholding("Contract or supply, general", "5", false), new Withholding("Professional service, individual", "15", false),
                            new Withholding("Professional service, company", "7.5", false), new Withholding("Transport and car rental", "2", false), new Withholding("Rent", "10", false)),
                    "PwC Worldwide Tax Summaries, Bangladesh, Withholding taxes, reviewed 16 December 2026: https://taxsummaries.pwc.com/bangladesh/corporate/withholding-taxes", "2026-07-01"));

    static final List<Chart> ALL = java.util.stream.Stream.concat(OWN.stream(), Countries.ALL.stream()).toList();

    /** The one made for this country, or the general one. */
    static Chart forCountry(String country) { return ALL.stream().filter(c -> country.equals(c.country())).findFirst().orElse(OWN.getFirst()); }
}
