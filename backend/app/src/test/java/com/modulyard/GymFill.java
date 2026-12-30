package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.GymDesk.*;
import static com.modulyard.RentalDesk.with;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class GymFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var g = new GymDesk(owner);
        var ada = g.member("Ada");
        g.enter(ada, null);
        owner.post("/api/gym/programmes/" + g.programme + "/give", with("member", ada)).ok();
        g.log(ada, 0, "A", set(g.squat, 40, 8)).ok();
        add(owner, MEASURE, with("memberId", ada, "weight", 70));
        add(owner, GOAL, with("memberId", ada, "kind", "WEIGHT", "target", 65));
        owner.post("/api/gym/members/" + ada + "/health", with("answers", List.of(with("yes", false), with("yes", false)), "signed", "Ada Berg")).ok();
        var locker = add(owner, "gym.locker", with("name", "1", "price", 5));
        add(owner, RENT, with("lockerId", locker, "memberId", ada));
        owner.post("/api/gym/lockers/charge").ok();
        var challenge = add(owner, CHALLENGE, with("name", "Ten visits", "kind", "VISITS", "lastDay", day(20), "target", 10));
        owner.post("/api/gym/challenges/" + challenge + "/join", with("member", ada)).ok();
        add(owner, CARE, with("memberId", ada, "how", "CALL", "result", "COMING"));
        add(owner, TRIAL, with("name", "Zoe", "phone", "0123456"));
        g.page(ada);
    }
}
