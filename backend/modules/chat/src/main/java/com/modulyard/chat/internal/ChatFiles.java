package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Files, pictures and voice notes in chats. Whoever may read the message may open them, nobody else. */
@Component
class ChatFiles implements Daily, Jobs.Handler<ChatFiles.Gone> {

    record Gone(UUID company, UUID file) {}
    record Opened(String name, String type, String look, InputStream content) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final FileContents contents;
    private final Jobs jobs;
    private final Channels channels;

    ChatFiles(DSLContext db, TransactionTemplate transaction, FileContents contents, Jobs jobs, Channels channels) {
        this.db = db;
        this.transaction = transaction;
        this.contents = contents;
        this.jobs = jobs;
        this.channels = channels;
    }

    /** Keeps a file that is chosen for a message, before it is sent. Not inside a transaction, as storing can take long. */
    UUID add(UUID channel, FileKinds.Checked file, Integer seconds) {
        var me = ChatTypes.person();
        transaction.executeWithoutResult(s -> mayAdd(channel));
        var id = UUID.randomUUID();
        contents.save(me.companyId(), id, file.content(), file.type());
        try {
            transaction.executeWithoutResult(s -> {
                mayAdd(channel);
                db.execute("INSERT INTO chat.file (id, company_id, channel_id, user_id, name, content_type, look, size, seconds) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?)",
                        id, me.companyId(), channel, me.userId(), file.name(), file.type(), file.look(), (long) file.content().length, seconds == null ? null : Math.clamp(seconds, 0, 600));
            });
        } catch (RuntimeException e) {
            contents.delete(me.companyId(), id);
            throw e;
        }
        return id;
    }

    private void mayAdd(UUID channel) {
        if (!channels.place(channel, false).mayWrite(true)) throw Problem.notAllowed("You cannot write in this chat.");
    }

    Opened open(UUID id) {
        var me = ChatTypes.person();
        Record row = transaction.execute(s -> db.fetchOne("SELECT name, content_type, look FROM chat.file WHERE id = ?::uuid", id));
        if (row == null) throw Problem.notFound();
        return new Opened(row.get(0, String.class), row.get(1, String.class), row.get(2, String.class), contents.open(me.companyId(), id));
    }

    /** Ties files to the message they are sent with. */
    void attach(UUID channel, UUID message, List<UUID> files) {
        if (files.isEmpty()) return;
        if (db.execute("UPDATE chat.file SET message_id = ?::uuid WHERE id = ANY(?::uuid[]) AND channel_id = ?::uuid AND user_id = ?::uuid AND message_id IS NULL", message, files.toArray(UUID[]::new), channel, Actor.current().userId()) != files.size())
            throw Problem.invalid("One of the files is not there any more. Add it again.");
    }

    void removeOf(UUID... messages) {
        gone(db.fetch("DELETE FROM chat.file WHERE message_id = ANY(?::uuid[]) RETURNING id", (Object) messages).getValues(0, UUID.class));
    }

    /** A file that was chosen and then taken away again before sending. */
    void drop(UUID id) {
        ChatTypes.person();
        transaction.executeWithoutResult(s -> gone(db.fetch("DELETE FROM chat.file WHERE id = ?::uuid AND user_id = ?::uuid AND message_id IS NULL RETURNING id", id, Actor.current().userId()).getValues(0, UUID.class)));
    }

    /** The contents go after the change is saved, so a failed request never loses a file. */
    private void gone(List<UUID> files) {
        files.forEach(f -> jobs.add(kind(), new Gone(Actor.current().requireCompany(), f)));
    }

    /** Files that were chosen but never sent. */
    @Override
    public void run(LocalDate today) {
        gone(db.fetch("DELETE FROM chat.file WHERE message_id IS NULL AND created_at < now() - interval '1 day' RETURNING id").getValues(0, UUID.class));
    }

    @Override public String kind() { return "chat_file_gone"; }
    @Override public Class<Gone> payloadType() { return Gone.class; }
    @Override public void run(Gone gone) { contents.delete(gone.company(), gone.file()); }
}
