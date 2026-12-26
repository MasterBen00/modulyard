package com.modulyard.chat.internal;

import com.modulyard.platform.Problem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Not under /api/m/ on purpose: no API key reaches these addresses. */
@RestController
@RequestMapping("/api/chat")
class ChatController {

    record Id(UUID id) {}
    record People(List<UUID> people) {}
    record On(boolean on) {}
    record Notify(String alerts, OffsetDateTime mutedUntil) {}
    record Read(long seq, boolean back) {}
    record Typing(UUID thread) {}
    record React(String emoji, boolean on) {}
    /** @param read how far the person read the thread; @param following null leaves it as it is */
    record ThreadChange(Long read, Boolean following) {}
    record Can(boolean ticket) {}

    private final Channels channels;
    private final Reading reading;
    private final Writing writing;
    private final Cards cards;
    private final ChatFiles files;
    private final Alerts alerts;

    ChatController(Channels channels, Reading reading, Writing writing, Cards cards, ChatFiles files, Alerts alerts) {
        this.channels = channels;
        this.reading = reading;
        this.writing = writing;
        this.cards = cards;
        this.files = files;
        this.alerts = alerts;
    }

    @GetMapping("/home") Channels.Home home() { return channels.home(); }
    @GetMapping("/browse") List<Channels.Found> browse(@RequestParam(defaultValue = "") String search) { return channels.browse(search); }
    @GetMapping("/people") List<Channels.Person> people(@RequestParam(defaultValue = "") String search, @RequestParam(required = false) UUID channel) { return channels.people(search, channel); }
    @PutMapping("/quiet") void quiet(@RequestBody Alerts.Quiet next) { alerts.keep(next); }

    // Chats

    @PostMapping("/channels") Id start(@RequestBody Channels.New wish) { return new Id(channels.start(wish)); }
    @PostMapping("/direct") Id direct(@RequestBody People with) { return new Id(channels.direct(with.people())); }
    @GetMapping("/channels/{id}") Channels.About about(@PathVariable UUID id) { return channels.about(id); }
    @PutMapping("/channels/{id}") void change(@PathVariable UUID id, @RequestBody Channels.Change next) { channels.change(id, next); }
    @PostMapping("/channels/{id}/archive") void archive(@PathVariable UUID id, @RequestBody On archived) { channels.archive(id, archived.on()); }
    @PostMapping("/channels/{id}/join") void join(@PathVariable UUID id) { channels.join(id); }
    @PostMapping("/channels/{id}/leave") void leave(@PathVariable UUID id) { channels.leave(id); }
    @PostMapping("/channels/{id}/people") void add(@PathVariable UUID id, @RequestBody People people) { channels.addPeople(id, people.people()); }
    @DeleteMapping("/channels/{id}/people/{person}") void remove(@PathVariable UUID id, @PathVariable UUID person) { channels.remove(id, person); }
    @PutMapping("/channels/{id}/people/{person}") void manager(@PathVariable UUID id, @PathVariable UUID person, @RequestBody On manager) { channels.manager(id, person, manager.on()); }
    @GetMapping("/channels/{id}/access") Channels.Access access(@PathVariable UUID id) { return channels.access(id); }
    @GetMapping("/channels/{id}/card") Cards.Card card(@PathVariable UUID id) { return cards.ofChannel(id); }
    @PutMapping("/channels/{id}/alerts") void notify(@PathVariable UUID id, @RequestBody Notify next) { channels.notify(id, next.alerts(), next.mutedUntil()); }
    @PutMapping("/channels/{id}/read") void read(@PathVariable UUID id, @RequestBody Read read) { writing.read(id, read.seq(), read.back()); }
    @PostMapping("/channels/{id}/typing") void typing(@PathVariable UUID id, @RequestBody Typing typing) { writing.typing(id, typing.thread()); }

    // Messages

