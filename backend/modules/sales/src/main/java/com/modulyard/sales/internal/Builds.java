package com.modulyard.sales.internal;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Puts a product together from choices. Only combinations that the rules allow get on a quote or order. */
@RestController
@RequestMapping("/api/sales/builds")
class Builds {

    record Known(UUID id, String name, String about) {}
    /** @param blocked why it does not go with what is chosen, or null */
    record Choice(String name, BigDecimal extra, String blocked) {}
    record Question(String question, String kind, boolean optional, BigDecimal least, BigDecimal most, BigDecimal step, BigDecimal each, String answer, String problem, List<Choice> choices) {}
    record Part(String text, BigDecimal amount) {}
    record View(UUID id, String name, String about, List<Question> questions, List<Part> parts, BigDecimal price, String text, List<String> with, boolean ready) {}
    /** @param answers by question: the name of a choice, or a number */
    record Ask(String type, UUID record, Map<String, String> answers, BigDecimal quantity, Integer version) {}

    private static final List<String> KEPT = List.of("id", "section", "itemId", "description", "quantity", "unitId", "price", "discount", "taxGroupId", "optional", "chosen");

    private final DSLContext db;
    private final Records records;
    private final SalesRules rules;
    private final ItemLookup items;
    private final Company.Current companies;

    Builds(DSLContext db, Records records, SalesRules rules, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.rules = rules;
        this.items = items;
        this.companies = companies;
    }

