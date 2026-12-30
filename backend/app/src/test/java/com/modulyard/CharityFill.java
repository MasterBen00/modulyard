package com.modulyard;

import static com.modulyard.CharityDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class CharityFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new CharityDesk(owner);
        d.settings("taxPercent", 25, "taxText", "I agree");
        var ada = d.person("Ada");
        var appeal = d.appeal("fundId", d.fund("Roof", true), "amounts", List.of(with("amount", 20, "text", "A tile")), "news", List.of(with("date", day(0), "title", "Started")), "peoplePages", true);
        add(owner, FUNDRAISER, with("name", "Run", "appealId", appeal, "contactId", ada, "person", "Ada"));
        add(owner, GIVER, with("contactId", ada, "thankBy", "EMAIL", "statement", true, "address", "1 Street", "taxFrom", day(-10)));
        d.gift(100, "contactId", ada, "appealId", appeal, "tax", true);
        owner.post("/api/charity/promises", with("contactId", ada, "amount", 10, "every", "MONTH", "startsOn", day(3), "tax", false)).ok();
        owner.post("/api/charity/claims", with("from", day(-1), "to", day(0))).ok();
        var trust = add(owner, "contacts.contact", with("name", "Trust", "kind", "ORGANISATION", "customer", true));
        add(owner, GRANT, with("name", "Oven", "contactId", trust, "asked", 500, "tasks", List.of(with("text", "Report", "dueOn", day(20)))));
        add(owner, BOX, with("name", "Box 1", "days", 30));
        var help = add(owner, HELP, with("name", "Bo", "needs", "Food for a week", "people", 2));
        owner.post("/api/charity/help/" + help + "/decide", with("yes", true, "amount", 50, "tell", false)).ok();
        owner.post("/api/charity/help/" + help + "/give", with("kind", "GOODS", "what", "Rice", "amount", 5)).ok();
        var cleo = d.volunteer("Cleo", "contactId", ada);
        owner.post("/api/charity/shifts/" + d.shift(5, 10, 2) + "/people/" + cleo).ok();
    }
}
