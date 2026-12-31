package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.JOB;
import static com.modulyard.repairs.internal.Bench.with;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.repairs.RepairDesk;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Door implements RepairDesk {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Bench bench;
    private final Settings settings;

    Door(DSLContext db, ObjectProvider<Records> records, Bench bench, Settings settings) {
        this.db = db;
        this.records = records;
        this.bench = bench;
        this.settings = settings;
    }

    @Override
    public UUID book(UUID contact, UUID device, List<UUID> faults, String problem, OffsetDateTime comesAt, boolean online) {
        var id = records.getObject().make(JOB, with("contactId", contact, "deviceId", device, "state", "BOOKED", "problem", problem, "comesAt", comesAt, "online", online, "lines", bench.lines(faults, false, false)));
        bench.event(id, "STEP", online ? "Asked for online" : "Booked", true);
        return id;
    }
    @Override
    public void comesAt(UUID job, OffsetDateTime at) {
        var j = bench.job(job);
        if (j.is("state", "BOOKED") && !at.isEqual(j.get("comesAt") instanceof OffsetDateTime was ? was : OffsetDateTime.MIN)) bench.set(j, with("comesAt", at), "comes at another time");
    }
    @Override
    public void add(UUID job, List<Extra> extras, String by) {
        var j = bench.job(job);
        if (!open(job)) throw Problem.conflict("This repair is not open any more.");
        var lines = new ArrayList<>(j.lines("lines"));
        BigDecimal before = j.number("total"), more = BigDecimal.ZERO;
        for (var e : extras) {
            var known = e.fault() == null || db.fetchOne("SELECT 1 FROM repairs.fault WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", e.fault()) == null ? List.<Map<String, Object>>of() : bench.lines(List.of(e.fault()), false, false);
            var parts = known.stream().skip(1).map(l -> ((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (known.isEmpty() || parts.compareTo(e.price()) > 0) lines.add(with("kind", "WORK", "text", e.text(), "quantity", BigDecimal.ONE, "price", e.price(), "free", false, "optional", false, "answer", "YES", "lots", List.of()));
            else {
                // The parts keep their prices, and the work carries the rest of what was agreed.
                known.getFirst().put("price", e.price().subtract(parts));
                for (var l : known) { l.put("answer", "YES"); lines.add(l); }
            }
            more = more.add(e.price());
        }
        // Somebody who let us go up to a price has agreed to what is on the repair now, not to less.
        var agreed = (Bench.needsYes(j) ? j.number("agreed") == null ? BigDecimal.ZERO : j.number("agreed") : j.number("agreed") == null ? before : before.max(j.number("agreed"))).add(more);
        bench.set(j, with("lines", lines, "total", before.add(more), "worth", j.number("worth").add(more), "agreed", agreed), by + " said yes to more work");
        bench.event(job, "STEP", "Agreed to more work: " + bench.money(more), true);
    }
    @Override public boolean open(UUID job) { var state = bench.job(job).text("state"); return state.equals("BOOKED") || Bench.ACTIVE.contains(state); }
    @Override public String page(UUID job) { return bench.page(job); }
    @Override public String distanceUnit() { return settings.get().distanceUnit(); }
}
