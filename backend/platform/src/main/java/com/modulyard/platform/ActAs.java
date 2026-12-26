package com.modulyard.platform;

import com.modulyard.platform.internal.ActorLookup;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** For work done later on somebody's behalf, such as a report by email: it sees exactly what that person may see at that moment. */
@Component
public class ActAs {

    private final ActorLookup people;

    ActAs(ActorLookup people) {
        this.people = people;
    }

    /** Not inside a transaction. Stops with a problem when the person has left the company. */
    public <T> T member(UUID user, Supplier<T> work) {
        var company = Actor.current().requireCompany();
        var actor = people.actor(user, company, null);
        if (actor == null || actor.companyId() == null) throw Problem.notAllowed("This person is no longer in the company.");
        try (var ignored = Actor.enter(actor)) {
            return work.get();
        }
    }

    /** The same person in another company they belong to, with the rights they have there. Not inside a transaction. */
    public <T> T elsewhere(UUID user, UUID company, Supplier<T> work) {
        // Who came through one company's own sign-in service cannot look into another one.
        var session = Actor.find().filter(a -> user.equals(a.userId())).map(Actor::sessionId).orElse(null);
        var actor = people.actor(user, company, session);
        // Without a membership there, the lookup falls back to another company of this person.
        if (actor == null || !company.equals(actor.companyId())) throw Problem.notAllowed("You do not belong to this company.");
        try (var ignored = Actor.enter(actor)) {
            return work.get();
        }
    }
}
