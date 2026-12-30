package com.modulyard.reports.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.ReportDrafts;
import com.modulyard.reports.internal.Builder.Definition;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the AI helper builds is an ordinary saved report. The person can change it like any other. */
@Component
class HelperReports implements ReportDrafts {

    private final Builder builder;
    private final SavedReports saved;
    private final Records records;
    private final Company.Current companies;
    private final JsonMapper json;

    HelperReports(Builder builder, SavedReports saved, Records records, Company.Current companies, JsonMapper json) {
        this.builder = builder;
        this.saved = saved;
        this.records = records;
        this.companies = companies;
        this.json = json;
    }

    @Override
    public String howTo() {
        return """
                The definition has "source" (a record type) and either "columns" (field names, for a plain list) or "measures" ([{"how": "COUNT", "SUM", "AVERAGE", "LOWEST" or "HIGHEST", "field"}]) with "by" ([{"field", "step"}], up to 3 groups). \
                Fields of lines are written lines.itemId, and fields of a linked record contactId>city. "across": true shows the last group as columns. \
                "period" is {"field": a date field, "preset": "THIS_MONTH", "LAST_MONTH", "THIS_QUARTER", "THIS_YEAR", "LAST_YEAR", "LAST_7", "LAST_30" or "CUSTOM", "from", "to"}. "filters" are as in find. "compare" is "NONE", "BEFORE" or "YEAR". \
                "sort" is a field for a list, or the number of the measure, starting at 0, to put the highest first. "look" is "TABLE", "BAR" or "FUNNEL".""";
    }

    private Definition read(JsonNode definition) {
        try {
            return json.treeToValue(definition, Definition.class);
        } catch (JacksonException e) {
            throw Problem.invalid("The definition is not written as it should be: " + e.getOriginalMessage());
        }
    }

    @Override
    public Draft tryOut(JsonNode definition) {
        var d = read(definition);
        if (!d.adds() && d.columns().isEmpty()) throw Problem.invalid("Choose columns, or something to add up.");
        var made = builder.make(d);
        if (made.result().problem() != null) throw Problem.invalid(made.result().problem());
        var type = records.type(d.source());
        var columns = made.result().columns().stream().map(Report.Column::title).toList();
        var parts = new ArrayList<Part>();
        parts.add(new Part("About", type.pluralTitle()));
        parts.add(new Part("Columns", String.join(", ", columns)));
        if (made.from() != null) parts.add(new Part("Period now", companies.get().date(made.from()) + " to " + companies.get().date(made.to())));
        if (!d.filters().isEmpty()) {
            var fields = records.fields(d.source(), d.filters().stream().map(Records.Filter::field).toList());
            parts.add(new Part("Only", d.filters().stream().map(f -> title(fields, f.field()) + " " + f.operator().replace('_', ' ') + (f.value() == null ? "" : " " + text(f.value()))).collect(Collectors.joining("\n"))));
        }
        return new Draft(parts, columns, made.result().rows().size());
    }

    private static String title(List<Field> fields, String name) {
        int dot = name.startsWith("custom.") ? -1 : name.indexOf('.');
        return fields.stream().filter(f -> f.name().equals(dot < 0 ? name : name.substring(0, dot))).findFirst()
                .map(f -> dot < 0 ? f.title() : f.lines().stream().filter(l -> l.name().equals(name.substring(dot + 1))).findFirst().map(Field::title).orElse(name)).orElse(name);
    }

    /** An id says nothing to a person. */
    private static String text(Object value) {
        var text = value instanceof List<?> all ? all.stream().map(String::valueOf).collect(Collectors.joining(", ")) : String.valueOf(value);
        return text.matches("(?s).*[0-9a-f]{8}-[0-9a-f]{4}-.*") ? "the chosen one" : text;
    }

    @Override
    public UUID save(String name, JsonNode definition) { return saved.add(new SavedReports.Change(name, "Built by the AI helper", false, read(definition), 0)).id(); }
}
