package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PharmacyInsights {

    private static final String LINE = "SELECT f.number || ', ' || p.name, f.id FROM pharmacy.fill f JOIN pharmacy.patient p ON p.id = f.patient_id WHERE f.archived_at IS NULL AND ", GIVEN = "FROM pharmacy.fill f WHERE f.archived_at IS NULL AND f.state = 'GIVEN' AND f.date BETWEEN ?::date AND ?::date";

    @Bean
    Insights pharmacyFigures(DSLContext db) {
        var see = PharmacyTypes.REPORTS;
        return new Insights("pharmacy", List.of(
                new Watch("pharmacy.check", "Medicines to check", Watch.Kind.CHECK, "They are made ready, and wait for the pharmacist.", PharmacyTypes.CHECK, d -> Watch.rows(db, FILL, LINE + "f.state = 'PREPARING' ORDER BY f.id")),
                new Watch("pharmacy.lying", "Medicines that nobody collects", Watch.Kind.LATE, "They lie ready for a week or more. Call the patient, or put them back.", FILL + ".view", d -> Watch.rows(db, FILL, LINE + "f.state = 'READY' AND f.checked_at < now() - interval '7 days' ORDER BY f.checked_at")),
                new Watch("pharmacy.request", "Questions of patients", Watch.Kind.CHECK, "Somebody wrote on their page.", REQUEST + ".view", d -> Watch.rows(db, REQUEST, "SELECT p.name || ', ' || q.name, q.id FROM pharmacy.request q JOIN pharmacy.patient p ON p.id = q.patient_id WHERE q.archived_at IS NULL AND q.state = 'NEW' ORDER BY q.id")),
                new Watch("pharmacy.claim", "Insurers to send a claim to", Watch.Kind.LATE, "What was handed out is on no claim for longer than you wanted.", PLAN + ".view", d -> Watch.rows(db, PLAN, "SELECT n.name, n.id FROM pharmacy.plan n WHERE n.archived_at IS NULL AND EXISTS (SELECT 1 FROM pharmacy.fill f WHERE f.plan_id = n.id AND f.state = 'GIVEN' AND f.claim_id IS NULL AND f.refused_why IS NULL AND f.plan_pays > 0 AND f.archived_at IS NULL AND f.date < ?::date - n.claim_days) ORDER BY n.name", d)),
                new Watch("pharmacy.fridge", "Fridges to look at", Watch.Kind.LATE, "The last temperature is too old, or it was outside the limits.", FRIDGE + ".view", d -> Watch.rows(db, FRIDGE, "SELECT f.name, f.id FROM pharmacy.fridge f LEFT JOIN LATERAL (SELECT x.at, x.good FROM pharmacy.reading x WHERE x.fridge_id = f.id ORDER BY x.at DESC LIMIT 1) r ON true WHERE f.archived_at IS NULL AND (r.at IS NULL OR NOT r.good OR r.at < now() - f.every_hours * interval '1 hour') ORDER BY f.name")),
                new Watch("pharmacy.count", "Controlled medicines to count", Watch.Kind.CHECK, "Not counted for a month.", PharmacyTypes.BOOK, d -> Watch.rows(db, MEDICINE, "SELECT m.name, m.id FROM pharmacy.medicine m WHERE m.archived_at IS NULL AND m.controlled AND EXISTS (SELECT 1 FROM pharmacy.register r WHERE r.medicine_id = m.id) AND NOT EXISTS (SELECT 1 FROM pharmacy.register r WHERE r.medicine_id = m.id AND r.kind = 'COUNT' AND r.at > now() - interval '31 days') ORDER BY m.name"))),
                List.of(
                        new Figure("pharmacy.given", "Prescriptions handed out", "How often something was handed out in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/pharmacy.medicines?from={from}&to={to}", between(db, "SELECT count(*) " + GIVEN)),
                        new Figure("pharmacy.worth", "Worth of what was handed out", "What patients and insurers pay for it.", see, Kind.MONEY, Better.MORE, false, "/reports/pharmacy.medicines?from={from}&to={to}", between(db, "SELECT coalesce(sum(f.total), 0) " + GIVEN)),
                        new Figure("pharmacy.insured", "Insurers pay", "Their part of it.", see, Kind.MONEY, Better.MORE, false, "/reports/pharmacy.insurers?from={from}&to={to}", between(db, "SELECT coalesce(sum(f.plan_pays), 0) " + GIVEN)),
                        new Figure("pharmacy.serious", "Serious findings", "What the checks found and the pharmacist decided about.", see, Kind.WHOLE_NUMBER, Better.LESS, false, null, between(db, "SELECT count(*) FROM pharmacy.finding x JOIN pharmacy.fill f ON f.id = x.fill_id WHERE x.serious AND f.archived_at IS NULL AND f.date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(PRESCRIPTION, r -> r.is("state", "OPEN") ? Step.by("cancel", "Nothing more can be handed out for it.") : Step.never("Write it down again if it was a mistake.")),
                        new Undo(FILL, r -> r.is("state", "PREPARING") ? Step.by("cancel", "It can be made ready again from the prescription.") : r.is("state", "READY") ? Step.by("open", "The goods go back on the shelf, and it can be changed.") : r.is("state", "GIVEN") ? Step.by("notGiven", "It lies ready again.") : Step.never("Make it ready again from the prescription.")),
                        new Undo(CLAIM, r -> r.is("state", "OPEN") ? Step.by("cancel", "Everything on it can go on another claim.") : Step.never("Write a credit note for its invoice."))),
                new Dashboard("Pharmacy", List.of(number("pharmacy.given"), number("pharmacy.worth"), number("pharmacy.insured"), number("pharmacy.serious"), trend("pharmacy.given", "BAR"), report("pharmacy.medicines", "TABLE", Map.of()), report("pharmacy.insurers", "TABLE", Map.of()))));
    }
}
