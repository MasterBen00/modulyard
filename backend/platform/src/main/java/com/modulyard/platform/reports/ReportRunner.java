package com.modulyard.platform.reports;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.internal.records.Values;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Makes any module's report for the current person. */
@Component
public class ReportRunner {

    public record View(String key, String title, String about, List<Field> questions) {}
    /** @param madeAt when these figures were read */
    public record Made(String title, Map<String, Object> answers, Report.Result result, OffsetDateTime madeAt) {}

    private final Map<String, Report> reports = new LinkedHashMap<>();
    private final Company.Current companies;
    private final Careful careful;
    private final ActorLookup people;

    ReportRunner(ObjectProvider<Report> reports, Company.Current companies, Careful careful, ActorLookup people) {
        this.people = people;
        reports.stream().forEach(r -> {
            if (this.reports.put(r.key(), r) != null) throw new IllegalStateException("Two reports are called " + r.key());
        });
        this.companies = companies;
        this.careful = careful;
    }

    /** The reports this person may see. */
    public List<View> all() {
        var actor = Actor.current();
        actor.requireCompany();
        return reports.values().stream().filter(r -> actor.scopeOf(r.permission()).equals(Optional.of(Scope.ALL)))
                .map(r -> new View(r.key(), r.title(), r.about(), r.questions())).toList();
    }

    /**
     * Not inside a transaction.
     *
     * @param given answers as text; dates left out start with this financial year and end today. "companies" holds the ids of
     *              several companies to put side by side, "column" the title of what to compare, and "rates" what one unit of
     *              their money is in ours, as "id:rate,id:rate"
     */
    public Made make(String key, Map<String, String> given) {
        var chosen = given.get("companies");
        return chosen == null || chosen.isBlank() ? one(key, given) : together(key, given, chosen);
    }

    /** Each company is asked as this person, with the rights they have there. */
    private Made together(String key, Map<String, String> given, String chosen) {
        var me = Actor.current();
        if (me.userId() == null || me.keyRole() != null) throw Problem.notAllowed("Only a person can put companies side by side.");
        var ids = java.util.Arrays.stream(chosen.split(",")).map(String::strip).distinct().toList();
        if (ids.size() > 12) throw Problem.invalidField("companies", "Choose at most 12 companies.");
        var report = reports.get(key);
        if (report == null) throw Problem.notFound();
        for (var q : report.questions()) {
            if (q.kind() == Kind.LINK && given.get(q.name()) != null && !given.get(q.name()).isBlank()) throw Problem.invalidField(q.name(), "Leave this empty: a record is only in one company.");
        }
        var ours = careful.read(() -> companies.get());
        var same = new HashMap<>(given);
        // The same days for everybody, also where a financial year starts in another month.
        careful.read(() -> answers(report, given)).forEach((name, value) -> { if (value instanceof LocalDate) same.put(name, value.toString()); });
        var rates = Combined.rates(given.get("rates"));
        var parts = new java.util.ArrayList<Combined.Part>();
        Made last = null;
        for (var id : ids) {
            Actor there;
            try {
                there = people.actor(me.userId(), java.util.UUID.fromString(id), me.sessionId());
            } catch (IllegalArgumentException e) {
                throw Problem.notFound();
            }
            if (there == null || !id.equals(String.valueOf(there.companyId()))) throw Problem.notFound();
            try (var ignored = Actor.enter(there)) {
                var company = careful.read(() -> companies.get());
                var rate = company.currencyCode().equals(ours.currencyCode()) ? java.math.BigDecimal.ONE : rates.get(id);
                if (rate == null) throw Problem.invalidField("rates", "Enter what 1 " + company.currencyCode() + " of " + company.name() + " is in " + ours.currencyCode() + ".");
                try {
                    last = one(key, same);
                } catch (Problem problem) {
                    throw problem.status() == 403 ? Problem.notAllowed("Your role in " + company.name() + " does not include this report.") : problem;
                }
                parts.add(new Combined.Part(company.name(), rate, last.result()));
            }
        }
        return new Made(report.title(), last.answers(), Combined.of(parts, given.get("column"), Company.decimals(ours.currencyCode())), last.madeAt());
    }

    private Made one(String key, Map<String, String> given) {
        var report = reports.get(key);
        if (report == null) throw Problem.notFound();
        // Totals over only some records would be misleading.
        if (Actor.current().require(report.permission()) != Scope.ALL) throw Problem.notAllowed("This report needs access to every record.");
        return careful.read(() -> {
            var answers = answers(report, given);
            return new Made(report.title(), answers, report.make().apply(new Report.Answers(answers)), ReportsCopy.moment());
        });
    }

    private Map<String, Object> answers(Report report, Map<String, String> given) {
        var company = companies.get();
        var today = company.today();
        var answers = new HashMap<String, Object>();
        var problems = new LinkedHashMap<String, String>();
        for (var question : report.questions()) {
            try {
                var value = Values.read(question, given.get(question.name()));
                if (value == null && question.kind() == Kind.DATE) value = question.name().equals("from") ? company.yearStart(today) : today;
                if (value == null && question.required()) problems.put(question.name(), "Fill this in.");
                answers.put(question.name(), value);
            } catch (Values.Wrong e) {
                problems.put(question.name(), e.getMessage());
            }
        }
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        if (answers.get("from") instanceof LocalDate from && answers.get("to") instanceof LocalDate to && to.isBefore(from)) throw Problem.invalidField("to", "This is before the first day.");
        return answers;
    }
}
