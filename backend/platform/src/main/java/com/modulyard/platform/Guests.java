package com.modulyard.platform;

import java.util.Set;
import java.util.UUID;

/** People from outside the company who get into one part of the app for a while. */
public interface Guests {

    /**
     * Sends an invitation by email. Joining is told by {@link MemberChanged}.
     *
     * @param role the name of the role they get. It is made when it is not there, and never holds more than these rights
     * @param into what they are invited to, for the email
     */
    void invite(String email, String role, Set<String> permissions, String into);

    /** Takes back an invitation that nobody used yet. */
    void withdraw(String email);

    /** The person stays in the history, but cannot open the company any more. */
    void end(UUID user);
}
