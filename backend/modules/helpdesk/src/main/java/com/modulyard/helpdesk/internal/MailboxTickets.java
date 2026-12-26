package com.modulyard.helpdesk.internal;

import com.modulyard.platform.IncomingMail;
import com.modulyard.platform.MailReceiver;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Mail of the help desk's own mailbox becomes tickets and answers. */
@Component
class MailboxTickets implements MailReceiver {

    private final Incoming incoming;
    private final TransactionTemplate transaction;

    MailboxTickets(Incoming incoming, TransactionTemplate transaction) {
        this.incoming = incoming;
        this.transaction = transaction;
    }

    @Override public String module() { return "helpdesk"; }
    @Override public String title() { return "Becomes tickets of the help desk"; }

    @Override
    public String received(IncomingMail mail) {
        var outcome = transaction.execute(s -> incoming.receive(Incoming.parse(mail.raw())));
        return switch (outcome.result()) { case "new" -> "New ticket"; case "answer" -> "Added to a ticket"; default -> outcome.reason(); };
    }
}
