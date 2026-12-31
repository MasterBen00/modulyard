package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.with;

import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Usual trades, materials, rates of work and checklists. The costs are zero, because only the company knows them, and the quantities are a first guess to correct. */
@Component
class Starter {

    /** Name, kind, unit, waste in percent. */
    private static final String[][] RESOURCES = {
            {"Labourer", "LABOUR", "hour", "0"}, {"Bricklayer", "LABOUR", "hour", "0"}, {"Carpenter", "LABOUR", "hour", "0"}, {"Steel fixer", "LABOUR", "hour", "0"}, {"Plasterer", "LABOUR", "hour", "0"}, {"Tiler", "LABOUR", "hour", "0"}, {"Painter", "LABOUR", "hour", "0"},
            {"Excavator with driver", "PLANT", "hour", "0"}, {"Concrete pump", "PLANT", "hour", "0"}, {"Concrete mixer", "PLANT", "hour", "0"},
            {"Ready-mixed concrete", "MATERIAL", "m³", "5"}, {"Reinforcing steel", "MATERIAL", "kg", "7"}, {"Formwork boards", "MATERIAL", "m²", "10"}, {"Bricks", "MATERIAL", "piece", "5"}, {"Mortar", "MATERIAL", "m³", "10"}, {"Plaster", "MATERIAL", "kg", "10"}, {"Floor tiles", "MATERIAL", "m²", "8"}, {"Tile adhesive", "MATERIAL", "kg", "5"}, {"Paint", "MATERIAL", "litre", "5"}, {"Removal of soil", "SUBCONTRACT", "m³", "0"}};
    /** Code, name, part of the work, unit, and what goes in as name=quantity. */
    private static final String[][] RATES = {
            {"EX10", "Dig trenches by machine and take the soil away", "Ground work", "m³", "Excavator with driver=0.08", "Labourer=0.15", "Removal of soil=1.2"},
            {"CO10", "Concrete in foundations", "Foundations", "m³", "Ready-mixed concrete=1", "Labourer=1.2", "Concrete pump=0.08"},
            {"CO20", "Concrete in floors and beams", "Structure", "m³", "Ready-mixed concrete=1", "Labourer=1.8", "Concrete pump=0.1"},
            {"ST10", "Reinforcing steel, cut, bent and fixed", "Structure", "kg", "Reinforcing steel=1", "Steel fixer=0.03"},
            {"FW10", "Formwork, put up and taken down", "Structure", "m²", "Formwork boards=0.25", "Carpenter=0.9", "Labourer=0.3"},
            {"BR10", "Brick wall, 10 cm", "Walls", "m²", "Bricks=52", "Mortar=0.025", "Bricklayer=0.9", "Labourer=0.45", "Concrete mixer=0.05"},
            {"PL10", "Plaster on walls, 15 mm", "Finishes", "m²", "Plaster=18", "Plasterer=0.4", "Labourer=0.2"},
            {"TI10", "Floor tiles", "Finishes", "m²", "Floor tiles=1", "Tile adhesive=5", "Tiler=0.8", "Labourer=0.2"},
            {"PA10", "Paint on walls, two coats", "Finishes", "m²", "Paint=0.25", "Painter=0.15"}};
    /** Name, kind, and the questions. "!" first when it must be answered. */
    private static final String[][] LISTS = {
            {"Before concrete is poured", "QUALITY", "!Size and place as on the drawing", "!Steel as on the drawing", "!Concrete cover", "!Formwork is firm and clean", "Pipes and openings are in", "Photos taken"},
            {"Brick walls", "QUALITY", "!Straight and level", "!Joints are full", "Openings as on the drawing", "Ties are in"},
            {"Waterproofing before tiles", "QUALITY", "!Two layers", "!Corners and drains sealed", "!Stood under water for a day without a leak"},
            {"Handover of a flat", "QUALITY", "!Doors and windows close", "!Water, drains and electricity work", "!No cracks or stains", "Clean", "Keys and papers are ready"},
            {"Weekly safety walk", "SAFETY", "!Scaffolds were checked and have their tag", "!Edges and openings are closed off", "!Helmets, shoes and vests are worn", "!Ladders and machines are safe", "!Ways out are free", "Fire extinguishers", "First aid box is full", "Rubbish taken away"}};

    private final DSLContext db;
    private final Records records;

    Starter(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    UUID id(String table, String name) { return db.fetchSingle("SELECT id FROM construction." + table + " WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", name).get(0, UUID.class); }
    private boolean there(String table, String column, String text) { return db.fetchOne("SELECT 1 FROM construction." + table + " WHERE lower(" + column + ") = lower(?) AND archived_at IS NULL LIMIT 1", text) != null; }

    /** @return how many are new */
    int add() {
        int n = 0;
        for (var r : RESOURCES) if (!there("resource", "name", r[0])) { records.create(RESOURCE, with("name", r[0], "kind", r[1], "unit", r[2], "waste", new BigDecimal(r[3]), "cost", BigDecimal.ZERO)); n++; }
        for (var r : RATES) if (!there("rate", "code", r[0])) {
            List<Map<String, Object>> lines = new ArrayList<>();
            for (var part : Arrays.copyOfRange(r, 4, r.length)) { var x = part.split("="); lines.add(with("resourceId", id("resource", x[0]), "quantity", new BigDecimal(x[1]))); }
            records.create(RATE, with("code", r[0], "name", r[1], "section", r[2], "unit", r[3], "lines", lines));
            n++;
        }
        for (var l : LISTS) if (!there("checklist", "name", l[0])) {
            var lines = Arrays.stream(l).skip(2).map(t -> with("text", t.startsWith("!") ? t.substring(1) : t, "must", t.startsWith("!"))).toList();
            records.create(CHECKLIST, with("name", l[0], "kind", l[1], "lines", lines));
            n++;
        }
        return n;
    }
}
