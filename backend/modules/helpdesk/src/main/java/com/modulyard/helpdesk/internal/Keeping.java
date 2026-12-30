package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.TICKET;

import com.modulyard.platform.IncomingMail;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.RecordFiles;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Puts the files a customer sent on the ticket. Only kinds that cannot run anything are kept. */
@Component
class Keeping {

    private static final int MOST = 20, MOST_BYTES = 25_000_000;

    private final ObjectProvider<RecordFiles> files;
    private final Tickets tickets;

    Keeping(ObjectProvider<RecordFiles> files, Tickets tickets) {
        this.files = files;
        this.tickets = tickets;
    }

    void keep(UUID ticket, List<IncomingMail.File> all) {
        var left = new ArrayList<String>();
        int kept = 0;
        for (var file : all) {
            if (kept >= MOST || file.content().length > MOST_BYTES || !kept(ticket, file)) left.add(file.name());
            else kept++;
        }
        if (left.isEmpty()) return;
        var names = String.join(", ", left.subList(0, Math.min(left.size(), 20)));
        tickets.systemNote(ticket, "These files were not kept: " + names.substring(0, Math.min(names.length(), 2000)) + ". They are too large, or of a kind that could be harmful. Ask for them another way if you need them.");
    }

    private boolean kept(UUID ticket, IncomingMail.File file) {
        try {
            files.getObject().add(TICKET, ticket, file.name(), file.content());
            return true;
        } catch (Problem e) {
            return false;
        }
    }
}
