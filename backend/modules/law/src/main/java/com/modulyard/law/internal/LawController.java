package com.modulyard.law.internal;

import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/law")
@Transactional
class LawController {
    record Reason(String reason) {}
    record Share(boolean shared) {}
    record Decision(boolean approve) {}
    record Office(Settings.Values values, List<Map<String, Object>> rates, List<Map<String, Object>> goals, List<Map<String, Object>> members) {}

    private final Access access;
    private final Matters matters;
    private final Diary diary;
    private final Work work;
    private final Bills bills;
    private final Trust trust;
    private final Documents documents;
    private final Settings settings;
    private final Company.Current companies;

    LawController(Access access, Matters matters, Diary diary, Work work, Bills bills, Trust trust, Documents documents, Settings settings, Company.Current companies) {
        this.access = access; this.matters = matters; this.diary = diary; this.work = work; this.bills = bills; this.trust = trust;
        this.documents = documents; this.settings = settings; this.companies = companies;
    }

    @GetMapping("/matters/{id}") @Transactional(readOnly = true)
    Map<String, Object> matter(@PathVariable UUID id) {
        var m = access.matter(id, VIEW, false);
        var actor = Actor.current();
        boolean canBill = actor.can(BILL) || actor.can(TRUST) || actor.can(APPROVE);
        boolean canTrust = actor.can(TRUST) || actor.can(APPROVE);
        return values("personId", actor.userId(), "today", companies.get().today(), "currency", companies.get().currencyCode(),
                "team", Access.team(m), "portalOpen", m.get("client_key") != null, "parties", matters.parties(id), "dates", diary.forMatter(id),
                "documents", documents.list(id), "work", actor.can(TIME) || actor.can(BILL) ? work.list(id) : List.of(),
                "timer", actor.can(TIME) ? work.timer(id) : null, "bills", canBill ? bills.list(id) : List.of(),
                "trustBalance", canTrust ? m.get("trust_balance") : null, "trust", canTrust ? trust.list(id) : List.of());
    }

    @GetMapping("/members") @Transactional(readOnly = true)
    List<Map<String, Object>> members() { Actor.current().require(VIEW); return access.members(); }

    @PutMapping("/matters/{id}/team") void team(@PathVariable UUID id, @RequestBody Matters.Team form) { matters.team(id, form); }
    @PostMapping("/matters/{id}/state") void state(@PathVariable UUID id, @RequestBody Matters.Move form) { matters.move(id, form); }
    @PostMapping("/matters/{id}/parties") Map<String, UUID> party(@PathVariable UUID id, @RequestBody Matters.Party form) { return result(matters.addParty(id, form)); }
    @GetMapping("/matters/{id}/conflicts") @Transactional(readOnly = true)
    Matters.Conflicts conflicts(@PathVariable UUID id) { return matters.conflicts(id); }
    @PostMapping("/matters/{id}/conflicts") void review(@PathVariable UUID id, @RequestBody Reason form) { matters.review(id, form.reason()); }

    @GetMapping("/week") @Transactional(readOnly = true)
    Diary.Week week(@RequestParam(required = false) LocalDate day) { return diary.week(day); }
    @PostMapping("/matters/{id}/dates") Map<String, UUID> date(@PathVariable UUID id, @RequestBody Diary.DateForm form) { return result(diary.add(id, form)); }
    @PostMapping("/matters/{id}/dates/{date}/{step}") void dateStep(@PathVariable UUID id, @PathVariable UUID date, @PathVariable String step, @RequestBody Reason form) { diary.step(id, date, step, form.reason()); }

    @PostMapping("/matters/{id}/timer") Work.Timer start(@PathVariable UUID id) { return work.start(id); }
    @PostMapping("/matters/{id}/timer/stop") Map<String, UUID> stop(@PathVariable UUID id, @RequestBody Work.Entry form) { return result(work.stop(id, form)); }
    @DeleteMapping("/matters/{id}/timer") void discard(@PathVariable UUID id) { work.discard(id); }
    @PostMapping("/matters/{id}/work/{kind}") Map<String, UUID> work(@PathVariable UUID id, @PathVariable String kind, @RequestBody Work.Entry form) { return result(work.add(id, kind, form)); }

    @PostMapping("/matters/{id}/bills") Map<String, UUID> draft(@PathVariable UUID id, @RequestBody Bills.DraftBill form) { return result(bills.draft(id, form)); }
    @PostMapping("/matters/{id}/bills/{bill}/issue") Map<String, UUID> issue(@PathVariable UUID id, @PathVariable UUID bill) { return result(bills.issue(id, bill)); }
    @PostMapping("/matters/{id}/bills/{bill}/cancel") void cancel(@PathVariable UUID id, @PathVariable UUID bill) { bills.cancel(id, bill); }

    @PostMapping("/matters/{id}/trust") Map<String, UUID> movement(@PathVariable UUID id, @RequestBody Trust.Move form) { return result(trust.request(id, form)); }
    @PostMapping("/matters/{id}/trust/{movement}") void decide(@PathVariable UUID id, @PathVariable UUID movement, @RequestBody Decision form) { trust.decide(id, movement, form.approve()); }
    @GetMapping("/reconciliation") @Transactional(readOnly = true)
    List<Map<String, Object>> comparisons() { return trust.comparisons(null); }
    @PostMapping("/reconciliation") Map<String, Object> compare(@RequestBody Trust.Compare form) { return trust.compare(form); }

    @PostMapping("/matters/{id}/letters") Map<String, UUID> letter(@PathVariable UUID id, @RequestBody Documents.Write form) { return result(documents.write(id, form)); }
    @PostMapping("/matters/{id}/letters/{file}/send") Documents.Link send(@PathVariable UUID id, @PathVariable UUID file) { return documents.send(id, file); }
    @PostMapping("/matters/{id}/portal/{action}") Documents.Link clientPage(@PathVariable UUID id, @PathVariable String action) { return documents.portal(id, action); }
    @PostMapping("/matters/{id}/files") Map<String, UUID> upload(@PathVariable UUID id, @RequestParam MultipartFile file, @RequestParam(defaultValue = "false") boolean receipt) throws IOException {
        return result(documents.upload(id, file, receipt));
    }
    @GetMapping("/matters/{id}/files/{file}") @Transactional(readOnly = true)
    ResponseEntity<byte[]> file(@PathVariable UUID id, @PathVariable UUID file) { access.matter(id, VIEW, false); return Documents.download(documents.file(id, file, false)); }
    @PutMapping("/matters/{id}/files/{file}") void share(@PathVariable UUID id, @PathVariable UUID file, @RequestBody Share form) { documents.share(id, file, form.shared()); }

    @GetMapping("/settings") @Transactional(readOnly = true)
    Office settings() { access.all(SETTINGS); return new Office(settings.get(), settings.rates(), settings.goals(), access.members()); }
    @PutMapping("/settings") void save(@RequestBody Settings.Values form) { settings.save(form); }
    @PutMapping("/settings/rate") void rate(@RequestBody Settings.Rate form) { settings.rate(form); }
    @PutMapping("/settings/goal") void goal(@RequestBody Settings.Goal form) { settings.goal(form); }

    private static Map<String, UUID> result(UUID id) { return Map.of("id", id); }
}
