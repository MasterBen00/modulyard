package com.modulyard.chat.internal;

import com.modulyard.chat.Chat;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ChatTypes {

    /** The migration names this one too: without it the database shows no chats. */
    static final String USE = "chat.message.create";
    static final String START = "chat.channel.create";
    static final String MANAGE = "chat.channel.manage";
    static final String INVITE = "chat.guest.invite";
    /** Not a record type. Alerts carry it, and the web app opens the chat for it. */
    static final String CHANNEL = "chat.channel";

    @Bean
    static ModuleTables chatTables() {
        return new ModuleTables("chat", List.of());
    }

    /** Text somebody took out of a chat on purpose, or wrote down for themselves. It follows the usual rights of records, not those of the chat. */
    @Bean
    RecordType chatNote() {
        return new RecordType(Chat.NOTE, "Note", "Notes", "chat.note", "name", Field.text("name", "Title").asRequired().searchable(), Field.of("text", "Text", Kind.LONG_TEXT).searchable().hiddenInList()).sortedBy("-createdAt");
    }

    @Bean
    ModuleManifest chatManifest(RecordType chatNote, RecordType chatNews, RecordType chatKeepRule, RecordType chatHold, RecordType chatEvidence) {
        var all = new ArrayList<Permission>(List.of(new Permission(USE, "Use team chat: read, write and send files", false), new Permission(START, "Start public and private channels", false),
                new Permission(MANAGE, "Manage all public channels and announcements. Gives no access to private chats", false, Staff.NOTHING),
                new Permission(INVITE, "Invite guests from outside the company into a private channel", false, Staff.NOTHING)));
        chatNote.permissions().forEach(p -> all.add(p.forStaff(Staff.OWN)));
        chatNews.permissions().forEach(p -> all.add(p.forStaff(Staff.NOTHING)));
        for (var type : List.of(chatKeepRule, chatHold, chatEvidence)) type.permissions().forEach(p -> all.add(p.forStaff(Staff.NOTHING)));
        return new ModuleManifest("chat", "Team chat", List.of(), all);
    }

    /** Chats are for people. A key made by somebody must not read along in their name. */
    static Actor person() {
        var actor = Actor.current();
        actor.require(USE);
        if (actor.keyRole() != null || actor.userId() == null) throw Problem.notAllowed("Team chat cannot be used with an API key.");
        return actor;
    }
}
