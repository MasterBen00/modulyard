package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.*;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Measuring tools and their calibration. A tool that is too old or off cannot decide about goods. */
@Configuration
class Gauges {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Gauges(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    @Bean
    RecordType measuringTool() {
        return new RecordType(GAUGE, "Measuring tool", "Measuring tools", "manufacturing.gauge", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("serial", "Its number").searchable(), Field.text("measures", "Measures, such as 0 to 150 mm"),
                Field.link("centreId", "Work centre", CENTRE), Field.of("everyMonths", "Check it every so many months", Kind.WHOLE_NUMBER).asRequired().startingWith("12").hiddenInList(),
                Field.choice("state", "State", "NEW", "Never checked", "GOOD", "Good", "FAILED", "Not usable").asReadOnly(), Field.of("checkedOn", "Last checked", Kind.DATE).asReadOnly(), Field.of("dueOn", "Check it before", Kind.DATE).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("name").beforeSave(d -> {
                    if (!(d.get("everyMonths") instanceof Integer months)) return;
                    if (months < 1 || months > 120) d.problem("everyMonths", "Enter 1 to 120.");
                    else if (d.date("checkedOn") != null) d.set("dueOn", d.date("checkedOn").plusMonths(months));
                    if (d.isNew()) d.set("state", "NEW");
                });
    }

    @Bean
    RecordType calibration() {
        return new RecordType(CALIBRATION, "Calibration", "Calibrations", "manufacturing.calibration", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("gaugeId", "Measuring tool", GAUGE).asRequired(), Field.of("date", "Date", Kind.DATE).asRequired().startingWith("TODAY"),
                Field.text("doneBy", "Done by").asRequired(), Field.text("certificate", "Certificate number").searchable(),
                Field.lines("lines", "Before anything was adjusted", "manufacturing.calibration_line", Field.of("real", "True value", Kind.DECIMAL).asRequired(), Field.of("shown", "The tool showed", Kind.DECIMAL).asRequired(), Field.of("allowed", "Allowed difference", Kind.DECIMAL).asRequired(), Field.of("ok", "Good", Kind.YES_NO).asReadOnly()),
                Field.choice("result", "Result", "GOOD", "It was right", "ADJUSTED", "It was off and is adjusted", "FAILED", "Not usable any more").asRequired().startingWith("GOOD"), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-date").beforeSave(this::check).afterSave(this::saved).lockedWhen(r -> Optional.of("A calibration stays as it was written. Add a new one when something changed."))
                .beforeArchive(r -> { throw Problem.conflict("Calibrations are proof, so they stay."); }).printed(r -> "Calibration", r -> null);
    }

    private void check(Draft d) {
        boolean off = false;
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var line = d.lines("lines").get(i);
            if (!(line.get("real") instanceof BigDecimal real) || !(line.get("shown") instanceof BigDecimal shown) || !(line.get("allowed") instanceof BigDecimal allowed)) continue;
            if (allowed.signum() < 0) d.problem("lines." + i + ".allowed", "This cannot be below zero.");
            boolean ok = shown.subtract(real).abs().compareTo(allowed) <= 0;
            line.put("ok", ok);
            off |= !ok;
        }
        if (off && "GOOD".equals(d.text("result"))) d.problem("result", "One value is off by more than allowed, so it was not right.");
        if (d.date("date") != null && d.date("date").isAfter(companies.get().today())) d.problem("date", "This day is still to come.");
        if (d.link("gaugeId") != null && d.date("date") != null) d.set("name", db.fetchSingle("SELECT name FROM manufacturing.gauge WHERE id = ?::uuid", d.link("gaugeId")).get(0) + ", " + d.date("date"));
    }

    /** The newest one says how the tool is. An older one that is written down later changes nothing. */
    private void saved(Rec r) {
        var tool = records.getObject().lock(GAUGE, r.link("gaugeId"));
        var newest = db.fetchSingle("SELECT id, date, result FROM manufacturing.calibration WHERE gauge_id = ?::uuid ORDER BY date DESC, id DESC LIMIT 1", tool.id());
        if (!newest.get(0, UUID.class).equals(r.id())) return;
        var values = new HashMap<String, Object>(Map.of("state", newest.get(2, String.class).equals("FAILED") ? "FAILED" : "GOOD", "checkedOn", newest.get(1, LocalDate.class), "dueOn", newest.get(1, LocalDate.class).plusMonths((Integer) tool.get("everyMonths"))));
        records.getObject().set(GAUGE, tool.id(), values, "calibrated");
    }

    @Bean
    Report doubtfulChecks() {
        return new Report("manufacturing.doubtful", "Checks with a tool that was off", "Goods that were measured with a tool which turned out to be off later. Look at them again.", ManufacturingTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Measuring tool"), date("Found on"), text("Quality check"), text("Item"), date("Decided on"));
            for (var r : db.fetch("""
                    SELECT DISTINCT g.name, c.date, k.number, i.name, k.decided_on, k.id FROM manufacturing.calibration c JOIN manufacturing.gauge g ON g.id = c.gauge_id
                      JOIN manufacturing.quality_answer w ON w.gauge_id = g.id JOIN manufacturing.quality_check k ON k.id = w.parent_id AND k.state = 'DONE' AND k.decided_on <= c.date JOIN catalogue.item i ON i.id = k.item_id
                     WHERE c.result <> 'GOOD' AND k.decided_on >= coalesce((SELECT max(p.date) FROM manufacturing.calibration p WHERE p.gauge_id = g.id AND (p.date, p.id) < (c.date, c.id)), '-infinity'::date)
                     ORDER BY c.date DESC, g.name, k.number LIMIT 2000"""))
                sheet.row(0, "/r/" + CHECK + "/" + r.get(5), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            return sheet.note("From the calibration before until the day it was found.").done();
        });
    }
}
