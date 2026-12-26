package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.CAMPAIGN;
import static com.modulyard.marketing.Marketing.POST;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Plans posts for social networks. Nothing is sent from here: a person posts it, and is reminded on the day. */
@Configuration
class Posts implements Daily {

    /** How many characters fit. X counts some signs twice, so a text just below may still be too long there. */
    private static final Map<String, Integer> MOST = Map.of("X", 280, "INSTAGRAM", 2200, "LINKEDIN", 3000);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Settings settings;
    private final Notifications notifications;

    Posts(DSLContext db, ObjectProvider<Records> records, Settings settings, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.settings = settings;
        this.notifications = notifications;
    }

    @Bean
    RecordType marketingPost() {
        return new RecordType(POST, "Social post", "Social posts", "marketing.post", "name", Field.text("name", "Name, only for us").asRequired().searchable(),
                Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waiting for a yes", "APPROVED", "Approved", "POSTED", "Posted").asReadOnly(), Field.of("postOn", "Post on", Kind.DATE), Field.text("postTime", "At, such as 09:30"),
                Field.of("text", "Text", Kind.LONG_TEXT).asRequired().searchable(),
                Field.lines("places", "Networks", "marketing.post_place", Field.choice("network", "Network", "FACEBOOK", "Facebook", "INSTAGRAM", "Instagram", "LINKEDIN", "LinkedIn", "X", "X", "TIKTOK", "TikTok", "YOUTUBE", "YouTube", "WHATSAPP", "WhatsApp", "OTHER", "Another one").asRequired(),
                        Field.of("text", "Other text here, empty for the same", Kind.LONG_TEXT), Field.text("address", "Address of the post, once it is out")).asRequired(),
                Field.link("campaignId", "Belongs to campaign", CAMPAIGN).hiddenInList(), Field.link("askedById", "Asked by", Field.MEMBER).asReadOnly().hiddenInList(), Field.link("approvedById", "Approved by", Field.MEMBER).asReadOnly().hiddenInList())
                .sortedBy("-postOn").beforeSave(this::check)
                .lockedWhen(r -> r.is("state", "WAITING") || r.is("state", "APPROVED") ? Optional.of("Somebody looks at these words or said yes to them. Take it back to change it.") : Optional.empty())
                .action(new Action("ask", "Ask for a yes", POST + ".edit", false, r -> r.is("state", "DRAFT") && settings.get().approval(), r -> set(r, "asked for a yes", "WAITING", Actor.current().userId(), null)))
                .action(new Action("approve", "Approve", MarketingTypes.APPROVE, true, r -> r.is("state", "WAITING"), this::approve))
                .action(new Action("back", "Take back to change", POST + ".edit", false, r -> r.is("state", "WAITING") || r.is("state", "APPROVED"), r -> set(r, "taken back", "DRAFT", null, null)))
                .action(new Action("posted", "It is posted", POST + ".edit", false, r -> r.is("state", "APPROVED") || r.is("state", "DRAFT") && !settings.get().approval(), r -> set(r, "posted", "POSTED", r.link("askedById"), r.link("approvedById"))));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        if (d.text("postTime") != null && !d.text("postTime").matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem("postTime", "Write the time like 09:30.");
        var seen = new HashSet<Object>();
        var places = d.lines("places");
        for (int i = 0; i < places.size(); i++) {
            var place = places.get(i);
            var network = (String) place.get("network");
            var own = (String) place.get("text");
            var text = own == null ? d.text("text") : own;
            if (network != null && !network.equals("OTHER") && !seen.add(network)) d.problem("places." + i + ".network", "This is here twice.");
            else if (text != null && network != null && MOST.containsKey(network) && text.codePointCount(0, text.length()) > MOST.get(network))
                d.problem("places." + i + ".text", "At most " + MOST.get(network) + " characters fit here, and this has " + text.codePointCount(0, text.length()) + ". Write a shorter text for this network.");
            if (place.get("address") instanceof String address && !address.matches("https?://\\S+")) d.problem("places." + i + ".address", "Start with https://");
        }
    }

    private void set(Rec r, String what, String state, UUID asked, UUID approved) {
        var values = new HashMap<String, Object>();
        values.put("state", state);
        values.put("askedById", asked);
        values.put("approvedById", approved);
        records.getObject().set(POST, r.id(), values, what);
    }

    private void approve(Rec r) {
        var me = Actor.current().userId();
        if (me != null && me.equals(r.link("askedById"))) throw Problem.conflict("You asked for this yes, so another person has to give it.");
        set(r, "approved", "APPROVED", r.link("askedById"), me);
        if (r.link("askedById") != null) notifications.send(Notifications.Kind.ALERT, List.of(r.link("askedById")), "\"" + r.text("name") + "\" was approved. It can go out.", POST, r.id());
    }

    @Override
    public void run(LocalDate today) {
        for (var p : db.fetch("SELECT id, name, post_time, owner_id, state FROM marketing.post WHERE post_on = ?::date AND state <> 'POSTED' AND archived_at IS NULL AND owner_id IS NOT NULL ORDER BY post_time, id", today))
            notifications.remind(Notifications.Kind.REMINDER, List.of(p.get(3, UUID.class)), "Post today" + (p.get(2) == null ? "" : " at " + p.get(2)) + ": " + p.get(1) + ("WAITING".equals(p.get(4)) ? ". Nobody said yes to it yet." : ""), POST, p.get(0, UUID.class));
    }
}
