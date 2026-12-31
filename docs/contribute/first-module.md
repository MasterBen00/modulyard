# Add your first built-in module

Start in the Modulyard repository. Build a **Handover** module with one kind of record. A handover note has a required name and optional details. The standard record screens will let people add, find and open notes.

Use Contacts as your model. It is a small module that depends only on the platform. Follow its `pom.xml`, `Contacts.java`, `internal/ContactTypes.java`, first migration, web `index.ts`, `ContactsFill.java` and `ContactsTest.java`. The new module will have one table and one record type.

## 1. Create the Maven module

Create `backend/modules/handover/`. Copy `backend/modules/contacts/pom.xml` into it. Change the artifact to `modulyard-handover` and the name to `Modulyard handover`. Keep the parent and the dependency on `modulyard-platform`.

Register it in these places:

| File | Entry |
| --- | --- |
| `backend/pom.xml` | Add `<module>modules/handover</module>` under `modules`. Under `dependencyManagement/dependencies`, copy the managed Contacts dependency, change the artifact to `modulyard-handover` and keep its version. |
| `backend/app/pom.xml` | Copy the Contacts dependency in `dependencies` and change its artifact to `modulyard-handover`. |
| `modulyard.json` | Add `handover` to the `modules` array. |

Put the Maven entries above the comments for user modules. The Java package is `com.modulyard.handover`, so the suite's existing Spring scan finds its beans.

## 2. Add the table

Create `backend/modules/handover/src/main/resources/db/migration/handover/V1__handover.sql`. Use the same platform procedures as Contacts.

```sql
CALL platform.open_module_schema('handover');

CREATE TABLE handover.note (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    details     text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('handover.note');
CALL platform.protect_company_table('handover.note');
CREATE INDEX ON handover.note USING gin (name platform.gin_trgm_ops);
```

`make_record_table` adds the shared record columns. `protect_company_table` sets row-level security. Once the migration has run, use a new migration for changes.

## 3. Add the record and permissions

Under `backend/modules/handover/src/main/java/com/modulyard/handover/`, create `Handover.java`. Keep the stable record key in the public package, as in `Contacts.java`.

```java
package com.modulyard.handover;

public final class Handover {
    public static final String NOTE = "handover.note";

    private Handover() {}
}
```

In the same folder, create `internal/HandoverTypes.java`. `ModuleTables` tells Flyway where to look and when to run the migration. The manifest lists the permissions supplied by the record type.

```java
package com.modulyard.handover.internal;

import com.modulyard.handover.Handover;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HandoverTypes {
    @Bean
    static ModuleTables handoverTables() {
        return new ModuleTables("handover", List.of("platform"));
    }

    @Bean
    RecordType handoverNote() {
        return new RecordType(Handover.NOTE, "Handover note", "Handover notes", "handover.note", "name",
                Field.text("name", "Name").asRequired().searchable(),
                Field.of("details", "Details", Field.Kind.LONG_TEXT).hiddenInList());
    }

    @Bean
    ModuleManifest handoverManifest(RecordType handoverNote) {
        return new ModuleManifest("handover", "Handover", List.of(), handoverNote.permissions());
    }
}
```

The platform is already present, so the manifest has no optional module dependencies. Keep implementation classes under `internal`.

## 4. Add the web entry

Create `web/src/modules/handover/index.ts`. The glob in `web/src/core/modules.ts` finds it. The menu joins the entry to the record type by its key prefix.

```ts
import type { WebModule } from '../../core/modules'

export default {
  key: 'handover',
  title: 'Handover',
  icon: 'i-lucide-clipboard-list',
  order: 110,
  group: 'Work together',
  icons: { 'handover.note': 'i-lucide-clipboard-list' },
} satisfies WebModule
```

From the repository root, run `node dev.mjs types`. Include the change to `web/src/core/records/names.ts`. Run `node dev.mjs full` and use the sample owner sign-in printed by the script. Open **Work together**, then **Handover notes**. Create a note and find it by name.

## 5. Test it

In `backend/app/src/test/java/com/modulyard/`, create `HandoverFill.java`. The shared company separation test finds `Fill` beans through Spring.

