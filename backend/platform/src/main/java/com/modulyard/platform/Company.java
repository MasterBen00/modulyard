package com.modulyard.platform;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Currency;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronization;

/** The current company's settings, and text written the way it likes. */
public record Company(UUID id, String name, String countryCode, String currencyCode, ZoneId timeZone, String numberFormat,
        String dateFormat, int financialYearMonth, String brandColor, String printDetails, String printFooter, String printLayout) {

    @Component
    public static class Current {
        private final DSLContext db;

        Current(DSLContext db) {
            this.db = db;
        }

        /** Read once in each transaction, so a loop over many rows can ask again and again. */
        @Transactional(readOnly = true)
        public Company get() {
            var id = Actor.current().requireCompany();
            if (!TransactionSynchronizationManager.isSynchronizationActive()) return read(id);
            for (var s : TransactionSynchronizationManager.getSynchronizations()) if (s instanceof Known known && known.of == this) return known.companies.computeIfAbsent(id, this::read);
            var known = new Known(this, new HashMap<>());
            TransactionSynchronizationManager.registerSynchronization(known);
            return known.companies.computeIfAbsent(id, this::read);
        }

        /** For code that has just changed the company's settings and goes on in the same transaction. */
        public static void changed() {
            if (TransactionSynchronizationManager.isSynchronizationActive())
                for (var s : TransactionSynchronizationManager.getSynchronizations()) if (s instanceof Known known) known.companies.clear();
        }

        private record Known(Current of, Map<UUID, Company> companies) implements TransactionSynchronization {}

        private Company read(UUID id) {
            return db.resultQuery("""
                    SELECT id, name, country_code, currency_code, time_zone, number_format, date_format, financial_year_month,
                           brand_color, print_details, print_footer, print_layout FROM platform.company WHERE id = ?::uuid
                    """, id).fetchSingle(r -> new Company(r.get(0, UUID.class), r.get(1, String.class),
                            r.get(2, String.class), r.get(3, String.class), ZoneId.of(r.get(4, String.class)), r.get(5, String.class),
                            r.get(6, String.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, String.class),
                            r.get(10, String.class), r.get(11, String.class)));
        }
    }

    /** The first day of the financial year that this day is in. */
    public LocalDate yearStart(LocalDate day) {
        var start = LocalDate.of(day.getYear(), financialYearMonth, 1);
        return start.isAfter(day) ? start.minusYears(1) : start;
    }

    public LocalDate today() {
        return Today.in(timeZone);
    }

    public String date(LocalDate date) {
        return date.format(DateTimeFormatter.ofPattern(dateFormat, Locale.ENGLISH));
    }

    public String moment(OffsetDateTime moment) {
        var local = moment.atZoneSameInstant(timeZone);
        return date(local.toLocalDate()) + ", " + local.format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    /** The number of digits after the point for a currency, such as 2 for BDT and 0 for JPY. */
    public static int decimals(String currency) {
        return Math.max(Currency.getInstance(currency).getDefaultFractionDigits(), 0);
    }

    public String money(BigDecimal amount) {
        return money(amount, currencyCode);
    }

    public String money(BigDecimal amount, String currency) {
        return group(amount.setScale(decimals(currency), RoundingMode.HALF_UP).toPlainString());
    }

    public String number(BigDecimal number) {
        return group(number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString());
    }

    /** 12345678 becomes 12,345,678 or 1,23,45,678. */
    private String group(String plain) {
        var parts = plain.replace("-", "").split("\\.");
        var pattern = numberFormat.equals("south_asian") ? "(?<=\\d)(?=(\\d\\d)*\\d{3}$)" : "(?<=\\d)(?=(\\d{3})+$)";
        return (plain.startsWith("-") ? "-" : "") + parts[0].replaceAll(pattern, ",") + (parts.length > 1 ? "." + parts[1] : "");
    }
}
