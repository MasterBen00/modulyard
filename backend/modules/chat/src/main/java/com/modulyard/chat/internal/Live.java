package com.modulyard.chat.internal;

import com.modulyard.chat.internal.Signals.Kind;
import com.modulyard.chat.internal.Signals.Signal;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The open connections of browsers to this copy of the app, as Server-Sent Events. One database connection listens for all of them.
 * Who may hear something is asked of the database each time, so somebody who lost access hears nothing more, however long their page stays open.
 */
@RestController
@ConditionalOnWebApplication
class Live {

    private static final Logger log = LoggerFactory.getLogger(Live.class);
    private static final int MOST_WAITING = 500;
    private static final int MOST_TABS = 20;
    /** Shorter than the minute after which web servers in between give up on a silent connection. */
    private static final int BEAT_SECONDS = 15;
    private static final String CLOSED = "{\"kind\":\"CLOSED\"}";

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final String url;
    private final String user;
    private final String password;
    private final Map<UUID, Map<UUID, Tab>> companies = new ConcurrentHashMap<>();
    private volatile boolean stopped;
    private volatile Connection listening;

    Live(DSLContext db, TransactionTemplate transaction, JsonMapper json, @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String user, @Value("${spring.datasource.password}") String password) {
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /** One browser. What it should hear waits here, so a slow one holds up nobody else. */
    private final class Tab {
        final UUID id = UUID.randomUUID();
        final UUID company;
        final UUID person;
        final UUID session;
        final AsyncContext request;
        final LinkedBlockingQueue<String> waiting = new LinkedBlockingQueue<>(MOST_WAITING);
        volatile boolean ended;

        Tab(Actor actor, AsyncContext request) {
            this.company = actor.companyId();
            this.person = actor.userId();
            this.session = actor.sessionId();
            this.request = request;
        }

        void tell(String text) {
            // It comes back by itself and then catches up, which is less work than sending all this.
            if (!waiting.offer(text)) end(null);
        }

        void end(String last) {
            ended = true;
            waiting.clear();
            waiting.offer(last == null ? "" : last);
        }

        void run() {
            try {
                var out = request.getResponse().getOutputStream();
                while (!stopped) {
                    var text = waiting.poll(BEAT_SECONDS, TimeUnit.SECONDS);
                    if (text == null) out.write(": still here\n\n".getBytes(StandardCharsets.UTF_8));
                    for (; text != null; text = waiting.poll()) if (!text.isEmpty()) out.write(("data: " + text + "\n\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    if (ended) return;
                }
            } catch (IOException | IllegalStateException gone) {
                // The browser went away.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                companies.computeIfPresent(company, (k, tabs) -> { tabs.remove(id); return tabs.isEmpty() ? null : tabs; });
                finish(request);
            }
        }
    }

    private static void finish(AsyncContext request) {
        try {
            request.complete();
        } catch (IllegalStateException alreadyDone) {
            // The web server and the thread of the tab can both notice that a browser has gone.
        }
    }

    /** Without this the web server would try to send an error page to a browser that has gone. */
    private static final class WhenGone implements AsyncListener {
        @Override public void onError(AsyncEvent event) { finish(event.getAsyncContext()); }
        @Override public void onTimeout(AsyncEvent event) { finish(event.getAsyncContext()); }
        @Override public void onComplete(AsyncEvent event) {}
        @Override public void onStartAsync(AsyncEvent event) {}
    }

    @GetMapping("/api/chat/live")
    void listen(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var actor = ChatTypes.person();
        if (actor.sessionId() == null) throw Problem.notAllowed("Sign in to use team chat.");
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        // Asks a web server in between, such as nginx, to pass everything on at once.
        response.setHeader("X-Accel-Buffering", "no");
        // Sent from here, so the security headers are written before another thread uses the answer.
        response.getOutputStream().write("retry: 2000\n\n".getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();
        var async = request.startAsync();
        async.setTimeout(0);
        async.addListener(new WhenGone());
        var tab = new Tab(actor, async);
        companies.compute(tab.company, (k, tabs) -> {
            var all = tabs == null ? new ConcurrentHashMap<UUID, Tab>() : tabs;
            var mine = all.values().stream().filter(t -> t.person.equals(tab.person) && !t.ended).toList();
            if (mine.size() >= MOST_TABS) mine.getFirst().end(null);
            all.put(tab.id, tab);
            return all;
        });
        // From here on nothing is missed. What happened before, the browser asks for when it hears this.
        tab.tell("{\"kind\":\"READY\"}");
        Thread.ofVirtual().name("chat-live").start(tab::run);
    }

    int listeners(UUID company) { return companies.getOrDefault(company, Map.of()).size(); }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        Thread.ofPlatform().daemon().name("chat-signals").start(this::hear);
    }

    /** Before the web server waits for open requests, as these never end by themselves. */
    @EventListener(ContextClosedEvent.class)
    void stop() {
        stopped = true;
        companies.values().forEach(tabs -> tabs.values().forEach(t -> t.end(null)));
        try {
            if (listening != null) listening.close();
        } catch (SQLException e) {
            log.debug("The connection for signals was closed already", e);
        }
    }

    private void hear() {
        boolean before = false;
        while (!stopped) {
            try (var connection = DriverManager.getConnection(url, user, password); var statement = connection.createStatement()) {
                listening = connection;
                statement.execute("LISTEN " + Signals.TOPIC);
                // Signals sent while nobody listened are gone, so every browser looks for itself.
                if (before) everyTab().forEach(t -> t.tell("{\"kind\":\"READY\"}"));
                before = true;
                while (!stopped) {
                    var heard = connection.unwrap(PGConnection.class).getNotifications(10_000);
                    if (heard == null || heard.length == 0) statement.execute("SELECT 1");
                    else pass(Arrays.stream(heard).map(n -> json.readValue(n.getParameter(), Signal.class)).toList());
                }
            } catch (SQLException | RuntimeException e) {
                if (stopped) return;
                log.warn("Signals of team chat cannot be heard. Trying again.", e);
                pause();
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(2_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private List<Tab> everyTab() { return companies.values().stream().flatMap(tabs -> tabs.values().stream()).toList(); }

    private void pass(List<Signal> signals) {
        signals.stream().collect(Collectors.groupingBy(Signal::company, LinkedHashMap::new, Collectors.toList())).forEach((company, own) -> {
            var tabs = companies.get(company);
            if (tabs == null) return;
            try {
                pass(company, List.copyOf(tabs.values()), own);
            } catch (RuntimeException e) {
                log.warn("Some signals of team chat were not passed on", e);
                tabs.values().forEach(t -> t.end(null));
            }
        });
    }

    private void pass(UUID company, List<Tab> tabs, List<Signal> signals) {
        if (signals.stream().anyMatch(s -> s.kind() == Kind.ACCESS)) check(company, tabs);
        var channels = signals.stream().map(Signal::channel).filter(c -> c != null).collect(Collectors.toCollection(LinkedHashSet::new));
        var readers = channels.isEmpty() ? Map.<UUID, Set<UUID>>of() : readers(company, tabs, channels);
        // The same thing said twice in a moment is one thing to look at.
        for (var signal : new LinkedHashSet<>(signals)) {
            if (signal.kind() == Kind.ACCESS) continue;
            var values = new LinkedHashMap<String, Object>(Map.of("kind", signal.kind()));
            if (signal.channel() != null) values.put("channel", signal.channel());
            if (signal.kind() == Kind.TYPING) values.put("person", signal.person());
            if (signal.thread() != null) values.put("thread", signal.thread());
            var text = json.writeValueAsString(values);
            for (var tab : tabs) {
                boolean theirs = signal.channel() == null ? tab.person.equals(signal.person())
                        : readers.getOrDefault(tab.id, Set.of()).contains(signal.channel()) && !(signal.kind() == Kind.TYPING && tab.person.equals(signal.person()));
                if (theirs) tab.tell(text);
            }
        }
    }

    private static final String SIGNED_IN = "EXISTS (SELECT 1 FROM platform.user_session s WHERE s.id = v.session AND s.company_id = platform.current_company() AND s.expires_at > now())";

    private Map<UUID, Set<UUID>> readers(UUID company, List<Tab> tabs, Collection<UUID> channels) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            var found = new HashMap<UUID, Set<UUID>>();
            transaction.executeWithoutResult(s -> db.fetch("SELECT v.tab, c.id FROM unnest(?::uuid[], ?::uuid[], ?::uuid[]) v(tab, person, session) CROSS JOIN unnest(?::uuid[]) c(id) WHERE " + SIGNED_IN + " AND chat.may_read(c.id, v.person)",
                    ids(tabs, 0), ids(tabs, 1), ids(tabs, 2), channels.toArray(UUID[]::new)).forEach(r -> found.computeIfAbsent(r.get(0, UUID.class), k -> new java.util.HashSet<>()).add(r.get(1, UUID.class))));
            return found;
        }
    }

    private static UUID[] ids(List<Tab> tabs, int which) {
        return tabs.stream().map(t -> which == 0 ? t.id : which == 1 ? t.person : t.session).toArray(UUID[]::new);
    }

    /** Ends the connections of people who signed out, left, were suspended or may no longer use team chat. */
    private void check(UUID company, List<Tab> tabs) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            var fine = Set.copyOf(transaction.execute(s -> db.fetch("SELECT v.tab FROM unnest(?::uuid[], ?::uuid[], ?::uuid[]) v(tab, person, session) WHERE " + SIGNED_IN + " AND chat.may_use(v.person)",
                    ids(tabs, 0), ids(tabs, 1), ids(tabs, 2)).getValues(0, UUID.class)));
            tabs.stream().filter(t -> !fine.contains(t.id)).forEach(t -> t.end(CLOSED));
        }
    }

    /** Most changes of access are heard at once. This also finds an ended session and a changed role. */
    @Scheduled(fixedDelayString = "${modulyard.chat.check:15s}")
    void checkAll() {
        companies.forEach((company, tabs) -> check(company, List.copyOf(tabs.values())));
    }
}
