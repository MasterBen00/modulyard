package com.modulyard.platform.internal.insight;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.Types;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Which first steps a new company has done. The web modules say what the steps are; a step is done when its first record exists. */
@RestController
class FirstStepsController {

    private static final int MOST = 100;

    /** @param begun the asked record types that have a record; @param people true when somebody else was invited or joined */
    record Steps(boolean hidden, List<String> begun, boolean people) {}
    record Hide(boolean hidden) {}

    private final DSLContext db;
    private final Types types;

    FirstStepsController(DSLContext db, Types types) {
        this.db = db;
        this.types = types;
    }

    @GetMapping("/api/first-steps")
    @Transactional(readOnly = true)
    public Steps steps(@RequestParam(defaultValue = "") List<String> types) {
        var company = owner().requireCompany();
        if (types.size() > MOST) throw Problem.invalid("Ask for at most " + MOST + " kinds of records.");
        var begun = types.stream().distinct().filter(key -> db.fetchSingle("SELECT EXISTS (SELECT 1 FROM " + this.types.get(key).source() + " x)").get(0, Boolean.class)).toList();
        var row = db.fetchSingle("""
                SELECT first_steps_hidden, (SELECT count(*) FROM platform.membership m WHERE m.company_id = c.id) > 1 OR EXISTS (SELECT 1 FROM platform.invitation i WHERE i.company_id = c.id)
                  FROM platform.company c WHERE c.id = ?::uuid""", company);
        return new Steps(row.get(0, Boolean.class), begun, row.get(1, Boolean.class));
    }

    @PostMapping("/api/first-steps/hide")
    @Transactional
    public void hide(@RequestBody Hide ask) {
        db.execute("UPDATE platform.company SET first_steps_hidden = ? WHERE id = ?::uuid", ask.hidden(), owner().requireCompany());
    }

    private static Actor owner() {
        var actor = Actor.current();
        if (!actor.everything()) throw Problem.notAllowed("Only an owner sees the first steps.");
        return actor;
    }
}
