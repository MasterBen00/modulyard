package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.property.internal.Charges.Step;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Rent that grows with what a shop sells. The tenant tells the sales of whole months, and the part above the free amount is charged. */
@Configuration(proxyBeanMethods = false)
class ShopRent {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Charges charges;
    private final Company.Current companies;

    ShopRent(DSLContext db, ObjectProvider<Records> records, Charges charges, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.charges = charges;
        this.companies = companies;
    }

    @Bean
    RecordType propertyShopSales() {
        return new RecordType(SHOP_SALES, "Sales of a shop", "Sales of shops", "property.shop_sales", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("leaseId", "Lease", LEASE).asRequired(), Field.of("fromDate", "First day", Kind.DATE).asRequired(),
                Field.of("toDate", "Last day", Kind.DATE).asRequired(), Field.of("sales", "Sold in this time", Kind.MONEY).asRequired(), Field.of("rent", "Rent on it", Kind.MONEY).asReadOnly(), Field.choice("state", "State", "OPEN", "Not charged", "CHARGED", "Charged").asReadOnly(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).sortedBy("-fromDate").beforeSave(this::check)
                .beforeArchive(r -> { if (r.is("state", "CHARGED")) throw Problem.conflict("Take the charge back first."); })
                .lockedWhen(r -> r.is("state", "CHARGED") ? Optional.of("It is charged. Take the charge back to correct it.") : Optional.empty())
                .action(new Action("charge", "Charge", SHOP_SALES + ".edit", false, r -> r.is("state", "OPEN") && !r.archived(), this::charge)).action(new Action("back", "Take the charge back", SHOP_SALES + ".edit", true, r -> r.is("state", "CHARGED"), this::back));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "OPEN");
        if (d.number("sales") != null && d.number("sales").signum() < 0) d.problem("sales", "This cannot be below zero.");
        var from = d.date("fromDate");
        var to = d.date("toDate");
        if (d.link("leaseId") == null || from == null || to == null || d.number("sales") == null) return;
        if (from.getDayOfMonth() != 1) d.problem("fromDate", "Start with the first day of a month.");
        if (!to.equals(YearMonth.from(to).atEndOfMonth()) || to.isBefore(from)) d.problem("toDate", "End with the last day of a month.");
        // Two people who enter the same months wait for each other.
        var lease = db.fetchSingle("SELECT number, sales_percent, sales_free, starts_on, coalesce(last_on, ends_on), state FROM property.lease WHERE id = ?::uuid FOR NO KEY UPDATE", d.link("leaseId"));
        var percent = lease.get(1, BigDecimal.class);
        if (percent == null) d.problem("leaseId", "This lease has no rent on sales.");
        if (List.of("DRAFT", "CANCELLED").contains(lease.get(5, String.class))) d.problem("leaseId", "This lease is not running.");
        if (to.isBefore(lease.get(3, java.time.LocalDate.class)) || lease.get(4) != null && from.isAfter(lease.get(4, java.time.LocalDate.class))) d.problem("fromDate", "The lease does not run in this time.");
        if (db.fetchOne("SELECT 1 FROM property.shop_sales WHERE lease_id = ?::uuid AND from_date <= ?::date AND to_date >= ?::date AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL LIMIT 1", d.link("leaseId"), to, from, d.before() == null ? null : d.before().id()) != null)
            d.problem("fromDate", "Some of these months are entered already.");
        if (!d.problems().isEmpty()) return;
        d.set("rent", d.number("sales").subtract(free(lease.get(2, BigDecimal.class), from, to)).max(BigDecimal.ZERO).multiply(percent).movePointLeft(2).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP));
        d.set("name", lease.get(0) + ", " + YearMonth.from(from) + (YearMonth.from(from).equals(YearMonth.from(to)) ? "" : " to " + YearMonth.from(to)));
    }

    private static BigDecimal free(BigDecimal month, java.time.LocalDate from, java.time.LocalDate to) {
        return month.multiply(BigDecimal.valueOf(ChronoUnit.MONTHS.between(YearMonth.from(from), YearMonth.from(to)) + 1));
    }

    private void charge(Rec r) {
        var l = db.fetchSingle("SELECT u.property_id, l.unit_id, l.contact_id, l.tax_group_id, l.sales_percent, l.sales_free FROM property.lease l JOIN property.unit u ON u.id = l.unit_id WHERE l.id = ?::uuid", r.link("leaseId"));
        if (r.number("rent").signum() > 0) {
            var c = companies.get();
            var steps = List.of(new Step("Sold " + c.money(r.number("sales")) + ", of which " + c.money(free(l.get(5, BigDecimal.class), r.date("fromDate"), r.date("toDate"))) + " is free, " + c.number(l.get(4, BigDecimal.class)) + "% of the rest", r.number("rent")));
            var id = charges.add(new Charges.New(l.get(0, UUID.class), l.get(1, UUID.class), r.link("leaseId"), l.get(2, UUID.class), "OTHER", "Rent on sales", r.date("fromDate"), r.date("toDate"), r.number("rent"), steps, null, l.get(3, UUID.class), null, null, false));
            db.execute("UPDATE property.shop_sales SET charge_id = ?::uuid WHERE id = ?::uuid", id, r.id());
        }
        records.getObject().set(SHOP_SALES, r.id(), Map.of("state", "CHARGED"), "charged");
    }

    private void back(Rec r) {
        var charge = db.fetchSingle("SELECT s.charge_id FROM property.shop_sales s WHERE s.id = ?::uuid AND NOT EXISTS (SELECT 1 FROM property.charge u WHERE u.undoes_id = s.charge_id) UNION ALL SELECT NULL LIMIT 1", r.id()).get(0, UUID.class);
        if (charge != null) charges.undo(charge, "The sales were corrected");
        db.execute("UPDATE property.shop_sales SET charge_id = NULL WHERE id = ?::uuid", r.id());
        records.getObject().set(SHOP_SALES, r.id(), Map.of("state", "OPEN"), "charge taken back");
    }
}