```java
package com.modulyard;

import com.modulyard.handover.Handover;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class HandoverFill implements Fill {
    @Override
    public void fill(IntegrationTest.Browser owner) {
        Fill.add(owner, Handover.NOTE, Map.of("name", "Check the front desk"));
    }
}
```

In the same folder, create `HandoverTest.java`. Use the Staff role to check the manifest's permissions as well as saving and reading. Keep the `Handover` prefix on the test and fixture so the generator removes them when it leaves the module out.

```java
package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.handover.Handover;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HandoverTest extends IntegrationTest {
    @Test
    void aNoteCanBeSavedAndRead() {
        var owner = signUp("Handover desk");
        var staff = addMember(owner, "Staff");
        var notes = "/api/records/" + Handover.NOTE;
        staff.post(notes, Map.of("details", "Missing a name")).is(422);

        var id = Fill.add(staff, Handover.NOTE,
                Map.of("name", "Close the front desk", "details", "Count the keys."));
        var values = staff.get(notes + "/" + id).ok().body().get("record").get("values");
        assertThat(values.get("name").asString()).isEqualTo("Close the front desk");
        assertThat(values.get("details").asString()).isEqualTo("Count the keys.");
    }
}
```

Use the [single-class test command](../guide/4-testing.md#run-only-some-tests) with `HandoverTest`, then run `CompanySeparationTest` and `ModuleBoundariesTest` the same way.

## 6. Add it to a kit and document it

1. In `kits/agency.json`, add `handover` to `modules`. Add `"handover.note.view": "ALL"` and `"handover.note.create": "ALL"` to the Support agent's permissions. Add a shortcut with `to` set to `/r/handover.note`, `title` to `Handover notes`, `icon` to `i-lucide-clipboard-list` and `permission` to `handover.note.view`. This is how the kit gives a role access and puts the list on the home page.
2. Create `docs/modules/42-handover.md`. Start with `# 42 Handover`. Explain where people find the notes, how to save one, and which kit role can see and add notes. The generator finds the numbered page by module key and gives Agency apps `docs/modules/handover.md` and a README link. The public site picks up numbered module pages from the same folder.
3. Add an entry with key `handover` in `site/src/data/catalog.ts`. Follow an entry such as `storerooms`. The site uses that list to show what comes with a kit. Run `npm run sync` in `site` to refresh `site/src/data/kits.json` and `site/src/data/generator-modules.json`.
4. In the Agency case of the kit test in `cli/modulyard.test.mjs`, assert that `chosen.has('handover')` and that `docs/modules/handover.md` exists in the generated app. Run `node --test cli/modulyard.test.mjs` from the root. Run `node dev.mjs check-generator` with `agency` as the kit name for the full build and run.
5. The full generator check removes its test app when done. To check the shortcut yourself, use the Agency job in `.github/workflows/tests.yml` as a guide to making a fresh Agency app. As the owner, go to **Settings**, **Members**, **Invite someone**, and choose **Support agent**. Open the invitation in the local test mailbox and sign in with that account. Open **Handover notes** under **Go to** on the home page and save a note.

## What catches a missing entry

| If you forget | What to check |
| --- | --- |
| A Maven entry | The backend build needs the reactor module and managed version. Without the app dependency, the two new test classes cannot import `Handover`. The generator also checks for the Maven entries when it removes modules. |
| The `ModuleTables` bean, migration or shared record columns | `HandoverTest` cannot save and read a note. |
| The record bean or permissions | `HandoverTest` cannot create and read a note as Staff. |
| Row protection or the fixture | `CompanySeparationTest` fails for an unprotected table or a table with no rows to check. |
| A dependency cycle or a use of another module's private code | `ModuleBoundariesTest` runs Spring Modulith's verification. |
| The web entry or generated names | The list is missing from the menu in the manual check if the entry is absent. `WebTypesTest` fails in CI if the record names are stale. |
| The kit entry or module page | The Agency assertions in the generator test catch either omission. The generator's guide test also checks README links for installed modules. |
| The site data or catalogue entry | `npm run check` in `site` rejects stale generated data. Open the Agency kit page to check that it lists Handover. |

Check `modulyard.json` in the diff. The generator discovers built-in modules from their Maven folders. Its test for kit selection does not check the root list.
