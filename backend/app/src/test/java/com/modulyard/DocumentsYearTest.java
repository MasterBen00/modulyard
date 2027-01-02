package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Papers that end over a year: their owner hears about each one once before and once after, and not at all about those that were renewed or put away in time. */
class DocumentsYearTest extends IntegrationTest {

    private static final class Paper {
        String id, name;
        LocalDate ends;
        boolean before, after;
    }

    @Test
    void eachEndIsToldOnceBeforeAndOnceAfter() throws Exception {
        var owner = signUp("A year of papers");
        var d = new DocumentsDesk(owner);
        var random = new Random(7);
        var all = new ArrayList<Paper>();
        var told = new ArrayList<String>();
        var first = LocalDate.of(2025, 1, 1);
        String folder, type;
        try (var ignored = Today.pretend(first)) {
            folder = d.folder("Files", null);
            type = Fill.add(owner, "documents.type", Map.of("name", "Licence", "remindDays", 10));
        }
        Mornings.live(owner, first, LocalDate.of(2025, 12, 31), 3, day -> {
            for (var p : all) {
                if (!p.before && !p.after && !p.ends.isBefore(day) && !p.ends.isAfter(day.plusDays(10))) {
                    p.before = true;
                    told.add(p.name + " before");
                }
                if (!p.after && p.ends.isBefore(day)) {
                    p.after = true;
                    told.add(p.name + " after");
                }
            }
            var heard = everything().sql("SELECT text FROM platform.notification WHERE company_id = ? AND record_type = 'documents.document'").param(owner.companyId()).query(String.class).list().stream().map(t -> t.replaceAll(" expires on.*", " before").replaceAll(" expired on.*", " after")).toList();
            assertThat(heard).containsExactlyInAnyOrderElementsOf(told);
            if (random.nextInt(100) < 50) {
                var p = new Paper();
                p.name = "Paper " + day;
                p.id = d.add(folder, p.name + ".txt", "x");
                p.ends = day.plusDays(random.nextInt(11, 90));
                d.change("documents.document", p.id, Map.of("typeId", type, "expiresOn", p.ends.toString())).ok();
                all.add(p);
            }
            for (var p : List.copyOf(all)) if (!p.after && random.nextInt(100) < 5) {
                if (random.nextBoolean()) {
                    // Renewed: everything begins again for the new day.
                    p.ends = p.ends.plusDays(60);
                    p.before = false;
                    d.change("documents.document", p.id, Map.of("expiresOn", p.ends.toString())).ok();
                } else {
                    owner.post("/api/records/documents.document/" + p.id + "/archive").ok();
                    all.remove(p);
                }
            }
        });
        assertThat(told).hasSizeGreaterThan(60);
    }
}
