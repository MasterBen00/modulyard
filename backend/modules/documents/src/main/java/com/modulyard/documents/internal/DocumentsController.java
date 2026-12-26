package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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

/** Addresses under /api/m/ also work with an API key, with the access of the role of that key. */
@RestController
@RequestMapping("/api/m/documents")
class DocumentsController {

    /** @param level 1 open, 2 change, 3 manage access */
    record About(int level, boolean mayEdit, boolean mayShare, boolean mayDecide, boolean mayDelete, List<Contents.Version> versions) {}
    record Compared(Contents.Version from, Contents.Version to, List<Compare.Line> lines, String problem) {}

    private final Records records;
    private final Keeping keeping;
    private final Access access;
    private final Contents contents;
    private final Finder finder;
    private final RecordLinks links;
    private final SharedLinks shared;
    private final Reviews reviews;
    private final Templates templates;
    private final TransactionTemplate transaction;

    DocumentsController(Records records, Access access, Contents contents, Finder finder, RecordLinks links, SharedLinks shared, Reviews reviews, Templates templates, TransactionTemplate transaction, Keeping keeping) {
        this.keeping = keeping;
        this.records = records;
        this.access = access;
        this.contents = contents;
        this.finder = finder;
        this.links = links;
        this.shared = shared;
        this.reviews = reviews;
        this.templates = templates;
        this.transaction = transaction;
    }

    // Finding

    @GetMapping("/folders")
    @Transactional(readOnly = true)
    public List<Finder.Folder> folders() { return finder.folders(); }

    @GetMapping("/loose")
    @Transactional(readOnly = true)
    public List<Finder.Hit> loose() { return finder.loose(); }

    @GetMapping("/tags")
    @Transactional(readOnly = true)
    public List<Finder.Tag> tags() { return finder.tags(); }

    /** POST, so private search words stay out of web addresses and logs. */
    @PostMapping("/search")
    @Transactional(readOnly = true)
    public List<Finder.Hit> search(@RequestBody Finder.Search wish) { return finder.search(wish); }

    // Files

    @PostMapping("/folders/{folder}/files")
    Contents.Added add(@PathVariable UUID folder, @RequestParam MultipartFile file, @RequestParam(required = false) String name, @RequestParam(required = false) UUID type, @RequestParam(required = false) List<String> tags,
            @RequestParam(required = false) String note, @RequestParam(defaultValue = "false") boolean sameName, @RequestParam(required = false) String recordType, @RequestParam(required = false) UUID recordId) throws IOException {
        return contents.add(Kinds.check(file.getOriginalFilename(), file.getBytes()), new Contents.New(folder, name, type, tags, note, sameName, recordId == null ? null : new RecordLinks.Target(recordType, recordId)));
    }

    @GetMapping("/{document}")
    @Transactional(readOnly = true)
    public About about(@PathVariable UUID document) {
        var record = records.get(DOCUMENT, document);
        int level = access.level(DOCUMENT, document);
        return new About(level, access.mayEdit(DOCUMENT, document), level >= Access.CHANGE && Actor.current().can(DocumentTypes.SHARE), reviews.mayDecide(record), level == Access.MANAGE && Actor.current().can(DOCUMENT + ".archive"), contents.versions(document));
    }

    @PostMapping("/{document}/versions")
    Contents.Added version(@PathVariable UUID document, @RequestParam MultipartFile file, @RequestParam(required = false) String note) throws IOException {
        return contents.newVersion(document, Kinds.check(file.getOriginalFilename(), file.getBytes()), note);
    }

    @PostMapping("/{document}/versions/{number}/restore")
    @Transactional
    public Contents.Added restore(@PathVariable UUID document, @PathVariable int number) { return contents.restore(document, number); }

    @GetMapping("/{document}/compare")
    @Transactional(readOnly = true)
    public Compared compare(@PathVariable UUID document, @RequestParam int from, @RequestParam int to) {
        var versions = contents.versions(document);
        var a = versions.stream().filter(v -> v.number() == from).findFirst().orElseThrow(Problem::notFound);
        var b = versions.stream().filter(v -> v.number() == to).findFirst().orElseThrow(Problem::notFound);
        var before = contents.text(a.id());
        var after = contents.text(b.id());
        if (!before.state().equals("READY") || !after.state().equals("READY")) {
            return new Compared(a, b, null, before.state().equals("WAITING") || after.state().equals("WAITING") ? "The text is still being read. Try again in a moment." : "There is no text to compare in one of these files. Open both to see the difference.");
        }
        var lines = Compare.lines(before.text(), after.text());
        return new Compared(a, b, lines, lines == null ? "Too much changed to show it line by line. Open both to see the difference." : null);
    }

    @GetMapping("/versions/{version}/file")
    ResponseEntity<InputStreamResource> file(@PathVariable UUID version) {
        var found = transaction.execute(s -> contents.version(version));
        return FileAnswers.download(contents, found.fileName(), found.kind(), found.file());
    }

