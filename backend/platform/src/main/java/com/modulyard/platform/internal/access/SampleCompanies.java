package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Kit;
import com.modulyard.platform.Problem;
import com.modulyard.platform.SampleData;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class SampleCompanies implements SampleData {

    static final String EMAIL = "owner@modulyard.test";

    private record Invented(String name, String country, String currency, String timeZone) {}
    /** Each module's samples look at the first word to know what kind of business it is. */
    private static final List<Invented> SAMPLES = List.of(new Invented("Harbour Wholesale", "BD", "BDT", "Asia/Dhaka"), new Invented("Bright Studio", "GB", "GBP", "Europe/London"));

    private final Accounts accounts;
    private final PasswordEncoder passwords;
    private final TransactionTemplate transaction;
    private final List<Part> parts;
    private final String password;
    private final DSLContext db;
    private final Kit kit;

    SampleCompanies(DSLContext db, Kit kit, Accounts accounts, PasswordEncoder passwords, TransactionTemplate transaction, List<Part> parts,
            @Value("${modulyard.sample-password:}") String password) {
        this.db = db;
        this.kit = kit;
        this.accounts = accounts;
        this.passwords = passwords;
        this.transaction = transaction;
        this.parts = parts.stream().sorted(Comparator.comparingInt(Part::order)).toList();
        this.password = password;
    }

    @Override
    public boolean load() {
        if (accounts.findUser(EMAIL) != null) return addMissingParts();
        if (password.isBlank()) throw Problem.invalid("Set MODULYARD_SAMPLE_PASSWORD before adding sample data.");
        var owner = UUID.randomUUID();
        var hash = passwords.encode(password);
        Runnable user = () -> accounts.insertUser(owner, EMAIL, "Sam Owner", hash, true);
        for (var sample : SAMPLES) {
            if (!kit.samples().isEmpty() && !kit.samples().contains(sample.name())) continue;
            add(owner, sample.name(), sample.country(), sample.currency(), sample.timeZone(), user);
            user = () -> {};
        }
        return true;
    }

    private void add(UUID owner, String name, String country, String currency, String timeZone, Runnable before) {
        var company = accounts.createCompany(owner, name, country, currency, timeZone, true, before);
        load(owner, company, name, Set.of());
    }

    /** A module added to the app later still gets its samples. */
    private boolean addMissingParts() {
        var owner = accounts.findUser(EMAIL).id();
        boolean added = false;
        for (var company : sampleCompanies(owner)) added |= load(owner, company.id(), company.name(), company.parts());
        return added;
    }

    private record Sample(UUID id, String name, Set<String> parts) {}

    private List<Sample> sampleCompanies(UUID owner) {
        try (var ignored = Actor.enter(new Actor(owner, null, null, false, Map.of()))) {
            return transaction.execute(s -> db.resultQuery("SELECT id, name, sample_parts FROM platform.company WHERE sample AND name = ANY(?::text[]) ORDER BY name", (Object) SAMPLES.stream().map(Invented::name).toArray(String[]::new))
                    .fetch(r -> new Sample(r.get(0, UUID.class), r.get(1, String.class), Set.of(r.get(2, String[].class)))));
        }
    }

    private boolean load(UUID owner, UUID company, String name, Set<String> done) {
        boolean added = false;
        try (var ignored = Actor.enter(new Actor(owner, company, null, true, Map.of()))) {
            for (var part : parts) {
                var key = part.getClass().getSimpleName();
                if (done.contains(key)) continue;
                transaction.executeWithoutResult(s -> {
                    part.load(name);
                    db.execute("UPDATE platform.company SET sample_parts = sample_parts || ?::text WHERE id = ?::uuid", key, company);
                });
                added = true;
            }
        }
        return added;
    }
}
