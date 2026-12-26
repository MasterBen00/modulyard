package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The same way to a yes for leave, corrections and expenses: a manager of the person agrees, or HR for them, and so does everybody
 * the company's approval rules name. Both are asked at once.
 */
@Component
class Decisions {

    /** Lets HR answer for any manager. */
    static final String ANY = "hr.requests.decide";
    static final List<String> TYPES = List.of(LEAVE_REQUEST, CORRECTION, CLAIM);

    /** What a kind of request does once everybody said yes. It runs with the person's row locked, and may still stop with a problem. */
    interface Handler {
        String type();
        void approved(Rec request, Person person);
    }

    private final ObjectProvider<Records> records;
    private final ObjectProvider<Handler> handlers;
    private final People people;
    private final Approvals approvals;
    private final Settings settings;

    Decisions(ObjectProvider<Records> records, ObjectProvider<Handler> handlers, People people, Approvals approvals, Settings settings) {
        this.records = records;
        this.handlers = handlers;
        this.people = people;
        this.approvals = approvals;
        this.settings = settings;
    }

    /** @param title what the approver reads */
    void ask(String type, UUID id, Person person, String title, BigDecimal amount) {
        var managers = people.managersOf(person);
        // A manager or HR who enters it for somebody has agreed by doing so.
        boolean agreed = !own(person) ? may(person) : managers.isEmpty() && settings.get().ownOk();
        boolean free = approvals.ask(type, id, title, new Approvals.Facts(amount, null, person.departmentId(), null));
        set(type, id, Map.of("state", "WAITING", "managerOk", agreed, "rulesOk", free), "asked for");
        if (agreed && free) finish(type, id, person);
        else if (!agreed) people.tell(managers.isEmpty() ? people.holders(ANY) : managers.subList(0, 1), "Please approve: " + title, type, id);
    }

    private static boolean own(Person person) { return person.userId() != null && person.userId().equals(Actor.current().userId()); }

    /** Whether the person who is acting may answer for this employee's manager. */
    boolean may(Person person) {
        if (own(person)) return settings.get().ownOk() && people.managersOf(person).isEmpty() && Actor.current().can(ANY);
        return Actor.current().can(ANY) || Actor.current().can(People.SELF) && people.managersOf(person).contains(Actor.current().userId());
    }

    void decide(String type, UUID id, boolean yes, String note) {
        if (!TYPES.contains(type)) throw Problem.notFound();
        var person = people.get(read(type, id).link("employeeId"));
        if (own(person) && !may(person)) throw Problem.notAllowed("You asked for this yourself, so somebody else must decide.");
        if (!may(person)) throw Problem.notFound();
        if (!yes && (note == null || note.isBlank())) throw Problem.invalidField("note", "Say why, so the other person knows what to change.");
        if (note != null && note.length() > 2000) throw Problem.invalidField("note", "Use at most 2000 characters.");
        // The questions first, then the person: the same order as when the last approver answers, so the two never wait for each other.
        if (!yes) approvals.drop(type, id);
        people.lock(person.id());
        var request = lock(type, id);
        if (!request.text("state").equals("WAITING")) throw Problem.conflict("This was already decided.");
        if (!yes) {
            refuse(request, type, person, note);
            return;
        }
        if (request.yes("managerOk")) throw Problem.conflict("The manager already said yes. Others still have to answer.");
        var values = new HashMap<String, Object>(Map.of("managerOk", true));
        values.put("decidedById", Actor.current().userId());
        values.put("decisionNote", note == null || note.isBlank() ? null : note.strip());
        set(type, id, values, "agreed by the manager");
        if (request.yes("rulesOk")) finish(type, id, person);
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!TYPES.contains(decided.type())) return;
        var person = people.lock(read(decided.type(), decided.id()).link("employeeId"));
        var request = lock(decided.type(), decided.id());
        if (!request.text("state").equals("WAITING")) return;
        if (!decided.approved()) {
            refuse(request, decided.type(), person, decided.note());
            return;
        }
        set(decided.type(), decided.id(), Map.of("rulesOk", true), "agreed by the approvers");
        if (request.yes("managerOk")) finish(decided.type(), decided.id(), person);
    }

    private void refuse(Rec request, String type, Person person, String note) {
        var values = new HashMap<String, Object>(Map.of("state", "REFUSED", "decisionNote", note.strip()));
        values.put("decidedById", Actor.current().userId());
        set(type, request.id(), values, "refused");
        tell(person, "Not approved: " + request.text("name") + ". " + note.strip(), type, request.id());
    }

    private void finish(String type, UUID id, Person person) {
        set(type, id, Map.of("state", "APPROVED"), "approved");
        var request = read(type, id);
        handlers.stream().filter(h -> h.type().equals(type)).forEach(h -> h.approved(request, person));
        tell(person, "Approved: " + request.text("name"), type, id);
    }

    void tell(Person person, String text, String type, UUID id) {
        if (person.userId() != null) people.tell(List.of(person.userId()), text, type, id);
    }

    Rec read(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    Rec lock(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().lock(type, id)); }
    void set(String type, UUID id, Map<String, Object> values, String action) { records.getObject().set(type, id, values, action); }
}