    @GetMapping("/versions/{version}/preview")
    ResponseEntity<InputStreamResource> preview(@PathVariable UUID version) {
        var found = transaction.execute(s -> contents.version(version));
        return FileAnswers.preview(contents, found.fileName(), found.kind(), found.file(), found.preview());
    }

    /** Shown as plain letters, also for a web page. */
    @GetMapping("/versions/{version}/text")
    @Transactional(readOnly = true)
    public Contents.Text text(@PathVariable UUID version) { return contents.text(version); }

    // The recycle bin. Archiving and restoring are the same as for every record.

    @DeleteMapping("/{document}")
    @Transactional
    public void delete(@PathVariable UUID document) { contents.deleteForGood(DOCUMENT, document); }

    @DeleteMapping("/folders/{folder}")
    @Transactional
    public void deleteFolder(@PathVariable UUID folder) { contents.deleteForGood(FOLDER, folder); }

    // Access

    @GetMapping("/{document}/access")
    @Transactional(readOnly = true)
    public Access.View access(@PathVariable UUID document) { return access.view(DOCUMENT, document); }

    @PutMapping("/{document}/access")
    @Transactional
    public void changeAccess(@PathVariable UUID document, @RequestBody Access.Change wish) { access.change(DOCUMENT, document, wish); }

    @GetMapping("/folders/{folder}/access")
    @Transactional(readOnly = true)
    public Access.View folderAccess(@PathVariable UUID folder) { return access.view(FOLDER, folder); }

    @PutMapping("/folders/{folder}/access")
    @Transactional
    public void changeFolderAccess(@PathVariable UUID folder, @RequestBody Access.Change wish) { access.change(FOLDER, folder, wish); }

    // Links to records of any module

    @GetMapping("/{document}/links")
    List<RecordLinks.Linked> links(@PathVariable UUID document) { return links.of(document); }

    @PostMapping("/{document}/links")
    @Transactional
    public void link(@PathVariable UUID document, @RequestBody RecordLinks.Target target) { links.add(document, target); }

    @DeleteMapping("/{document}/links/{link}")
    @Transactional
    public void unlink(@PathVariable UUID document, @PathVariable UUID link) { links.remove(document, link); }

    @GetMapping("/of/{type}/{id}")
    @Transactional(readOnly = true)
    public List<RecordLinks.Found> of(@PathVariable String type, @PathVariable UUID id) { return links.to(new RecordLinks.Target(type, id)); }

    // Links for people outside

    @GetMapping("/{document}/shared")
    @Transactional(readOnly = true)
    public List<SharedLinks.View> shared(@PathVariable UUID document) { return shared.list(document); }

    @PostMapping("/{document}/shared")
    @Transactional
    public SharedLinks.Made share(@PathVariable UUID document, @RequestBody SharedLinks.Wish wish) { return shared.make(document, wish); }

    @GetMapping("/shared/{link}/visits")
    @Transactional(readOnly = true)
    public List<SharedLinks.Visit> visits(@PathVariable UUID link) { return shared.visits(link); }

    @PostMapping("/shared/{link}/stop")
    @Transactional
    public void stop(@PathVariable UUID link) { shared.stop(link); }

    // Review

    @PostMapping("/{document}/decide")
    @Transactional
    public void decide(@PathVariable UUID document, @RequestBody Reviews.Decision decision) { reviews.decide(document, decision); }

    // Templates

    @GetMapping("/templates/gaps")
    List<Templates.Gap> gaps(@RequestParam(required = false) String type) { return templates.gaps(type); }

    @PostMapping("/templates/fill")
    @Transactional(readOnly = true)
    public Templates.Filled fill(@RequestBody Templates.Wish wish) { return templates.fill(wish); }

    /** Keeps the filled template as a PDF document, tied to the record it was filled from. */
    @PostMapping("/templates/make")
    Contents.Added make(@RequestBody Templates.Wish wish) {
        Actor.current().require(DOCUMENT + ".create");
        if (wish.folder() == null) throw Problem.invalidField("folder", "Choose a folder.");
        access.need(FOLDER, wish.folder(), Access.CHANGE);
        var made = templates.pdf(wish);
        var name = wish.name() == null || wish.name().isBlank() ? made.title() : wish.name().strip();
        var fileName = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").strip();
        return contents.add(Kinds.check((fileName.length() > 150 ? fileName.substring(0, 150) : fileName) + ".pdf", made.pdf()),
                new Contents.New(wish.folder(), name, made.type(), null, "Made from a template", false, wish.record() == null || wish.record().id() == null ? null : wish.record()));
    }

    record Hold(String reason) {}

    @GetMapping("/{document}/keeping")
    @Transactional(readOnly = true)
    public Keeping.View keeping(@PathVariable UUID document) { return keeping.view(document); }

    @PutMapping("/{document}/hold")
    @Transactional
    public void hold(@PathVariable UUID document, @RequestBody Hold hold) { keeping.hold(document, hold.reason()); }
}
