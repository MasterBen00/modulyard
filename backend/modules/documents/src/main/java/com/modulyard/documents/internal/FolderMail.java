package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.DOCUMENT;
import static com.modulyard.documents.Documents.FOLDER;

import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.IncomingMail;
import com.modulyard.platform.MailReceiver;
import com.modulyard.platform.Mailboxes;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.History;
import com.modulyard.platform.records.Records;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Files that are sent to a folder's own email address. They are added as the person who made the address, with the rights that person has at that time. */
@Component
class FolderMail implements MailReceiver {

    private static final String LETTERS = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final int LENGTH = 14;
    private static final Pattern CODE = Pattern.compile("(?:\\+|\\[)([a-z0-9]{" + LENGTH + "})(?:@|])");

    /** @param mailbox false while no mailbox is read for documents; @param code also works in square brackets in the subject */
    record View(boolean mailbox, String address, String code, String person) {}
    private record Target(UUID folder, String name, UUID maker) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Access access;
    private final Contents contents;
    private final History history;
    private final Notifications notifications;
    private final Mailboxes mailboxes;
    private final ActAs actAs;
    private final SecureRandom random = new SecureRandom();

    FolderMail(DSLContext db, TransactionTemplate transaction, Records records, Access access, Contents contents, History history, Notifications notifications, Mailboxes mailboxes, ActAs actAs) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.access = access;
        this.contents = contents;
        this.history = history;
        this.notifications = notifications;
        this.mailboxes = mailboxes;
        this.actAs = actAs;
    }

    void check(UUID folder) {
        Actor.current().require(DocumentTypes.SHARE);
        Actor.current().require(DOCUMENT + ".create");
        records.get(FOLDER, folder);
        access.need(FOLDER, folder, Access.CHANGE);
    }

    View view(UUID folder) {
        check(folder);
        var address = mailboxes.address("documents");
        return db.resultQuery("SELECT m.code, u.name FROM documents.folder_mail m LEFT JOIN platform.app_user u ON u.id = m.made_by WHERE m.folder_id = ?::uuid", folder)
                .fetchOptional(r -> new View(address != null, address == null ? null : address.replace("@", "+" + r.get(0) + "@"), r.get(0, String.class), r.get(1, String.class))).orElse(new View(address != null, null, null, null));
    }

    /** A new address ends the old one. */
    View make(UUID folder) {
        check(folder);
        if (records.lock(FOLDER, folder).archived()) throw Problem.conflict("This folder is in the recycle bin. Restore it first.");
        if (mailboxes.address("documents") == null) throw Problem.conflict("Connect a mailbox for documents first, under Settings, Mailboxes.");
        var code = new StringBuilder();
        for (int i = 0; i < LENGTH; i++) code.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
        db.execute("INSERT INTO documents.folder_mail (company_id, folder_id, code, made_by) VALUES (?::uuid, ?::uuid, ?, ?::uuid) ON CONFLICT (company_id, folder_id) DO UPDATE SET code = excluded.code, made_by = excluded.made_by, created_at = now()",
                Actor.current().requireCompany(), folder, code.toString(), Actor.current().userId());
        history.add(FOLDER, folder, "made an email address for files");
        return view(folder);
    }

    void stop(UUID folder) {
        check(folder);
        if (db.execute("DELETE FROM documents.folder_mail WHERE folder_id = ?::uuid", folder) > 0) history.add(FOLDER, folder, "ended the email address for files");
    }

    @Override public String module() { return "documents"; }
    @Override public String title() { return "Files go into the folder they are sent to"; }

    @Override
    public String received(IncomingMail mail) {
        var codes = new ArrayList<String>();
        for (var place : List.of("Delivered-To", "X-Original-To", "Envelope-To", "To", "Cc", "Subject")) {
            var found = CODE.matcher(mail.headers().getOrDefault(place, "").toLowerCase(java.util.Locale.ROOT));
            while (found.find()) codes.add(found.group(1));
        }
        var target = codes.isEmpty() ? null : transaction.execute(s -> db.resultQuery("SELECT f.id, f.name, m.made_by FROM documents.folder_mail m JOIN documents.folder f ON f.id = m.folder_id WHERE m.code = ANY(?::text[]) AND f.archived_at IS NULL LIMIT 1", (Object) codes.toArray(String[]::new))
                .fetchOne(r -> new Target(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class))));
        if (target == null) return "Left out: it was not sent to the address of a folder";
        if (mail.files().isEmpty()) return "Left out: it has no files";
        var who = mail.fromName() == null || mail.fromName().isEmpty() ? mail.from() : mail.fromName() + " (" + mail.from() + ")";
        var note = "By email from " + (who == null ? "an unknown sender" : who) + (mail.subject() == null || mail.subject().isEmpty() ? "" : ": " + mail.subject());
        var refused = new ArrayList<String>();
        UUID last = null;
        int kept = 0;
        for (var file : mail.files()) {
            try {
                last = actAs.member(target.maker(), () -> {
                    transaction.executeWithoutResult(s -> check(target.folder()));
                    return contents.add(Kinds.check(file.name(), file.content()), new Contents.New(target.folder(), null, null, null, note, false, null));
                }).id();
                kept++;
            } catch (Problem no) {
                refused.add(file.name() + " (" + no.getMessage() + ")");
            }
        }
        var outcome = (kept == 0 ? "No file" : kept == 1 ? "1 file" : kept + " files") + " put into " + target.name() + (refused.isEmpty() ? "" : ". Not accepted: " + String.join(", ", refused));
        var document = last;
        transaction.executeWithoutResult(s -> notifications.send(Notifications.Kind.ALERT, List.of(target.maker()), (who == null ? "Somebody" : who) + " sent an email. " + outcome, document == null ? FOLDER : DOCUMENT, document == null ? target.folder() : document));
        return outcome.length() > 1000 ? outcome.substring(0, 1000) : outcome;
    }

    @RestController
    @RequestMapping("/api/m/documents/folders/{folder}/mail")
    static class Web {

        private final FolderMail mail;
        private final TransactionTemplate transaction;

        Web(FolderMail mail, TransactionTemplate transaction) {
            this.mail = mail;
            this.transaction = transaction;
        }

        @GetMapping View view(@PathVariable UUID folder) { return transaction.execute(s -> mail.view(folder)); }
        @PostMapping View make(@PathVariable UUID folder) { return transaction.execute(s -> mail.make(folder)); }
        @DeleteMapping void stop(@PathVariable UUID folder) { transaction.executeWithoutResult(s -> mail.stop(folder)); }
    }
}
