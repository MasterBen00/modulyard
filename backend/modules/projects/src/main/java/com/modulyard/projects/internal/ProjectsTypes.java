package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.records.Records;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ProjectsTypes {

    // Not named ".view", so new Staff roles do not start with them.
    static final String MONEY = "projects.money.see";
    static final String REPORTS = "projects.reports.see";
    static final String APPROVE = "projects.time.approve";
    static final String BILL = "projects.project.bill";
    static final String SETTINGS = "projects.settings.manage";

    private static final String[] BILLING = {"TIME", "By time", "FIXED", "Fixed price", "MILESTONE", "By milestone", "PREPAID", "Prepaid hours", "MEASURED", "By measured work", "NONE", "Not billed"};

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData projectsPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Projects", "projects.project"),
                com.modulyard.platform.PersonalData.Place.of("Things they asked for", "projects.request").where("lower(t.email) = who.email").erase("name = 'Erased'", "email"));
    }

    @Bean
    static ModuleTables projectsTables() {
        return new ModuleTables("projects", List.of("contacts", "catalogue", "accounting"));
    }

    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }

    @Bean
    RecordType projectRole() {
        return new RecordType(ROLE, "Project role", "Project roles", "projects.project_role", "name", Field.text("name", "Name").asRequired().searchable());
    }

    @Bean
    RecordType projectTemplate(ProjectPlans plans) {
        return new RecordType(TEMPLATE, "Project template", "Project templates", "projects.template", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("billing", "Billing", BILLING), Field.of("budgetHours", "Budget in hours", Kind.DECIMAL),
                Field.of("description", "Description", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "Tasks", "projects.template_task", Field.text("name", "Task").asRequired(), Field.of("startDay", "Starts after days", Kind.WHOLE_NUMBER).startingWith("0"), Field.of("days", "Takes days", Kind.WHOLE_NUMBER).startingWith("1"),
                        Field.of("plannedHours", "Planned hours", Kind.DECIMAL), Field.of("milestone", "Milestone", Kind.YES_NO), Field.of("waitsFor", "Waits for line", Kind.WHOLE_NUMBER), Field.of("partOf", "Part of line", Kind.WHOLE_NUMBER)))
                .beforeSave(plans::checkTemplate);
    }

    @Bean
    RecordType projectPlan(DSLContext db, ProjectPlans plans, org.springframework.beans.factory.ObjectProvider<ProjectLog> log) {
        return new RecordType(PROJECT, "Project", "Projects", "projects.project", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("number", "Number").asReadOnly().searchable(),
                Field.link("contactId", "Client", Contacts.CONTACT).choosingFrom("customer=true"),
                Field.choice("state", "Status", "PLANNED", "Planned", "ACTIVE", "Active", "PAUSED", "On hold", "DONE", "Finished", "CANCELLED", "Cancelled").startingWith("ACTIVE"),
                Field.link("managerId", "Manager", Field.MEMBER), Field.link("templateId", "Start from template", TEMPLATE).hiddenInList(), Field.of("startsOn", "Starts", Kind.DATE).startingWith("TODAY"), Field.of("endsOn", "Ends", Kind.DATE),
                Field.choice("billing", "Billing", BILLING), Field.of("price", "Fixed price", Kind.MONEY).hiddenInList().sensitive(MONEY), Field.link("itemId", "Bill as this service", Catalogue.ITEM).hiddenInList(),
                Field.of("budget", "Budget for all costs", Kind.MONEY).hiddenInList().sensitive(MONEY), Field.of("budgetHours", "Budget in hours", Kind.DECIMAL).hiddenInList(),
                Field.of("costMarkup", "Added to costs the client pays, in %", Kind.DECIMAL).hiddenInList().sensitive(MONEY), Field.of("holdPercent", "Client holds back from each invoice, in %", Kind.DECIMAL).hiddenInList().sensitive(MONEY), Field.of("holdUntil", "Held back until", Kind.DATE).hiddenInList().sensitive(MONEY),
                Field.link("costCentreId", "Label for its bills and expenses", Accounting.COST_CENTRE).asReadOnly().hiddenInList(),
                Field.link("workflowId", "Workflow with own steps", WORKFLOW).hiddenInList(),
                Field.of("planSavedOn", "Plan saved on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.lines("members", "Members", "projects.project_member", Field.link("userId", "Person", Field.MEMBER).asRequired(), Field.link("roleId", "Role", ROLE)),
                Field.of("description", "Description", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(plans::checkProject).afterSave(p -> { plans.afterProject(p); Workflows.project(db, p); })
                // A printed project may go to the client, so what is only for us stays off it.
                .beforeSave(d -> { if (d.number("costMarkup") != null && (d.number("costMarkup").signum() < 0 || d.number("costMarkup").compareTo(java.math.BigDecimal.valueOf(1000)) > 0)) d.problem("costMarkup", "Use between 0 and 1,000."); })
                .beforeSave(d -> { if (d.number("holdPercent") != null && (d.number("holdPercent").signum() < 0 || d.number("holdPercent").compareTo(java.math.BigDecimal.valueOf(50)) > 0)) d.problem("holdPercent", "Use between 0 and 50."); })
                .printed(r -> "Project", r -> null, "costMarkup", "holdPercent", "holdUntil", "price", "budget", "budgetHours", "billing", "itemId", "costCentreId", "templateId", "planSavedOn", "workflowId", "members.roleId", "ownerId")
                .action(new Action("save_plan", "Save this plan to compare later", PROJECT + ".edit", true, r -> true, r -> log.getObject().savePlan(r)))
                .action(new Action("template", "Save as template", TEMPLATE + ".create", false, r -> true, plans::saveAsTemplate));
    }

    @Bean
    RecordType projectTask(com.modulyard.platform.Notifications notifications, ProjectPlans plans, DSLContext db, ObjectProvider<Records> records, Jobs jobs, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        return new RecordType(TASK, "Task", "Tasks", "projects.task", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(),
                Field.choice("state", "State", "TODO", "To do", "DOING", "Doing", "CHECKING", "Checking", "DONE", "Done").startingWith("TODO"), Field.text("step", "Step").hiddenInList(),
                Field.choice("priority", "Priority", "LOW", "Low", "NORMAL", "Normal", "HIGH", "High", "URGENT", "Urgent").startingWith("NORMAL"),
                Field.of("startsOn", "Starts", Kind.DATE), Field.of("dueOn", "Due", Kind.DATE), Field.of("labels", "Labels", Kind.TAGS), Field.link("partOfId", "Part of task", TASK).hiddenInList(),
                Field.of("plannedHours", "Planned hours", Kind.DECIMAL), Field.of("points", "Points, how big it is", Kind.WHOLE_NUMBER).hiddenInList(), Field.link("sprintId", "Sprint", SPRINT).hiddenInList(), Field.of("notBillable", "Not billable", Kind.YES_NO).hiddenInList(),
                Field.of("milestone", "Milestone", Kind.YES_NO).hiddenInList(), Field.of("amount", "Bill when done", Kind.MONEY).hiddenInList().sensitive(MONEY),
                Field.lines("people", "People", "projects.task_person", Field.link("userId", "Person", Field.MEMBER).asRequired()),
                Field.lines("checklist", "Checklist", "projects.task_check", Field.text("text", "To check").asRequired(), Field.of("done", "Done", Kind.YES_NO)),
                Field.lines("waits", "Waits for", "projects.task_wait", Field.link("taskId", "Task", TASK).asRequired()),
                Field.choice("repeats", "Repeats", "DAILY", "Every day", "WEEKLY", "Every week", "MONTHLY", "Every month").hiddenInList(), Field.of("every", "Repeat every (days, weeks or months)", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("repeatUntil", "Repeat until", Kind.DATE).hiddenInList(),
                Field.of("doneOn", "Done on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("savedDueOn", "Due in the saved plan", Kind.DATE).asReadOnly().hiddenInList(), Field.link("nextId", "Next one", TASK).asReadOnly().hiddenInList(),
                Field.of("description", "Description", Kind.LONG_TEXT).hiddenInList(), Field.of("clientSees", "The client sees it", Kind.YES_NO).hiddenInList(), Field.of("clientText", "What the client reads", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("clientAnswer", "Answer of the client", "ASKED", "Asked", "YES", "Approved", "CHANGES", "Wants changes").asReadOnly().hiddenInList(), Field.of("clientNote", "What the client wrote", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .action(new Action("ask_client", "Ask the client to approve", TASK + ".edit", false, t -> !t.is("clientAnswer", "ASKED"), t -> ClientPage.ask(db, records.getObject(), jobs, companies, webUrl, t)))
                .sortedBy("dueOn").beforeSave(d -> { Workflows.task(db, d); plans.checkTask(d); }).afterSave(t -> { plans.afterTask(t); RequestForms.done(db, jobs, notifications, companies, t); }).beforeArchive(plans::archiveTask)
                .printed(r -> "Task", r -> null, "amount", "plannedHours", "notBillable", "savedDueOn", "points", "sprintId", "ownerId");
    }

    @Bean
    RecordType projectRate(ProjectTime time) {
        return new RecordType(RATE, "Rate", "Rates", "projects.rate", "name", Field.text("name", "For").asReadOnly().searchable(), Field.link("userId", "Person", Field.MEMBER), Field.link("roleId", "Role", ROLE), Field.link("projectId", "Project", PROJECT), Field.link("taskId", "Task", TASK),
                Field.of("rate", "Price per hour", Kind.MONEY).sensitive(MONEY), Field.of("costRate", "Cost per hour", Kind.MONEY).sensitive(MONEY), Field.of("startsOn", "From", Kind.DATE), Field.of("endsOn", "Until", Kind.DATE))
                .beforeSave(time::checkRate);
    }

    @Bean
    RecordType projectTimeEntry(ProjectTime time) {
        return new RecordType(TIME, "Time entry", "Time entries", "projects.time_entry", "name", Field.text("name", "Entry").asReadOnly().hiddenInList(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"), Field.link("userId", "Person", Field.MEMBER),
                Field.link("projectId", "Project", PROJECT).asRequired(), Field.link("taskId", "Task", TASK), Field.of("hours", "Hours", Kind.DECIMAL).asRequired(), Field.of("note", "What was done", Kind.LONG_TEXT).searchable(),
                Field.of("notBillable", "Not billable", Kind.YES_NO), Field.choice("state", "State", "DRAFT", "Not sent", "SENT", "Waiting for approval", "APPROVED", "Approved", "CORRECTED", "Replaced by a correction").asReadOnly(),
                Field.of("rate", "Price per hour", Kind.MONEY).asReadOnly().hiddenInList().sensitive(MONEY), Field.text("rateFrom", "Price comes from").asReadOnly().hiddenInList().sensitive(MONEY),
                Field.of("costRate", "Cost per hour", Kind.MONEY).asReadOnly().hiddenInList().sensitive(MONEY), Field.text("costFrom", "Cost comes from").asReadOnly().hiddenInList().sensitive(MONEY),
                Field.link("approverId", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("approvedOn", "Approved on", Kind.DATE).asReadOnly().hiddenInList(), Field.link("correctsId", "Corrects", TIME).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(time::checkTime).lockedWhen(ProjectsTypes::locked)
                .printed(r -> "Time entry", r -> null, "rate", "rateFrom", "costRate", "costFrom", "ownerId")
                .action(new Action("send", "Send for approval", TIME + ".create", false, in("DRAFT"), time::send))
                .action(new Action("approve", "Approve", APPROVE, false, in("SENT"), time::approve))
                .action(new Action("return", "Send back", APPROVE, false, in("SENT"), r -> time.sendBack(r, null)))
                .action(new Action("back", "Take back", TIME + ".create", false, in("SENT"), time::takeBack));
    }

    private static Optional<String> locked(Rec time) {
        return switch (time.text("state")) {
            case "DRAFT" -> Optional.empty();
            case "SENT" -> Optional.of("This waits for approval. Take it back to change it.");
            case "APPROVED" -> Optional.of("This was approved, so it only changes through a correction.");
            default -> Optional.of("A correction took the place of this entry.");
        };
    }

    @Bean
    ModuleManifest projectsManifest(RecordType projectWorkItem, RecordType projectMeasurement, RecordType projectSiteDay, RecordType projectSubcontract, RecordType projectWorkflow, RecordType projectRequestForm, RecordType projectPlan, RecordType projectTask, RecordType projectTimeEntry, RecordType projectTemplate, RecordType projectRole, RecordType projectRate, RecordType projectHourPack, RecordType projectLogEntry, RecordType projectSprint, RecordType projectBooking, RecordType projectChangeOrder) {
        var all = new ArrayList<Permission>(List.of(new Permission(MONEY, "See prices, costs, budgets and profit of projects", false), new Permission(APPROVE, "Approve time, and enter it for others", false),
                new Permission(BILL, "Start invoices from projects", false), new Permission(REPORTS, "See project reports with everyone's time", false), new Permission(SETTINGS, "Change project settings", false), new Permission(Construction.APPROVE, "Approve what was measured on site", false)));
        for (var type : List.of(projectPlan, projectTask, projectTimeEntry, projectTemplate, projectRole, projectRate, projectHourPack, projectLogEntry, projectSprint, projectBooking, projectWorkflow, projectRequestForm, projectWorkItem, projectMeasurement, projectSiteDay, projectSubcontract)) for (var p : type.permissions()) {
            all.add(p.forStaff(type == projectTimeEntry ? Staff.OWN : type == projectPlan && !p.key().endsWith(".view") || type == projectRate || type == projectHourPack || type == projectSubcontract || type == projectWorkItem && !p.key().endsWith(".view") || type == projectBooking ? Staff.NOTHING : Staff.USUAL));
        }
        projectChangeOrder.permissions().forEach(p -> all.add(p.forStaff(Staff.NOTHING)));
        all.add(new Permission(ChangeOrders.APPROVE, "Approve project change orders", false, Staff.NOTHING));
        return new ModuleManifest("projects", "Projects", List.of("contacts", "catalogue", "accounting"), all);
    }

    @Bean NumberSeries projectNumbers() { return new NumberSeries("PRJ", "Projects"); }
}
