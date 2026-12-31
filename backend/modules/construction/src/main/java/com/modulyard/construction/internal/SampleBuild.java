package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.with;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import com.modulyard.projects.Projects;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small builder: one site in full work, one that begins, and estimates on the way. */
@Component
class SampleBuild implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Starter starter;
    private final Prices prices;
    private final Site site;
    private final Talks talks;
    private final RecordFiles files;

    SampleBuild(Records records, DSLContext db, Company.Current companies, Settings settings, Starter starter, Prices prices, Site site, Talks talks, RecordFiles files) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.starter = starter;
        this.prices = prices;
        this.site = site;
        this.talks = talks;
        this.files = files;
    }

    @Override public int order() { return 104; }

    private UUID contact(String name, String email, boolean supplier) { return records.create(Contacts.CONTACT, with("name", name, "kind", "ORGANISATION", "customer", !supplier, "supplier", supplier, "email", email)); }
    private UUID estimate(String name, UUID client, String address, Object[][] work, Object... more) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var w : work) lines.add(with("rateId", starter.id("rate", (String) w[0]), "quantity", w[1], "optional", w.length > 2));
        var values = with("name", name, "contactId", client, "address", address, "intro", "Thank you for asking us. This is our price for the work we looked at together.", "lines", lines);
        values.putAll(with(more));
        return records.create(ESTIMATE, values);
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM construction.estimate LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        var now = OffsetDateTime.now();
        settings.save(new Settings.Values(BigDecimal.TEN, BigDecimal.valueOf(3), BigDecimal.valueOf(8), 30, BigDecimal.valueOf(5), "Payment each month for the work that was measured. Changes only after both sides said yes to them."));
        starter.add();
        Object[][] costs = {{"Labourer", 14}, {"Bricklayer", 21}, {"Carpenter", 22}, {"Steel fixer", 20}, {"Plasterer", 20}, {"Tiler", 22}, {"Painter", 18}, {"Excavator with driver", 65}, {"Concrete pump", 120}, {"Concrete mixer", 6}, {"Ready-mixed concrete", 98}, {"Reinforcing steel", 1.1}, {"Formwork boards", 14}, {"Bricks", 0.42}, {"Mortar", 90}, {"Plaster", 0.35}, {"Floor tiles", 19}, {"Tile adhesive", 0.6}, {"Paint", 7}, {"Removal of soil", 9}};
        for (var c : costs) { var r = records.get(RESOURCE, starter.id("resource", (String) c[0])); records.change(RESOURCE, r.id(), r.version(), Map.of("cost", new BigDecimal(c[1].toString()))); }

        var client = contact("Harbour Point Homes", "office@harbourpoint.example.test", false);
        var architect = contact("Lindqvist Architects", "plans@lindqvist.example.test", true);
        var electrician = contact("Brightwire Electrics", "jobs@brightwire.example.test", true);
        var plumber = contact("Maple Plumbing", "jobs@mapleplumbing.example.test", true);
        var hire = contact("Crane and Co", "hire@craneandco.example.test", true);

        Object[][] houses = {{"Dig trenches by machine and take the soil away", 180}, {"Concrete in foundations", 64}, {"Formwork, put up and taken down", 320}, {"Reinforcing steel, cut, bent and fixed", 7800}, {"Concrete in floors and beams", 92}, {"Brick wall, 10 cm", 640}, {"Plaster on walls, 15 mm", 1250}, {"Floor tiles", 210}, {"Paint on walls, two coats", 1250, true}};
        var won = estimate("Two houses at Lake Road", client, "18 Lake Road", houses);
        prices.yes(records.get(ESTIMATE, won), "Tom Berg, Harbour Point Homes", List.of());
        var project = prices.start(records.get(ESTIMATE, won), new Prices.Start(Actor.current().userId(), today.minusDays(48), today.plusDays(110), "MEASURED"));
        var items = new HashMap<String, UUID>();
        db.fetch("SELECT name, id FROM projects.work_item WHERE project_id = ?::uuid", project).forEach(r -> items.put(r.get(0, String.class), r.get(1, UUID.class)));
        var kiosk = estimate("Garden kiosk", client, "Market Square", new Object[][] {{"Concrete in foundations", 6}, {"Brick wall, 10 cm", 48}, {"Paint on walls, two coats", 96}});
        records.set(ESTIMATE, kiosk, with("state", "SENT", "sentAt", now.minusDays(16)), "sent to the client");
        estimate("New floor for a school hall", contact("Cedar Street School", "office@cedarstreet.example.test", false), "3 Cedar Street", new Object[][] {{"Floor tiles", 380}}, "dueOn", today.plusDays(2));
        var lost = estimate("Wall along the car park", contact("Northside Motors", null, false), "Northside", new Object[][] {{"Concrete in foundations", 12}, {"Brick wall, 10 cm", 130}});
        prices.no(records.get(ESTIMATE, lost), "Northside Motors", "Another company was cheaper");

        var digger = records.create(MACHINE, with("name", "Excavator", "number", "M-01", "ownership", "OWN", "projectId", project, "hourCost", 65, "idleCost", 22, "checkOn", today.plusDays(9)));
        var mixer = records.create(MACHINE, with("name", "Concrete mixer", "number", "M-04", "ownership", "OWN", "projectId", project, "hourCost", 6, "idleCost", 1, "checkOn", today.plusDays(140)));
        records.create(MACHINE, with("name", "Tower crane", "number", "TC-20", "ownership", "HIRED", "contactId", hire, "projectId", project, "hourCost", 85, "idleCost", 60, "hiredFrom", today.minusDays(35), "hiredUntil", today.plusDays(2), "checkOn", today.plusDays(60)));

        // Days ago, crew, trade, people, hours, work, how much got done, machine, hours at work, hours waiting.
        Object[][] days = {{44, "Ground crew", "Labourer", 3, 8, "Dig trenches by machine and take the soil away", 95, digger, 7, 1}, {43, "Ground crew", "Labourer", 3, 8, "Dig trenches by machine and take the soil away", 85, digger, 6, 2}, {38, "Concrete crew", "Labourer", 5, 8, "Concrete in foundations", 34, mixer, 5, 3}, {37, "Concrete crew", "Labourer", 5, 8, "Concrete in foundations", 30, mixer, 5, 3},
                {29, "Carpenters", "Carpenter", 6, 8, "Formwork, put up and taken down", 46, null, 0, 0}, {28, "Carpenters", "Carpenter", 6, 8, "Formwork, put up and taken down", 52, null, 0, 0}, {24, "Steel crew", "Steel fixer", 6, 9, "Reinforcing steel, cut, bent and fixed", 1650, null, 0, 0}, {23, "Steel crew", "Steel fixer", 6, 9, "Reinforcing steel, cut, bent and fixed", 1800, null, 0, 0},
                {15, "Concrete crew", "Labourer", 6, 9, "Concrete in floors and beams", 31, mixer, 6, 2}, {8, "Bricklayers", "Bricklayer", 4, 8, "Brick wall, 10 cm", 33, mixer, 4, 4}, {7, "Bricklayers", "Bricklayer", 4, 8, "Brick wall, 10 cm", 30, mixer, 4, 4}, {3, "Bricklayers", "Bricklayer", 5, 8, "Brick wall, 10 cm", 41, mixer, 5, 3}, {1, "Bricklayers", "Bricklayer", 5, 8, "Brick wall, 10 cm", 39, mixer, 5, 3}};
        for (var d : days) {
            var on = weekday(today.minusDays((int) d[0]));
            var item = items.get((String) d[5]);
            var sheet = records.create(SHEET, with("projectId", project, "date", on, "labour", List.of(with("name", d[1], "resourceId", starter.id("resource", (String) d[2]), "workItemId", item, "people", d[3], "hours", d[4])),
                    "machines", d[7] == null ? List.of() : List.of(with("machineId", d[7], "workItemId", item, "hours", d[8], "idle", d[9])), "done", List.of(with("workItemId", item, "quantity", d[6]))));
            if ((int) d[0] > 2) site.approve(records.get(SHEET, sheet));
            // Everything of the first month was measured.
            if ((int) d[0] == 23) records.act(Projects.MEASUREMENT, site.measure(project), "approve");
        }

        var plan = records.create(DRAWING, with("projectId", project, "code", "A-101", "name", "Ground floor", "trade", "Architecture", "revision", "A", "issuedOn", today.minusDays(60)));
        records.set(DRAWING, plan, Map.of("file", files.add(DRAWING, plan, "ground-floor-a.png", floor(false))), "added the file");
        plan = records.create(DRAWING, with("projectId", project, "code", "A-101", "name", "Ground floor", "trade", "Architecture", "revision", "B", "issuedOn", today.minusDays(20)));
        records.set(DRAWING, plan, Map.of("file", files.add(DRAWING, plan, "ground-floor-b.png", floor(true))), "added the file");
        records.create(DRAWING, with("projectId", project, "code", "S-201", "name", "Beams over the ground floor", "trade", "Structure", "revision", "A", "issuedOn", today.minusDays(50)));

        var answered = records.create(QUESTION, with("projectId", project, "name", "Steel over the wide window", "text", "Drawing S-201 shows two bars over the window of the living room. Is that enough for 3.2 m?", "contactId", architect, "drawingId", plan, "neededBy", today.minusDays(22)));
        records.set(QUESTION, answered, with("sentAt", now.minusDays(27), "state", "SENT"), "sent");
        talks.answer(records.get(QUESTION, answered), "No. Please use three bars of 16 mm. We send a new drawing.", "Eva Lindqvist", 1, true);
        var late = records.create(QUESTION, with("projectId", project, "name", "Colour of the window frames", "text", "White or grey? The supplier needs the order this week.", "contactId", architect, "neededBy", today.minusDays(1)));
        records.set(QUESTION, late, with("sentAt", now.minusDays(6), "state", "SENT"), "sent");
        records.create(QUESTION, with("projectId", project, "name", "Drain under the terrace", "text", "We found an old drain that is not on any drawing. May we take it out?", "contactId", architect, "neededBy", today.plusDays(4)));

        var agreed = records.create(VARIATION, with("projectId", project, "name", "Stronger beam over the window", "reason", "DESIGN", "questionId", answered, "text", "The architect asks for three bars instead of two.", "days", 1, "lines", List.of(with("workItemId", items.get("Reinforcing steel, cut, bent and fixed"), "quantity", 140), with("name", "New formwork for the beam", "unit", "piece", "quantity", 1, "price", 180, "cost", 140))));
        records.set(VARIATION, agreed, with("sentAt", now.minusDays(20), "state", "SENT"), "sent to the client");
        talks.agree(records.get(VARIATION, agreed), "Tom Berg");
        var waits = records.create(VARIATION, with("projectId", project, "name", "Socket outside, next to each door", "reason", "CLIENT", "days", 0, "lines", List.of(with("name", "Outdoor socket with cable", "unit", "piece", "quantity", 4, "price", 95, "cost", 61))));
        records.set(VARIATION, waits, with("sentAt", now.minusDays(9), "state", "SENT"), "sent to the client");

        defect(project, plan, "Crack next to the window", "House 1, living room", null, today.plusDays(5), 0.24, 0.30, "OPEN", now);
        defect(project, plan, "Socket is 10 cm too high", "House 1, kitchen", electrician, today.minusDays(2), 0.71, 0.28, "OPEN", now);
        defect(project, plan, "Pipe is not fixed", "House 1, bathroom", plumber, today.plusDays(1), 0.80, 0.74, "FIXED", now);
        defect(project, plan, "Door frame is not straight", "House 1, hall", null, today.minusDays(9), 0.48, 0.62, "DONE", now);

        var pour = records.create(INSPECTION, with("projectId", project, "checklistId", starter.id("checklist", "Before concrete is poured"), "place", "House 1, floor", "date", weekday(today.minusDays(16))));
        answer(pour, List.of("GOOD", "GOOD", "GOOD", "GOOD", "NONE", "GOOD"));
        site.finish(records.get(INSPECTION, pour));
        var walk = records.create(INSPECTION, with("projectId", project, "checklistId", starter.id("checklist", "Weekly safety walk"), "place", "Whole site", "date", today));
        answer(walk, List.of("GOOD", "GOOD"));
        var near = records.create(INCIDENT, with("projectId", project, "name", "Board fell from the scaffold", "kind", "NEAR_MISS", "date", weekday(today.minusDays(21)), "text", "Wind took a loose board. Nobody was below.", "action", "Boards are tied down each evening, and the foreman walks around before leaving."));
        site.closeIncident(records.get(INCIDENT, near));
        records.create(INCIDENT, with("projectId", project, "name", "Talk: working at heights", "kind", "TALK", "date", weekday(today.minusDays(14)), "text", "Harness, edges, and what to do when it is windy.", "count", 11));
    }

    /** Nobody works there on a weekend. */
    private static LocalDate weekday(LocalDate day) { return day.getDayOfWeek() == DayOfWeek.SATURDAY ? day.minusDays(1) : day.getDayOfWeek() == DayOfWeek.SUNDAY ? day.minusDays(2) : day; }
    private void answer(UUID inspection, List<String> results) {
        var i = records.get(INSPECTION, inspection);
        var lines = new ArrayList<Map<String, Object>>();
        for (int k = 0; k < i.lines("lines").size(); k++) { var l = new HashMap<>(i.lines("lines").get(k)); if (k < results.size()) l.put("result", results.get(k)); lines.add(l); }
        records.change(INSPECTION, inspection, i.version(), Map.of("lines", lines));
    }
    private void defect(UUID project, UUID plan, String name, String place, UUID who, LocalDate due, double x, double y, String state, OffsetDateTime now) {
        var id = records.create(DEFECT, with("projectId", project, "drawingId", plan, "name", name, "place", place, "contactId", who, "dueOn", due, "x", BigDecimal.valueOf(x), "y", BigDecimal.valueOf(y)));
        if (who != null) records.set(DEFECT, id, Map.of("toldAt", now.minusDays(6)), "sent to who repairs it");
        if (state.equals("OPEN")) return;
        talks.fixed(records.get(DEFECT, id), "Done.", who == null ? "Our own crew" : "Maple Plumbing", null);
        if (state.equals("DONE")) talks.accept(records.get(DEFECT, id));
    }

    /** A simple floor plan, so pins have something to stand on. */
    private static byte[] floor(boolean wide) {
        var image = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1200, 800);
        g.setColor(new Color(0xE8EEF5));
        for (int x = 0; x < 1200; x += 40) g.drawLine(x, 0, x, 800);
        for (int y = 0; y < 800; y += 40) g.drawLine(0, y, 1200, y);
        g.setColor(new Color(0x1F2937));
        g.setStroke(new BasicStroke(14));
        g.drawRect(100, 100, 1000, 600);
        g.setStroke(new BasicStroke(9));
        g.drawLine(640, 100, 640, 330);
        g.drawLine(640, 430, 640, 700);
        g.drawLine(640, 480, 760, 480);
        g.drawLine(860, 480, 1100, 480);
        g.drawLine(100, 480, 420, 480);
        g.drawLine(520, 480, 640, 480);
        g.setColor(new Color(0x2F7BEA));
        g.setStroke(new BasicStroke(6));
        g.drawLine(wide ? 180 : 230, 100, wide ? 480 : 420, 100);
        g.drawLine(780, 100, 960, 100);
        g.drawLine(1100, 540, 1100, 640);
        g.setColor(new Color(0x94A3B8));
        g.setStroke(new BasicStroke(3));
        g.drawArc(420, 380, 200, 200, 90, 90);
        g.drawArc(760, 380, 200, 200, 90, 90);
        g.drawRect(700, 130, 330, 60);
        g.drawOval(960, 560, 90, 60);
        g.drawRect(160, 260, 240, 90);
        g.dispose();
        try (var out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
