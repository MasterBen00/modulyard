package com.modulyard.platform.internal.connections;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connections")
class ConnectionController {

    record Overview(List<ConnectionService.View> connections, List<ConnectionService.Available> available) {}
    record Connect(String connector, boolean live, Boolean backup, Map<String, String> settings) {}

    record SignedIn(String state, String code) {}
    /** @param all every failed one, instead of those named */
    record Again(List<UUID> calls, List<UUID> messages, boolean all) {}
    record Items(List<UUID> items) {}

    private final ConnectionService connections;
    private final IncomingMessages messages;
    private final Syncs syncs;

    ConnectionController(ConnectionService connections, IncomingMessages messages, Syncs syncs) {
        this.connections = connections;
        this.messages = messages;
        this.syncs = syncs;
    }

    @GetMapping
    Overview list() {
        return new Overview(connections.list(), connections.available());
    }

    @PostMapping
    Map<String, UUID> connect(@RequestBody Connect body) {
        return Map.of("id", connections.connect(body.connector(), body.live(), Boolean.TRUE.equals(body.backup()), body.settings()));
    }

    @DeleteMapping("/{id}")
    void disconnect(@PathVariable UUID id) {
        connections.disconnect(id);
    }

    @PutMapping("/{id}/limits")
    void limits(@PathVariable UUID id, @RequestBody ConnectionService.Limits limits) { connections.limit(id, limits); }

    @PostMapping("/{id}/test")
    void test(@PathVariable UUID id) {
        connections.test(id);
    }

    @GetMapping("/calls")
    List<ConnectionService.CallView> calls() {
        return connections.calls();
    }

    @GetMapping("/messages")
    List<IncomingMessages.View> messages() { return messages.list(); }

    @PostMapping("/again")
    Map<String, Integer> again(@RequestBody Again body) {
        return Map.of("started", connections.again(ConnectionService.KIND, "callId", body.all() ? connections.failedCalls() : body.calls())
                + connections.again(IncomingMessages.KIND, "messageId", body.all() ? messages.failed() : body.messages()));
    }

    // Signing in

    @PostMapping("/{id}/sign-in")
    Map<String, String> signIn(@PathVariable UUID id) { return Map.of("url", connections.startSignIn(id).toString()); }

    @PostMapping("/signed-in")
    void signedIn(@RequestBody SignedIn body) { connections.finishSignIn(body.state(), body.code()); }

    // Lists

    @GetMapping("/syncs")
    List<Syncs.View> syncs() { return syncs.list(); }

    @GetMapping("/syncs/{id}")
    Syncs.Detail sync(@PathVariable UUID id) { return syncs.detail(id); }

    @GetMapping("/{id}/lists/{feed}")
    List<Syncs.Column> columns(@PathVariable UUID id, @PathVariable String feed) { return syncs.columns(id, feed); }

    @PostMapping("/{id}/preview")
    List<Syncs.Previewed> preview(@PathVariable UUID id, @RequestBody Syncs.Setup body) { return syncs.preview(id, body); }

    @PostMapping("/{id}/syncs")
    Map<String, UUID> add(@PathVariable UUID id, @RequestBody Syncs.Setup body) { return Map.of("id", syncs.save(id, null, body)); }

    @PutMapping("/syncs/{id}")
    void change(@PathVariable UUID id, @RequestBody Syncs.Setup body) { syncs.save(null, id, body); }

    @DeleteMapping("/syncs/{id}")
    void stop(@PathVariable UUID id) { syncs.stop(id); }

    @PostMapping("/syncs/{id}/run")
    Map<String, UUID> run(@PathVariable UUID id) { return Map.of("run", syncs.now(id)); }

    @PostMapping("/syncs/{id}/again")
    Map<String, UUID> again(@PathVariable UUID id, @RequestBody Items body) { return Map.of("run", syncs.replay(id, body.items())); }

    @GetMapping("/syncs/{id}/runs/{run}/reconciliation")
    Syncs.Reconciliation reconciliation(@PathVariable UUID id, @PathVariable UUID run,
                                        @RequestParam(required = false) String outcome, @RequestParam(defaultValue = "0") int page) {
        return syncs.reconcile(id, run, outcome, page);
    }

    @PostMapping("/syncs/{id}/items/{item}/theirs")
    void theirs(@PathVariable UUID id, @PathVariable UUID item) { syncs.useTheirs(id, item); }

    @GetMapping("/origin/{type}/{record}")
    List<Syncs.Origin> origin(@PathVariable String type, @PathVariable UUID record) { return syncs.origin(type, record); }
}