    @GetMapping("/channels/{id}/messages") Reading.Page messages(@PathVariable UUID id, @RequestParam(required = false) Long before, @RequestParam(required = false) Long around, @RequestParam(required = false) Long after) {
        return after != null ? reading.after(id, after) : reading.page(id, before, around);
    }
    @GetMapping("/channels/{id}/changes") Reading.Changes changes(@PathVariable UUID id, @RequestParam long after) { return reading.changes(id, after); }
    @PostMapping("/channels/{id}/messages") Reading.View send(@PathVariable UUID id, @RequestBody Writing.New message) { return writing.send(id, message); }
    @GetMapping("/channels/{id}/pinned") List<Reading.Place> pinned(@PathVariable UUID id) { return reading.pinned(id); }
    @GetMapping("/channels/{id}/files") List<Reading.Shared> files(@PathVariable UUID id) { return reading.files(id); }
    @PutMapping("/messages/{id}") Reading.View change(@PathVariable UUID id, @RequestBody Writing.Change next) { return writing.change(id, next); }
    @DeleteMapping("/messages/{id}") void delete(@PathVariable UUID id) { writing.delete(id); }
    @PutMapping("/messages/{id}/reactions") void react(@PathVariable UUID id, @RequestBody React react) { writing.react(id, react.emoji(), react.on()); }
    @PutMapping("/messages/{id}/pinned") void pin(@PathVariable UUID id, @RequestBody On pinned) { writing.pin(id, pinned.on()); }
    @PutMapping("/messages/{id}/saved") void save(@PathVariable UUID id, @RequestBody On saved) { writing.save(id, saved.on()); }
    @GetMapping("/messages/{id}/thread") Reading.Thread thread(@PathVariable UUID id) { return reading.thread(id); }
    @PutMapping("/messages/{id}/thread") void thread(@PathVariable UUID id, @RequestBody ThreadChange next) {
        if (next.read() != null) writing.readThread(id, next.read());
        if (next.following() != null) writing.followThread(id, next.following());
    }
    @GetMapping("/messages/{id}/cards") List<Cards.Card> cards(@PathVariable UUID id) { return cards.ofMessage(id); }
    @PostMapping("/messages/{id}/make") void make(@PathVariable UUID id, @RequestBody Cards.Make wish) { cards.make(id, wish); }
    @GetMapping("/make") Can can() { return new Can(cards.ticketsExist()); }
    @GetMapping("/threads") List<Reading.Place> threads() { return reading.threads(); }
    @GetMapping("/catch-up") Reading.CatchUp catchUp() { return reading.catchUp(); }
    @GetMapping("/saved") List<Reading.Place> saved() { return reading.saved(); }
    /** Sent as a body, so what people look for is not written in the logs of web servers. */
    @PostMapping("/search") List<Reading.Hit> search(@RequestBody Reading.Search wish) { return reading.search(wish); }
    @GetMapping("/about/{type}/{id}") Cards.About about(@PathVariable String type, @PathVariable UUID id) { return cards.about(type, id); }

    // Files

    @PostMapping("/channels/{id}/files") Id addFile(@PathVariable UUID id, @RequestParam MultipartFile file, @RequestParam(required = false) Integer seconds) throws IOException {
        return new Id(files.add(id, FileKinds.check(file.getOriginalFilename(), file.getBytes()), seconds));
    }
    @DeleteMapping("/files/{id}") void dropFile(@PathVariable UUID id) { files.drop(id); }

    /** @param preview shows a picture, a PDF or a voice note on the page instead of saving it */
    @GetMapping("/files/{id}") ResponseEntity<InputStreamResource> file(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean preview) {
        var file = files.open(id);
        if (preview && file.look().equals("FILE")) throw Problem.notFound();
        // Not kept by the browser, so it is gone as soon as access is. And nothing in it runs.
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.type())).cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, (preview ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; media-src 'self'; frame-ancestors 'self'")
                .header("X-Content-Type-Options", "nosniff").header("X-Frame-Options", "SAMEORIGIN").body(new InputStreamResource(file.content()));
    }
}
