package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.with;

import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Names of common substances and one fridge. It writes down nothing about what goes together: a pharmacist decides that, from a source they trust. */
@Component
class Starter {

    /** Name and family. */
    private static final String[][] SUBSTANCES = {{"Amoxicillin", "Penicillins"}, {"Ampicillin", "Penicillins"}, {"Phenoxymethylpenicillin", "Penicillins"}, {"Paracetamol", null}, {"Ibuprofen", "Anti-inflammatory painkillers"}, {"Naproxen", "Anti-inflammatory painkillers"}, {"Diclofenac", "Anti-inflammatory painkillers"}, {"Acetylsalicylic acid", "Anti-inflammatory painkillers"},
            {"Morphine", "Opioids"}, {"Codeine", "Opioids"}, {"Warfarin", null}, {"Metformin", null}, {"Insulin", null}, {"Amlodipine", null}, {"Losartan", null}, {"Atorvastatin", "Statins"}, {"Simvastatin", "Statins"}, {"Omeprazole", null}, {"Cetirizine", null}, {"Salbutamol", null}};

    private final Records records;
    private final DSLContext db;

    Starter(Records records, DSLContext db) {
        this.records = records;
        this.db = db;
    }

    int add() {
        int made = 0;
        for (var s : SUBSTANCES) if (db.fetchOne("SELECT 1 FROM pharmacy.substance WHERE lower(name) = lower(?) LIMIT 1", s[0]) == null) {
            records.make(SUBSTANCE, with("name", s[0], "family", s[1]));
            made++;
        }
        if (db.fetchOne("SELECT 1 FROM pharmacy.fridge LIMIT 1") == null) {
            records.make(FRIDGE, with("name", "Fridge", "lowest", BigDecimal.valueOf(2), "highest", BigDecimal.valueOf(8), "everyHours", 24));
            made++;
        }
        return made;
    }
}
