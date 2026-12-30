package com.modulyard.platform.connections;

import com.modulyard.platform.Company;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Sends text messages to phones, through the service the company connected. */
@Component
public class Texting {

    /** What fits in a few parts of a text. Everything longer costs the company more than it expects. */
    public static final int LONGEST = 600;

    private final Connections connections;
    private final Company.Current companies;

    Texting(Connections connections, Company.Current companies) {
        this.connections = connections;
        this.companies = companies;
    }

    public boolean ready() { return connections.ready(Connector.Kind.SMS); }

    /** @return the number as services want it, or null when it cannot be read */
    public String number(String written) { return PhoneNumbers.international(written, companies.get().countryCode()); }

    /**
     * Sends it after this transaction is saved.
     *
     * @param reference names this message, so asking twice sends it once
     * @return false when no service is connected or this is not a number that can be reached
     */
    public boolean send(String phone, String text, String reference) {
        var to = number(phone);
        if (to == null || !ready()) return false;
        var line = text.strip();
        connections.queue(Connector.Kind.SMS, "send", Map.of("to", to, "text", line.length() <= LONGEST ? line : line.substring(0, LONGEST - 1) + "…"), reference);
        return true;
    }
}
