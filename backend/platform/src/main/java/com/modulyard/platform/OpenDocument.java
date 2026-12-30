package com.modulyard.platform;

import com.modulyard.platform.records.Rec;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Lets people outside the company see and answer a record of this type through a secret address. Provide it as a bean.
 *
 * @param choices what they can switch on and off before they answer, such as the optional lines of a quote
 * @param pay lets them pay it online, or null
 */
public record OpenDocument(String type, Function<Rec, List<Choice>> choices, List<Answer> answers, Pay pay) {

    public OpenDocument(String type, Function<Rec, List<Choice>> choices, List<Answer> answers) { this(type, choices, answers, null); }

    /**
     * @param amount what they can pay now, as text, or null when there is nothing to pay
     * @param start gets the record and the address to come back to, and gives the address of the payment page. It runs outside a transaction.
     */
    public record Pay(Function<Rec, String> amount, java.util.function.BiFunction<Rec, String, String> start) {}

    public record Choice(UUID id, String title, String amount, boolean chosen) {}
    /** @param good drawn as the main button; the others ask for a reason */
    public record Answer(String key, String title, boolean good, Predicate<Rec> available, Consumer<Given> run) {}
    /** @param name who answered; @param chosen the choices they kept */
    public record Given(Rec record, String name, String note, Set<UUID> chosen) {}
}
