package com.modulyard.platform.internal.records;

import com.modulyard.platform.Approvable;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OrganisationTypes {

    @Bean
    RecordType branch() {
        return RecordType.forSetUp("organisation.branch", "Branch", "Branches", "platform.branch", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("code", "Short code"))
                .beforeSave(draft -> {
                    if (draft.get("code") == null) return;
                    draft.set("code", draft.text("code").toUpperCase(java.util.Locale.ROOT));
                    if (!draft.text("code").matches("[A-Z0-9]{1,6}")) draft.problem("code", "Use up to six letters and numbers, such as DHK.");
                });
    }

    @Bean
    RecordType department() {
        return RecordType.forSetUp("organisation.department", "Department", "Departments", "platform.department", "name", Field.text("name", "Name").asRequired().searchable());
    }

    /** Only useful with a module that asks for approvals, such as purchasing. */
    @Bean
    RecordType approvalRule(ObjectProvider<Approvable> approvables, ObjectProvider<Approvable.Category> category) {
        var kinds = approvables.stream().sorted(java.util.Comparator.comparing(Approvable::title)).flatMap(a -> Stream.of(a.type(), a.title())).toArray(String[]::new);
        var fields = new ArrayList<Field>(List.of(Field.text("name", "Name").asRequired().searchable(), Field.choice("appliesTo", "For", kinds).asRequired(), Field.link("approverId", "Ask this person", Field.MEMBER), Field.link("roleId", "Or anyone with this role", Field.ROLE), Field.of("step", "Step", Field.Kind.WHOLE_NUMBER).startingWith("1"),
                Field.of("aboveAmount", "When the amount is above", Field.Kind.MONEY), Field.of("abovePercent", "When a discount is above %", Field.Kind.DECIMAL).hiddenInList(), Field.link("departmentId", "Only from this department", "organisation.department").hiddenInList()));
        category.ifAvailable(c -> fields.add(Field.link("categoryId", "Only for items in", c.type()).hiddenInList()));
        fields.add(Field.of("days", "Too late after days", Field.Kind.WHOLE_NUMBER).hiddenInList());
        fields.add(Field.link("lateApproverId", "Then also ask", Field.MEMBER).hiddenInList());
        fields.add(Field.of("ownOk", "The approver may approve their own requests", Field.Kind.YES_NO).hiddenInList());
        return RecordType.forSetUp("organisation.approval_rule", "Approval rule", "Approval rules", "platform.approval_rule", "name", fields.toArray(Field[]::new)).beforeSave(d -> {
            if ((d.get("approverId") == null) == (d.get("roleId") == null)) d.problem("approverId", "Choose one person or one role.");
            d.setIfEmpty("step", 1);
            if (!(d.get("step") instanceof Integer step) || step < 1 || step > 9) d.problem("step", "Use a number from 1 to 9. Step 2 is asked after step 1 said yes.");
            if (d.get("days") instanceof Integer days && (days < 1 || days > 90)) d.problem("days", "Use a number from 1 to 90.");
            if (d.get("lateApproverId") != null && d.get("days") == null) d.problem("days", "Say after how many days.");
            for (var name : List.of("aboveAmount", "abovePercent")) if (d.number(name) != null && d.number(name).signum() < 0) d.problem(name, "This cannot be below zero.");
        });
    }

    @Bean
    ModuleManifest organisationManifest(RecordType branch, RecordType department, RecordType approvalRule, RecordType keepRule) {
        return new ModuleManifest("organisation", "Branches, departments and approvals", List.of(), Stream.concat(
                Stream.of(new Permission(CustomFields.MANAGE, "Add and remove custom fields", false), new Permission(OwnTypes.MANAGE, "Make own kinds of records", false), new Permission(Approvals.ANY, "Approve for somebody else", false)),
                Stream.of(branch, department, approvalRule, keepRule).flatMap(t -> t.permissions().stream())).toList());
    }
}
