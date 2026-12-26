package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.ASSET;
import static com.modulyard.assets.Assets.WORK_ORDER;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Work permits: for dangerous work, and for other companies that work on the site. */
@Configuration
class Permits {

    static final String PERMIT = "assets.permit", APPROVE = "assets.permit.approve";

    @Bean
    RecordType assetsPermit(ObjectProvider<Records> records) {
        return new RecordType(PERMIT, "Work permit", "Work permits", "assets.permit", "name", Field.text("name", "What work").asRequired().searchable(),
                Field.choice("kind", "Kind", "HOT", "Heat, sparks or fire", "HEIGHT", "Work at height", "ELECTRIC", "Electricity", "CONFINED", "Tank, pit or closed space", "DIGGING", "Digging", "LIFTING", "Heavy lifting", "VISIT", "Another company on our site", "OTHER", "Other").startingWith("OTHER").asRequired(),
                Field.choice("state", "State", "ASKED", "Waits for a yes", "APPROVED", "Approved", "REFUSED", "Refused", "CLOSED", "Work is over").asReadOnly(), Field.text("place", "Where").asRequired(),
                Field.of("startsAt", "From", Kind.MOMENT).asRequired(), Field.of("endsAt", "Until", Kind.MOMENT).asRequired(), Field.link("workerId", "Who is in charge of the work", Field.MEMBER), Field.link("supplierId", "Company that does it", Contacts.CONTACT),
                Field.text("people", "Names of the people who come").hiddenInList(), Field.link("workOrderId", "Work order", WORK_ORDER).hiddenInList(), Field.link("assetId", "Asset", ASSET).hiddenInList(),
                Field.of("dangers", "What can go wrong", Kind.LONG_TEXT).asRequired().hiddenInList(),
                Field.lines("steps", "What has to be in place first", "assets.permit_step", Field.text("step", "What").asRequired(), Field.of("done", "In place", Kind.YES_NO)),
                Field.link("approvedById", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("approvedAt", "Approved", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("closedAt", "Closed", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsAt").beforeSave(d -> {
                    d.setIfEmpty("state", "ASKED");
                    d.lines("steps").forEach(s -> s.putIfAbsent("done", false));
                    if (d.get("startsAt") instanceof OffsetDateTime from && d.get("endsAt") instanceof OffsetDateTime to) {
                        if (!to.isAfter(from)) d.problem("endsAt", "This is before the start.");
                        else if (to.isAfter(from.plusDays(31))) d.problem("endsAt", "A permit holds for at most 31 days. Ask for a new one after that.");
                    }
                    if (d.get("workerId") == null && d.get("supplierId") == null) d.problem("workerId", "Choose a person, or the company that does it.");
                })
                .lockedWhen(r -> r.is("state", "ASKED") ? Optional.empty() : Optional.of("This permit was answered. Copy what you need into a new one."))
                .printed(r -> "Work permit", r -> null)
                .action(new Action("approve", "Approve", APPROVE, true, r -> r.is("state", "ASKED"), r -> {
                    var me = Actor.current().userId();
                    if (me == null || me.equals(r.link("workerId"))) throw Problem.conflict("Somebody else than the person in charge of the work has to approve it.");
                    if (((OffsetDateTime) r.get("endsAt")).isBefore(OffsetDateTime.now())) throw Problem.conflict("This time has passed already.");
                    var open = r.lines("steps").stream().filter(s -> !Boolean.TRUE.equals(s.get("done"))).map(s -> (String) s.get("step")).toList();
                    if (!open.isEmpty()) throw Problem.conflict("This is not in place yet: " + String.join(", ", open) + ".");
                    records.getObject().set(PERMIT, r.id(), Map.of("state", "APPROVED", "approvedById", me, "approvedAt", OffsetDateTime.now()), "approved");
                }))
                .action(new Action("refuse", "Refuse", APPROVE, true, r -> r.is("state", "ASKED"), r -> records.getObject().set(PERMIT, r.id(), Map.of("state", "REFUSED"), "refused")))
                .action(new Action("close", "Work is over, all is safe", PERMIT + ".edit", true, r -> r.is("state", "APPROVED"), r -> records.getObject().set(PERMIT, r.id(), Map.of("state", "CLOSED", "closedAt", OffsetDateTime.now()), "closed")));
    }
}
