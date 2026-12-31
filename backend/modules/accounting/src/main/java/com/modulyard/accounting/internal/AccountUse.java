package com.modulyard.accounting.internal;

import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Finds what still points at an account, in every module, so that nobody takes away or changes an account the app is about to post to. */
@Component
class AccountUse {

    private record Place(String schema, String table, String column, boolean document, boolean archivable) {}

    private final DSLContext db;
    private final ObjectProvider<RecordType> types;
    private final ObjectProvider<ModuleManifest> modules;

    AccountUse(DSLContext db, ObjectProvider<RecordType> types, ObjectProvider<ModuleManifest> modules) {
        this.db = db;
        this.types = types;
        this.modules = modules;
    }

    private List<Place> places() {
        return db.fetch("""
                SELECT n.nspname, t.relname, a.attname,
                       EXISTS (SELECT 1 FROM pg_attribute x WHERE x.attname = 'date' AND x.attrelid = c.conrelid)
                        OR EXISTS (SELECT 1 FROM pg_constraint p JOIN pg_attribute x ON x.attrelid = p.confrelid AND x.attname = 'date' JOIN pg_attribute k ON k.attrelid = p.conrelid AND k.attnum = ANY(p.conkey) AND k.attname = 'parent_id'
                                    WHERE p.contype = 'f' AND p.conrelid = c.conrelid),
                       EXISTS (SELECT 1 FROM pg_attribute x WHERE x.attname = 'archived_at' AND x.attrelid = c.conrelid)
                  FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace
                  JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey) AND a.attname <> 'company_id'
                 WHERE c.contype = 'f' AND c.confrelid = 'accounting.account'::regclass ORDER BY 1, 2, 3""")
                .map(r -> new Place(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, Boolean.class)));
    }

    private boolean here(Place p, UUID account, boolean living) {
        return db.fetchSingle("SELECT EXISTS (SELECT 1 FROM " + p.schema() + "." + p.table() + " WHERE " + p.column() + " = ?::uuid" + (living && p.archivable() ? " AND archived_at IS NULL" : "") + ")", account).get(0, Boolean.class);
    }

    /** Whether anything at all was written with it. */
    boolean any(UUID account) { return places().stream().anyMatch(p -> here(p, account, false)); }

    /** What will still use it, in words, or null. Finished documents and plans do not count. */
    String still(Rec account) {
        var found = places().stream().filter(p -> !p.document() && !p.table().equals("budget_line") && here(p, account.id(), true)).map(this::name).distinct().sorted().collect(Collectors.joining(", "));
        return found.isEmpty() ? null : found;
    }

    private String name(Place p) {
        var table = p.schema() + "." + p.table();
        return types.stream().filter(t -> t.table().equals(table)).findFirst().map(RecordType::pluralTitle)
                .orElseGet(() -> "the settings of " + modules.stream().filter(m -> m.key().equals(p.schema())).findFirst().map(ModuleManifest::title).orElse("the app"));
    }
}
