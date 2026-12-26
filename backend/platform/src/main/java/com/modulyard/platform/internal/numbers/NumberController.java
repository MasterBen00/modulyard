package com.modulyard.platform.internal.numbers;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** How a company wants its document numbers to look. */
@RestController
@RequestMapping("/api/number-series")
class NumberController {

    private static final String PERMISSION = "platform.company.edit";

    record Look(String prefix, int digits, boolean yearly, boolean byBranch) {}
    record View(String kind, String title, Look look) {}

    private final List<NumberSeries> all;
    private final DSLContext db;
    private final History history;

    NumberController(org.springframework.beans.factory.ObjectProvider<NumberSeries> all, DSLContext db, History history) {
        this.all = all.stream().toList();
        this.db = db;
        this.history = history;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<View> list() {
        Actor.current().require(PERMISSION);
        var set = db.resultQuery("SELECT kind, prefix, digits, yearly, by_branch FROM platform.number_setting")
                .fetchMap(r -> r.get(0, String.class), r -> new Look(r.get(1, String.class), r.get(2, Integer.class), r.get(3, Boolean.class), r.get(4, Boolean.class)));
        return all.stream().map(s -> new View(s.kind(), s.title(), set.getOrDefault(s.kind(), new Look(s.kind(), 4, true, false)))).toList();
    }

    @PutMapping("/{kind}")
    @Transactional
    public void save(@PathVariable String kind, @RequestBody Look look) {
        var actor = Actor.current();
        actor.require(PERMISSION);
        var series = all.stream().filter(s -> s.kind().equals(kind)).findFirst().orElseThrow(Problem::notFound);
        var prefix = look.prefix() == null ? "" : look.prefix().strip().toUpperCase(Locale.ROOT);
        if (!prefix.matches("[A-Z0-9]{1,8}")) throw Problem.invalidField("prefix", "Use up to eight letters and numbers.");
        if (look.digits() < 1 || look.digits() > 9) throw Problem.invalidField("digits", "Use between 1 and 9.");
        for (var other : list()) {
            if (!other.kind().equals(kind) && other.look().prefix().equals(prefix)) throw Problem.invalidField("prefix", other.title() + " already use this. Two documents could get the same number.");
        }
        db.execute("""
                INSERT INTO platform.number_setting VALUES (?::uuid, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, kind) DO UPDATE SET prefix = excluded.prefix, digits = excluded.digits, yearly = excluded.yearly, by_branch = excluded.by_branch
                """, actor.companyId(), kind, prefix, look.digits(), look.yearly(), look.byBranch());
        history.add("company", actor.companyId(), "changed the numbers of " + series.title().toLowerCase(Locale.ROOT), Map.of("prefix", new History.Change(null, prefix)));
    }
}
