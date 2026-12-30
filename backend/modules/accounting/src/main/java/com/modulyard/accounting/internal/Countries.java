package com.modulyard.accounting.internal;

import com.modulyard.accounting.internal.Charts.Chart;
import com.modulyard.accounting.internal.Charts.Tax;
import com.modulyard.accounting.internal.Charts.Withholding;
import com.modulyard.accounting.internal.Charts.Words;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Starting points for India, the United Kingdom, the United States and the European Union, read on 30 December 2026. No accountant has checked them. */
final class Countries {

    private Countries() {}

    private static final String UNCHECKED = " No accountant has checked this.";

    private static final Chart INDIA = new Chart("india", "India", "IN",
            Charts.accounts(new Words("GST", "TDS withheld by customers", "TDS withheld from suppliers", "Mobile wallet (UPI)", "Owner's capital")),
            // Inside a state half goes to the centre and half to the state. The name says so on the invoice.
            Stream.concat(Stream.of("5", "18", "40").flatMap(p -> Stream.of(new Tax("GST " + p + "% (CGST " + half(p) + "% + SGST " + half(p) + "%)", p, true), new Tax("IGST " + p + "%, to another state", p, true))),
                    Stream.of(new Tax("Export or SEZ, zero-rated", "0", true), new Tax("GST exempt", "0", false))).toList(),
            "PwC Worldwide Tax Summaries, India, Other taxes: https://taxsummaries.pwc.com/india/corporate/other-taxes. Gold, silver and precious stones have rates of their own." + UNCHECKED, "2025-09-22",
            List.of(new Withholding("TDS, contract with a company", "2", false), new Withholding("TDS, contract with a person or HUF", "1", false), new Withholding("TDS, professional service", "10", false),
                    new Withholding("TDS, technical service", "2", false), new Withholding("TDS, commission", "2", false), new Withholding("TDS, rent of land or building", "10", false), new Withholding("TDS, rent of machines", "2", false)),
            "PwC Worldwide Tax Summaries, India, Withholding taxes: https://taxsummaries.pwc.com/india/corporate/withholding-taxes. Each counts only above a yearly amount, and a supplier without a PAN has a higher rate." + UNCHECKED, "2026-04-01");

    private static final Chart UNITED_KINGDOM = new Chart("united_kingdom", "United Kingdom", "GB",
            Charts.accounts(new Words("VAT", "CIS tax taken by customers", "CIS tax taken from subcontractors", "Online wallet", "Share capital")),
            List.of(new Tax("VAT 20%", "20", true), new Tax("VAT 5%", "5", true), new Tax("VAT zero-rated", "0", true), new Tax("VAT exempt", "0", false)),
            "GOV.UK, VAT rates: https://www.gov.uk/vat-rates." + UNCHECKED, "2011-01-04",
            List.of(new Withholding("CIS, registered subcontractor", "20", false), new Withholding("CIS, unregistered subcontractor", "30", false)),
            "GOV.UK, Construction Industry Scheme: https://www.gov.uk/what-you-must-do-as-a-cis-contractor/make-deductions-and-pay-subcontractors. It does not count for materials." + UNCHECKED, "2026-04-06");

    /** There is no sales tax for the whole country. Each state, and often each town, has its own. */
    private static final Chart UNITED_STATES = new Chart("united_states", "United States", "US",
            Charts.accounts(new Words("Sales tax", "Tax withheld by customers", "Backup withholding from suppliers", "Online wallet", "Owner's equity")),
            List.of(new Tax("No sales tax", "0", true)),
            "There is no sales tax for the whole country. Add the rates of the places where you must collect it, from the tax office of each state." + UNCHECKED, "2020-01-01",
            List.of(new Withholding("Backup withholding", "24", false)),
            "IRS, backup withholding: https://www.irs.gov/businesses/small-businesses-self-employed/backup-withholding." + UNCHECKED, "2026-01-01");

    /** Code, name, standard rate and the lower rates. Rates for single regions, such as Madeira, are left out. */
    private static final List<String> EUROPEAN_UNION = List.of(
            "AT Austria 20 10,13", "BE Belgium 21 6,12", "BG Bulgaria 20 9", "CY Cyprus 19 5,9,3",
            "CZ Czechia 21 12", "DE Germany 19 7", "DK Denmark 25", "EE Estonia 24 9",
            "GR Greece 24 6,13,17,4", "ES Spain 21 10,4", "FI Finland 25.5 10,13.5", "FR France 20 5.5,10,2.1",
            "HR Croatia 25 5,13", "HU Hungary 27 5,18", "IE Ireland 23 9,13.5", "IT Italy 22 5,10,4",
            "LT Lithuania 21 5,12", "LU Luxembourg 17 8,3,14", "LV Latvia 21 5,12", "MT Malta 18 5,7,12",
            "NL Netherlands 21 9", "PL Poland 23 5,8", "PT Portugal 23 6,13", "RO Romania 21 11",
            "SE Sweden 25 6,12", "SI Slovenia 22 5,9.5", "SK Slovakia 23 5,19");

    static final List<Chart> ALL = Stream.concat(Stream.of(INDIA, UNITED_KINGDOM, UNITED_STATES), EUROPEAN_UNION.stream().map(Countries::european)).toList();

    private static Chart european(String line) {
        var part = line.split(" ");
        var taxes = new ArrayList<Tax>();
        taxes.add(new Tax("VAT " + part[2] + "%", part[2], true));
        if (part.length > 3) for (var lower : part[3].split(",")) taxes.add(new Tax("VAT " + lower + "%", lower, true));
        taxes.add(new Tax("Sale to a business in another EU country", "0", true));
        taxes.add(new Tax("Export outside the EU", "0", true));
        taxes.add(new Tax("VAT exempt", "0", false));
        return new Chart("eu_" + part[0].toLowerCase(java.util.Locale.ROOT), part[1], part[0], Charts.accounts(new Words("VAT", "Tax withheld by customers", "Tax withheld from suppliers", "Online wallet", "Share capital")), taxes,
                "European Union, Your Europe, VAT rates, last checked there on 13 July 2026: https://europa.eu/youreurope/business/taxation/vat/vat-rules-rates/index_en.htm. Which goods have a lower rate is for you to check." + UNCHECKED, "2026-07-13",
                List.of(), null, null);
    }

    private static String half(String percent) { return new java.math.BigDecimal(percent).divide(java.math.BigDecimal.TWO).stripTrailingZeros().toPlainString(); }
}
