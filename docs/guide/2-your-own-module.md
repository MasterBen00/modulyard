# Tutorial: a workshop module

You will turn the plain "Repair job" from [the first page](1-start.md) into something a workshop can use: numbered jobs, rules, a button, a morning reminder and a panel beside the job. It takes about half an hour.

All code on this page is built and tested with every Modulyard release, so you can copy it as it is. Read this page in the `docs` folder of **your app**: there it already has the Java package of your app. Anywhere else, put your own package in place of `com.example.wholesale`.

If you skipped the first page, make the module now:

```powershell
node cli/modulyard.mjs module workshop --title Workshop --record "Repair job" --fields "customer:link(contacts.contact), promised on:date, price:money, state:choice(New|In work|Done)!, notes:long"
```

## Or describe it

You can also say in plain words what you need, and let an AI plan the module:

```powershell
node cli/modulyard.mjs describe "I need a module for car parking, with permits for people who live here and a price for each stay"
```

1. This writes `module-question.txt`. Paste all of it into any AI chat, such as Claude or ChatGPT.
2. Save the answer as `plan.json` in the folder of your app.
3. Look at the plan, and say yes:

```powershell
node cli/modulyard.mjs describe --plan plan.json
```

You get the records with their fields, links, numbers and steps, the lists and forms, and tests. With a key from [platform.claude.com](https://platform.claude.com) in `ANTHROPIC_API_KEY`, the command asks Claude by itself. That costs a few cents.

The AI only writes the plan, never code. The command checks the plan and writes the code itself, the same kind as on this page. So read on to add the rules that only your business has. The question holds your words and the names of the records in your app, and no data.

Steps go one way, from the first to the last, and anybody who may edit the record may press the button. Calculations, reports and special pages are not planned. Add those yourself.

## What you have

| File | What it is |
|---|---|
| `backend/modules/workshop/.../workshop/Workshop.java` | names other modules may use |
| `backend/modules/workshop/.../internal/WorkshopModule.java` | tells the core what the module is called and which modules it needs |
| `backend/modules/workshop/.../internal/RepairJobType.java` | the fields and rules of a repair job |
| `backend/modules/workshop/.../db/migration/workshop/V1__workshop.sql` | its table |
| `web/src/modules/workshop/index.ts` | its place in the menu, its icon, and your own screens |
| `backend/app/src/test/java/com/modulyard/Workshop*.java` | its tests |

Everything in `internal` is private to the module. A test stops other modules from using it.

## 1. Give each job a number

The table needs a column. Never change a migration that has already run. Add the next one.

In `backend/modules/workshop/src/main/resources/db/migration/workshop/V2__job_number.sql`:

```sql
ALTER TABLE workshop.repair_job ADD COLUMN number text NOT NULL DEFAULT 'New';
```

## 2. Add the rules

In `backend/modules/workshop/src/main/java/com/example/wholesale/workshop/internal/RepairJobType.java`:

```java
package com.example.wholesale.workshop.internal;

import com.example.wholesale.workshop.Workshop;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RepairJobType {

    // Records needs the record types, and this record type needs Records. Asking for it later breaks the circle.
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final Company.Current companies;

    RepairJobType(ObjectProvider<Records> records, Numbers numbers, Company.Current companies) {
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
    }

    /** People choose how the number looks under Settings, Numbering. */
    @Bean
    NumberSeries repairJobNumbers() {
        return new NumberSeries("JOB", "Repair jobs");
    }

    @Bean
    RecordType workshopRepairJob() {
        return new RecordType(Workshop.REPAIR_JOB, "Repair job", "Repair jobs", "workshop.repair_job", "name",
                Field.text("number", "Number").asReadOnly().searchable(),
                Field.text("name", "What is broken").asRequired().searchable(),
                Field.link("customerId", "Customer", "contacts.contact"),
                Field.of("promisedOn", "Promised on", Kind.DATE),
                Field.of("price", "Price", Kind.MONEY),
                Field.choice("state", "State", "NEW", "New", "IN_WORK", "In work", "DONE", "Done").asReadOnly().startingWith("NEW"),
                Field.of("notes", "Notes", Kind.LONG_TEXT).hiddenInList())
            .sortedBy("-number")
            .beforeSave(this::check)
            .lockedWhen(job -> job.text("state").equals("DONE") ? Optional.of("This job is done, so it can no longer be changed.") : Optional.empty())
            .action(new RecordType.Action("start", "Start work", Workshop.REPAIR_JOB + ".edit", false, job -> job.text("state").equals("NEW"), job -> move(job, "IN_WORK", "started")))
            .action(new RecordType.Action("finish", "Finish", Workshop.REPAIR_JOB + ".edit", true, job -> job.text("state").equals("IN_WORK"), this::finish))
            .printed(job -> "Repair job " + job.text("number"), job -> "Please bring this paper when you collect it.", "notes");
    }

    /** Runs before every save, in the same transaction. A problem is shown beside its field, and nothing is saved. */
    private void check(Draft job) {
        var today = companies.get().today();
        if (job.date("promisedOn") != null && job.isNew() && job.date("promisedOn").isBefore(today)) job.problem("promisedOn", "This day has already passed.");
        if (job.number("price") != null && job.number("price").signum() < 0) job.problem("price", "The price cannot be below zero.");
        if (job.isNew() && job.problems().isEmpty()) job.set("number", numbers.next("JOB", today));
    }

    private void finish(Rec job) {
        if (job.number("price") == null) throw Problem.invalid("Fill in the price first, so the customer can be told.");
        move(job, "DONE", "finished");
    }

    /** `set` is for our own code: it may change read-only fields. The last words appear in the job's history. */
    private void move(Rec job, String state, String action) {
        records.getObject().set(Workshop.REPAIR_JOB, job.id(), Map.of("state", state), action);
    }
}
```

What each part gives you:

- `asReadOnly()` on the state: people change it with the buttons, never by typing.
- `action(...)`: a button on the record. It also works through the API, and is checked against the permission you name.
- `printed(...)`: a "Print" button that makes a PDF with the company's logo. The notes stay inside the workshop.

## 3. Remind the owner in the morning

Provide a `Daily` bean and it runs once a day for each company, early in the morning there.

In `backend/modules/workshop/src/main/java/com/example/wholesale/workshop/internal/PromisedToday.java`:

```java
package com.example.wholesale.workshop.internal;

import com.example.wholesale.workshop.Workshop;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class PromisedToday implements Daily {

    private final Records records;
    private final Notifications notifications;

    PromisedToday(Records records, Notifications notifications) {
        this.records = records;
        this.notifications = notifications;
    }

    @Override
    public void run(LocalDate today) {
        var due = Records.Query.all().where("promisedOn", "is", today.toString()).where("state", "not", "DONE");
        for (var job : records.find(Workshop.REPAIR_JOB, due).rows()) {
            if (job.link("ownerId") == null) continue;
            notifications.remind(Notifications.Kind.REMINDER, List.of(job.link("ownerId")), "Promised for today: " + job.text("number") + ", " + job.text("name"), Workshop.REPAIR_JOB, job.id());
        }
    }
}
```

## 4. Test it

Tests run the whole app against a real database, and use it like a browser does. [Testing](4-testing.md) lists the helpers.

In `backend/app/src/test/java/com/modulyard/WorkshopRulesTest.java`:

```java
package com.modulyard;

import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorkshopRulesTest extends IntegrationTest {

    private static final String JOBS = "/api/records/workshop.repair_job";

    @Test
    void aJobIsNumberedStartedAndFinished() {
        var owner = signUp("Meghna Repairs");
        var job = JOBS + "/" + add(owner, "workshop.repair_job", Map.of("name", "Fix the lamp", "state", "DONE"));
        var values = owner.get(job).ok().body().get("record").get("values");
        assertThat(values.get("number").asString()).startsWith("JOB-");
        // A person cannot type the state.
        assertThat(values.get("state").asString()).isEqualTo("NEW");

        owner.post(job + "/actions/start").ok();
        owner.post(job + "/actions/finish").is(422);
        owner.put(job, Map.of("version", 2, "values", Map.of("price", "450"))).ok();
        owner.post(job + "/actions/finish").ok();
        owner.put(job, Map.of("version", 4, "values", Map.of("price", "1"))).is(422);
    }

    @Test
    void theOwnerIsRemindedOnTheDay() throws Exception {
        var owner = signUp("Reminder Repairs");
        var day = LocalDate.of(2030, 6, 3);
        add(owner, "workshop.repair_job", Map.of("name", "Fix the fan", "promisedOn", day.toString()));
        try (var ignored = Today.pretend(day)) {
            owner.daily();
            // Yesterday is refused on the pretended day too.
            owner.post(JOBS, Map.of("name", "Too late", "promisedOn", day.minusDays(1).toString())).is(422);
        }
        assertThat(owner.get("/api/notifications").ok().body().get("latest").toString()).contains("Fix the fan");
    }
}
```

`node dev.mjs test` runs them with all others. To run only these, see [Run only some tests](4-testing.md#run-only-some-tests), with `WorkshopRulesTest` as the name.

## 5. Put a panel beside the job

This one shows what else the workshop did for the same customer. First let the web app know your fields:

```powershell
node dev.mjs types
```

In `web/src/modules/workshop/CustomerJobs.vue`:

```vue
<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { records } from '../../core/records/client'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const customer = computed(() => props.record.values.customerId as string | null)
const { data } = useQuery({
  queryKey: computed(() => ['customer-jobs', customer.value]),
  // Misspell a field here and the app does not compile.
  queryFn: () => records('workshop.repair_job').find({ filters: [{ field: 'customerId', operator: 'is', value: customer.value }], sort: '-number', size: 10 }),
  enabled: () => !!customer.value,
})
const others = computed(() => (data.value?.rows ?? []).filter((r) => r.id !== props.record.id))
</script>

<template>
  <section v-if="others.length" class="panel p-4 text-sm" aria-label="Other jobs for this customer">
    <h2 class="mb-2 font-semibold">Other jobs for this customer</h2>
    <ul class="space-y-1">
      <li v-for="job in others" :key="job.id"><RouterLink :to="`/r/workshop.repair_job/${job.id}`" class="link">{{ job.values.number }}, {{ job.values.name }}</RouterLink></li>
    </ul>
  </section>
</template>
```

In `web/src/modules/workshop/index.ts`:

```ts
import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'workshop',
  title: 'Workshop',
  icon: 'i-lucide-wrench',
  order: 500,
  icons: { 'workshop.repair_job': 'i-lucide-wrench' },
  panels: { 'workshop.repair_job': defineAsyncComponent(() => import('./CustomerJobs.vue')) },
} satisfies WebModule
```

## 6. Add a second kind of record

```powershell
node cli/modulyard.mjs record workshop "Spare part" --fields "job:link(workshop.repair_job), quantity:number"
```

Start the app with `node dev.mjs full` and try it.

Next: [every way to extend the app](3-extend.md).
