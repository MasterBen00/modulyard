package com.modulyard.platform;

import com.modulyard.platform.internal.developer.WorkWatch;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Who is acting, and for which company. The database reads this at the start of each
 * transaction, so an actor can only change between transactions.
 *
 * @param keyRole the role of the API key that is used, or null for a person or the system
 * @param held the company is on hold: everything can be read and nothing changed
 */
public record Actor(UUID userId, UUID companyId, UUID sessionId, boolean everything, Map<String, Scope> permissions,
        Set<String> modulesOff, UUID keyRole, boolean held) {

    public Actor(UUID userId, UUID companyId, UUID sessionId, boolean everything, Map<String, Scope> permissions, Set<String> modulesOff, UUID keyRole) {
        this(userId, companyId, sessionId, everything, permissions, modulesOff, keyRole, false);
    }

    public Actor(UUID userId, UUID companyId, UUID sessionId, boolean everything, Map<String, Scope> permissions, Set<String> modulesOff) {
        this(userId, companyId, sessionId, everything, permissions, modulesOff, null);
    }

    public Actor(UUID userId, UUID companyId, UUID sessionId, boolean everything, Map<String, Scope> permissions) {
        this(userId, companyId, sessionId, everything, permissions, Set.of());
    }

    private static final ThreadLocal<Actor> CURRENT = new ThreadLocal<>();

    /** The system itself, working for one company. */
    public static Actor system(UUID companyId) {
        return new Actor(null, companyId, null, true, Map.of());
    }

    /** For what belongs to the person and not to the company, such as signing out. */
    public Actor notHeld() {
        return held ? new Actor(userId, companyId, sessionId, everything, permissions, modulesOff, keyRole, false) : this;
    }

    /** A known person outside any company, for example while signing in. */
    public static Actor person(UUID userId) {
        return new Actor(userId, null, null, false, Map.of());
    }

    public static Optional<Actor> find() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static Actor current() {
        return find().orElseThrow(() -> new IllegalStateException("Nobody is acting on this thread"));
    }

    public UUID requireCompany() {
        if (companyId == null) throw Problem.notAllowed("Choose a company first.");
        return companyId;
    }

    /** Permission names start with their module, so turning a module off closes all of it, even for owners. */
    public Optional<Scope> scopeOf(String permission) {
        var scope = scope(permission);
        WorkWatch.check(permission, scope.isPresent());
        return scope;
    }

    private Optional<Scope> scope(String permission) {
        if (!modulesOff.isEmpty() && modulesOff.contains(permission.substring(0, Math.max(permission.indexOf('.'), 0)))) return Optional.empty();
        return everything ? Optional.of(Scope.ALL) : Optional.ofNullable(permissions.get(permission));
    }

    public boolean can(String permission) {
        return scopeOf(permission).isPresent();
    }

    /** Stops the request unless the actor has this permission, and says how far it reaches. */
    public Scope require(String permission) {
        requireCompany();
        return scopeOf(permission).orElseThrow(() -> Problem.notAllowed("You do not have permission to do this."));
    }

    /** Use with try-with-resources. The previous actor comes back afterwards. */
    public static Session enter(Actor actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The actor cannot change inside a transaction");
        }
        var previous = CURRENT.get();
        CURRENT.set(actor);
        return () -> {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        };
    }

    /**
     * For one module working for another, after the person's own permission was checked: confirming an order may make a delivery
     * even when the person cannot. It stays the same person in the same company, so history and company separation do not change.
     */
    public static <T> T withModuleRights(java.util.function.Supplier<T> work) {
        var person = current();
        CURRENT.set(new Actor(person.userId, person.companyId, person.sessionId, true, person.permissions, person.modulesOff, person.keyRole, person.held));
        try {
            return work.get();
        } finally {
            CURRENT.set(person);
        }
    }

    public interface Session extends AutoCloseable {
        @Override void close();
    }
}
