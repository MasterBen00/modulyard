package com.modulyard.platform;

/** Does something with the mail of a mailbox, such as opening tickets. The company chooses in Settings which mailbox feeds which receiver. */
public interface MailReceiver {

    /** The key of the module, which also names this receiver. */
    String module();

    /** What happens with the mail, such as "Becomes tickets of the help desk". */
    String title();

    /**
     * Called outside a transaction and as the system. The same mail may come again after a breakdown.
     *
     * @return what became of it, in a few words for the list under the mailbox
     */
    String received(IncomingMail mail);
}