    private static String plain(Object name) { return String.valueOf(name).strip().toLowerCase(Locale.ROOT); }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Known> all() {
        if (!Actor.current().can(Sales.QUOTE + ".create") && !Actor.current().can(Sales.ORDER + ".create")) return List.of();
        return db.fetch("SELECT id, name, about FROM sales.build WHERE archived_at IS NULL ORDER BY name, id").map(r -> new Known(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
    }

    /** What the rules say, in both directions. */
    private record Rules(List<Map<String, Object>> all, Map<String, String> questionOf) {

        /** @param chosen plain names of the choices so far; @return why this one cannot join them, or null */
        String against(String choice, String question, Set<String> chosen, Map<String, String> names) {
            var others = chosen.stream().filter(c -> !questionOf.get(c).equals(question)).toList();
            for (var r : all) {
                if (!"NOT_WITH".equals(r.get("kind"))) continue;
                String a = plain(r.get("choice")), b = plain(r.get("other"));
                var other = a.equals(choice) ? b : b.equals(choice) ? a : null;
                if (other != null && others.contains(other)) return r.get("why") != null ? (String) r.get("why") : "Does not go with " + names.get(other) + ".";
            }
            for (var chosenOne : others) {
                var problem = only(choice, chosenOne, names);
                if (problem == null) problem = only(chosenOne, choice, names);
                if (problem != null) return problem;
            }
            return null;
        }

        /** "Only with" several choices of one question means one of them is enough. */
        private String only(String choice, String other, Map<String, String> names) {
            var wanted = all.stream().filter(r -> "ONLY_WITH".equals(r.get("kind")) && plain(r.get("choice")).equals(choice) && questionOf.get(plain(r.get("other"))).equals(questionOf.get(other))).toList();
            if (wanted.isEmpty() || wanted.stream().anyMatch(r -> plain(r.get("other")).equals(other))) return null;
            var why = wanted.getFirst().get("why");
            return why != null ? (String) why : names.get(choice) + " only goes with " + wanted.stream().map(r -> names.get(plain(r.get("other")))).collect(Collectors.joining(" or ")) + ".";
        }
    }

    private View work(Rec build, Rec doc, Ask ask) {
        var company = companies.get();
        var answers = new HashMap<String, String>();
        if (ask.answers() != null) ask.answers().forEach((q, a) -> { if (a != null && !a.isBlank()) answers.put(plain(q), a.strip()); });
        var names = new HashMap<String, String>();
        var questionOf = new HashMap<String, String>();
        for (var c : build.lines("choices")) {
            names.put(plain(c.get("name")), (String) c.get("name"));
            questionOf.put(plain(c.get("name")), plain(c.get("question")));
        }
        var law = new Rules(build.lines("rules"), questionOf);
        var chosen = new HashSet<String>();
        for (var q : build.lines("questions")) {
            var a = answers.get(plain(q.get("question")));
            if ("CHOICE".equals(q.get("kind")) && a != null && plain(q.get("question")).equals(questionOf.get(plain(a)))) chosen.add(plain(a));
        }

        var item = items.get(build.link("itemId"));
        var line = new HashMap<String, Object>(Map.of("itemId", item.id(), "quantity", ask.quantity() == null ? BigDecimal.ONE : ask.quantity()));
        var base = rules.list(line, doc.link("contactId"), doc.date("date")).map(p -> p.amount()).orElse(BigDecimal.ZERO);
        var parts = new ArrayList<Part>(List.of(new Part(item.name(), base)));
        var said = new ArrayList<String>();
        var with = new ArrayList<String>();
        var questions = new ArrayList<Question>();
        var price = base;
        boolean ready = true;
        for (var q : build.lines("questions")) {
            var title = (String) q.get("question");
            var key = plain(title);
            var answer = answers.get(key);
            boolean optional = Boolean.TRUE.equals(q.get("optional"));
            String problem = null;
            var choices = new ArrayList<Choice>();
            BigDecimal least = (BigDecimal) q.get("least"), most = (BigDecimal) q.get("most"), step = (BigDecimal) q.get("step"), each = (BigDecimal) q.get("eachPrice");
            if ("NUMBER".equals(q.get("kind"))) {
                if (answer == null) problem = optional ? null : "";
                else {
                    BigDecimal n = null;
                    try { n = new BigDecimal(answer); } catch (NumberFormatException e) { problem = "Enter a number."; }
                    if (n != null && (n.precision() > 15 || n.scale() > 6)) problem = "Enter a shorter number.";
                    else if (n != null && least != null && n.compareTo(least) < 0) problem = "Enter " + company.number(least) + " or more.";
                    else if (n != null && most != null && n.compareTo(most) > 0) problem = "Enter " + company.number(most) + " or less.";
                    else if (n != null && step != null && n.subtract(least == null ? BigDecimal.ZERO : least).remainder(step).signum() != 0) problem = "It comes in steps of " + company.number(step) + (least == null ? "" : ", from " + company.number(least)) + ".";
                    else if (n != null) {
                        said.add(title + " " + company.number(n));
                        if (each != null && each.signum() != 0) {
                            var more = each.multiply(n).setScale(Company.decimals(company.currencyCode()), RoundingMode.HALF_UP);
                            parts.add(new Part(title + ": " + company.number(n) + " × " + company.money(each), more));
                            price = price.add(more);
                        }
                    }
                }
            } else {
                Map<String, Object> mine = null;
                for (var c : build.lines("choices")) {
                    if (!plain(c.get("question")).equals(key)) continue;
                    var name = (String) c.get("name");
                    var blocked = law.against(plain(name), key, chosen, names);
                    choices.add(new Choice(name, (BigDecimal) c.get("extra"), blocked));
                    if (answer != null && plain(name).equals(plain(answer))) { mine = c; problem = blocked; }
                }
                if (mine == null) problem = answer != null ? "Choose one from the list." : optional ? null : "";
                else {
                    answer = (String) mine.get("name");
                    said.add(answer);
                    var extra = (BigDecimal) mine.get("extra");
                    if (extra != null && extra.signum() != 0) { parts.add(new Part(answer, extra)); price = price.add(extra); }
                    if (mine.get("itemId") != null) with.add(company.number(mine.get("itemQuantity") == null ? BigDecimal.ONE : (BigDecimal) mine.get("itemQuantity")) + " × " + items.get((UUID) mine.get("itemId")).name());
                }
            }
            if (problem != null) ready = false;
            questions.add(new Question(title, (String) q.get("kind"), optional, least, most, step, each, answer, problem == null || problem.isEmpty() ? null : problem, choices));
        }
        var text = item.name() + (said.isEmpty() ? "" : ": " + String.join(", ", said));
        return new View(build.id(), build.text("name"), build.text("about"), questions, parts, price, text, with, ready && price.signum() >= 0);
    }

    private Rec draft(Ask ask) {
        if (!Sales.QUOTE.equals(ask.type()) && !Sales.ORDER.equals(ask.type()) || ask.record() == null) throw Problem.notFound();
        var doc = records.get(ask.type(), ask.record());
        if (!doc.is("state", "DRAFT")) throw Problem.conflict("This is no longer a draft. Start a change first.");
        return doc;
    }

    private Rec build(UUID id) { return Actor.withModuleRights(() -> records.get(Sales.BUILD, id)); }

    /** What it costs so far, and what still goes with it. Changes nothing. */
    @PostMapping("/{id}/try")
    @Transactional(readOnly = true)
    public View look(@PathVariable UUID id, @RequestBody Ask ask) {
        var doc = draft(ask);
        return work(build(id), doc, ask);
    }

    @PostMapping("/{id}/use")
    @Transactional
    public void use(@PathVariable UUID id, @RequestBody Ask ask) {
        var doc = draft(ask);
        var build = build(id);
        if (build.archived()) throw Problem.conflict("This product is no longer sold.");
        if (ask.quantity() == null || ask.quantity().signum() <= 0) throw Problem.invalidField("quantity", "Enter more than zero.");
        var view = work(build, doc, ask);
        if (!view.ready()) throw Problem.invalid(view.questions().stream().map(Question::problem).filter(Objects::nonNull).findFirst().orElse("Answer every question first."));
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : doc.lines("lines")) {
            var copy = new HashMap<String, Object>();
            for (var name : KEPT) if (line.get(name) != null) copy.put(name, line.get(name));
            lines.add(copy);
        }
        lines.add(new HashMap<>(Map.of("itemId", build.link("itemId"), "description", view.text(), "quantity", ask.quantity(), "price", view.price())));
        // What a choice is made of leaves the stock too. Its price is in the line above.
        var parts = new LinkedHashMap<UUID, BigDecimal>();
        for (var q : view.questions()) for (var c : build.lines("choices"))
            if ("CHOICE".equals(q.kind()) && c.get("itemId") != null && plain(c.get("question")).equals(plain(q.question())) && q.answer() != null && plain(c.get("name")).equals(plain(q.answer())))
                parts.merge((UUID) c.get("itemId"), ask.quantity().multiply(c.get("itemQuantity") == null ? BigDecimal.ONE : (BigDecimal) c.get("itemQuantity")), BigDecimal::add);
        parts.forEach((item, quantity) -> lines.add(new HashMap<>(Map.of("itemId", item, "description", "Included: " + items.get(item).name(), "quantity", quantity, "price", BigDecimal.ZERO))));
        records.change(ask.type(), ask.record(), ask.version() == null ? doc.version() : ask.version(), Map.of("lines", lines));
    }

    @Configuration
    static class Types {

        @Bean
        RecordType salesBuild() {
            return RecordType.forSetUp(Sales.BUILD, "Product to put together", "Products to put together", "sales.build", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("itemId", "Sold as this item, with its price as the start", Catalogue.ITEM).asRequired(),
                    Field.of("about", "Shown to the seller", Kind.LONG_TEXT).hiddenInList(),
                    Field.lines("questions", "What the seller asks", "sales.build_question", Field.text("question", "Question, such as Colour").asRequired(), Field.choice("kind", "Answer", "CHOICE", "One of the choices", "NUMBER", "A number").asRequired(), Field.of("optional", "Can be left open", Kind.YES_NO),
                            Field.of("least", "Number from", Kind.DECIMAL), Field.of("most", "To", Kind.DECIMAL), Field.of("step", "In steps of", Kind.DECIMAL), Field.of("eachPrice", "Price for each one", Kind.MONEY)),
                    Field.lines("choices", "Choices", "sales.build_choice", Field.text("question", "Of the question").asRequired(), Field.text("name", "Choice, such as Red").asRequired(), Field.of("extra", "Costs more, or less with a minus", Kind.MONEY), Field.link("itemId", "Item that goes with it", Catalogue.ITEM), Field.of("itemQuantity", "How many of it", Kind.DECIMAL)),
                    Field.lines("rules", "What goes with what", "sales.build_rule", Field.text("choice", "This choice").asRequired(), Field.choice("kind", "Goes", "ONLY_WITH", "only with", "NOT_WITH", "not with").asRequired(), Field.text("other", "That choice").asRequired(), Field.text("why", "Why, for the seller")))
                    .beforeSave(Types::check);
        }

        private static void check(Draft d) {
            var kinds = new HashMap<String, String>();
            var questions = d.lines("questions");
            if (questions.isEmpty()) d.problem("questions", "Add at least one question.");
            for (int i = 0; i < questions.size(); i++) {
                var q = questions.get(i);
                if (q.get("question") == null) continue;
                if (kinds.put(plain(q.get("question")), String.valueOf(q.get("kind"))) != null) d.problem("questions." + i + ".question", "There are two questions with this name.");
                if ("CHOICE".equals(q.get("kind"))) for (var field : List.of("least", "most", "step", "eachPrice")) q.put(field, null);
                if (q.get("step") instanceof BigDecimal n && n.signum() <= 0) d.problem("questions." + i + ".step", "Enter more than zero.");
                if (q.get("least") instanceof BigDecimal a && q.get("most") instanceof BigDecimal b && b.compareTo(a) < 0) d.problem("questions." + i + ".most", "This is below the first number.");
            }
            var of = new HashMap<String, String>();
            var choices = d.lines("choices");
            for (int i = 0; i < choices.size(); i++) {
                var c = choices.get(i);
                if (c.get("name") == null || c.get("question") == null) continue;
                if (c.get("extra") == null) c.put("extra", BigDecimal.ZERO);
                if (!"CHOICE".equals(kinds.get(plain(c.get("question"))))) d.problem("choices." + i + ".question", "Type the name of a question above that has choices.");
                // Rules name a choice, so one name may not mean two things.
                if (of.put(plain(c.get("name")), plain(c.get("question"))) != null) d.problem("choices." + i + ".name", "Another choice has this name already.");
                if (c.get("itemQuantity") instanceof BigDecimal n && n.signum() <= 0) d.problem("choices." + i + ".itemQuantity", "Enter more than zero.");
            }
            for (var q : questions) if ("CHOICE".equals(q.get("kind")) && q.get("question") != null && !of.containsValue(plain(q.get("question")))) d.problem("choices", q.get("question") + " has no choices yet.");
            var law = d.lines("rules");
            for (int i = 0; i < law.size(); i++) {
                String a = plain(law.get(i).get("choice")), b = plain(law.get(i).get("other"));
                if (!of.containsKey(a)) d.problem("rules." + i + ".choice", "Type the name of a choice above.");
                if (!of.containsKey(b)) d.problem("rules." + i + ".other", "Type the name of a choice above.");
                else if (Objects.equals(of.get(a), of.get(b))) d.problem("rules." + i + ".other", "Choose one of another question.");
            }
        }
    }
}
