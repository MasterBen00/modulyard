package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MarketingTypes {

    static final String SEND = "marketing.campaign.send", APPROVE = "marketing.campaign.approve", SETTINGS = "marketing.settings.manage", RECEIVE = "marketing.result.receive", REPORTS = "marketing.reports.view";

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field ABOUT = Field.of("about", "About", Kind.LONG_TEXT).hiddenInList();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData marketingPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Chosen for a campaign", "marketing.selection").erase("detail = 'Erased'"),
                com.modulyard.platform.PersonalData.Place.of("Campaign texts", "marketing.text_message").erase("phone", "note = 'Erased'").busyWhen("t.state = 'WAITING'", "A campaign text is waiting to be sent."),
                com.modulyard.platform.PersonalData.Place.of("Permission to text", "marketing.text_consent").erase("phone = 'erased-' || t.id", "state = 'LEFT'", "left_at = coalesce(left_at, now())"),
                com.modulyard.platform.PersonalData.Place.of("Clicks", "marketing.click").where("t.message_id IN (SELECT m.id FROM marketing.message m WHERE (m.contact_id = who.contact OR lower(m.email) = who.email))").erase("visitor"),
                com.modulyard.platform.PersonalData.Place.of("Email results", "marketing.delivery_result").where("(lower(t.email) = who.email OR t.message_id IN (SELECT m.id FROM marketing.message m WHERE m.contact_id = who.contact))").erase("email = 'erased@erased.invalid'", "detail", "external_id = md5(external_id)"),
                com.modulyard.platform.PersonalData.Place.of("Campaign emails", "marketing.message").orEmail("email").erase("email = 'erased@erased.invalid'", "note").busyWhen("t.state IN ('HELD', 'WAITING', 'SENDING')", "A campaign email is waiting to be sent."),
                com.modulyard.platform.PersonalData.Place.of("Forms filled in", "marketing.entry").orEmail("email").erase("name = 'Erased person'", "email = 'erased@erased.invalid'", "phone", "organisation", "message"),
                com.modulyard.platform.PersonalData.Place.of("Guests of events", "marketing.guest").where("lower(t.email) = who.email").erase("name = 'Erased person'", "email = 'erased-' || t.id || '@erased.invalid'", "phone"),
                com.modulyard.platform.PersonalData.Place.of("Invited as a friend", "marketing.referral").orEmail("email").erase("name = 'Erased person'", "email = 'erased-' || t.id || '@erased.invalid'", "seen_from"),
                com.modulyard.platform.PersonalData.Place.of("Referral code", "marketing.referral_code").erase("name = 'Erased person'", "open = false"),
                com.modulyard.platform.PersonalData.Place.of("Permission to write", "marketing.consent").orEmail("email").erase("email = 'erased-' || t.id || '@erased.invalid'", "state = 'LEFT'"));
    }

    @Bean
    static ModuleTables marketingTables() { return new ModuleTables("marketing", List.of("contacts")); }

    @Bean
    RecordType marketingCampaign(Campaigns campaigns) {
        return new RecordType(CAMPAIGN, "Campaign", "Campaigns", "marketing.campaign", "name", NAME,
                Field.choice("state", "State", "DRAFT", "Draft", "SCHEDULED", "Planned", "SENDING", "Sending", "CHOOSING", "Choosing the winner", "PAUSED", "Paused", "SENT", "Sent", "STOPPED", "Stopped").asReadOnly(),
                Field.link("audienceId", "Audience", AUDIENCE), Field.link("topicId", "Topic", TOPIC), Field.of("sendAt", "Starts at", Kind.MOMENT).asReadOnly(),
                Field.of("cost", "Cost", Kind.MONEY), Field.of("perHour", "Most mails an hour", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("tagLinks", "Add campaign words (utm) to links", Kind.YES_NO).hiddenInList(),
                Field.of("forJourneys", "Only used in journeys", Kind.YES_NO).hiddenInList(), Field.of("test", "Test two versions first", Kind.YES_NO).hiddenInList(), Field.of("testShare", "Part of the people in the test, %", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("testHours", "Hours to wait after the test", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.choice("testBy", "Winner chosen by", "CLICKS", "Most clicks", "HAND", "A person").hiddenInList(), Field.choice("winner", "Winner", "A", "Version A", "B", "Version B").asReadOnly().hiddenInList(),
                Field.of("controlShare", "Part of the people who get nothing, to compare, %", Kind.WHOLE_NUMBER).hiddenInList(), Field.link("approvedById", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("approvedAt", "Approved", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.of("startedAt", "Started", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("finishedAt", "Finished", Kind.MOMENT).asReadOnly().hiddenInList(), Field.text("stopReason", "Why it stopped").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-createdAt").beforeSave(campaigns::check)
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This campaign is planned or was sent, so it stays as it is. You can still change its cost and note below."))
                .action(new Action("approve", "Approve", APPROVE, true, campaigns::waitsForApproval, campaigns::approve))
                .action(new Action("unschedule", "Take back to change", SEND, true, r -> r.is("state", "SCHEDULED"), campaigns::unschedule))
                .action(new Action("pause", "Pause", SEND, false, r -> r.is("state", "SENDING") || r.is("state", "CHOOSING"), campaigns::pause))
                .action(new Action("resume", "Continue", SEND, false, r -> r.is("state", "PAUSED"), campaigns::resume))
                .action(new Action("stop", "Stop for good", SEND, true, r -> r.is("state", "SENDING") || r.is("state", "CHOOSING") || r.is("state", "PAUSED"), campaigns::stop));
    }

    @Bean
    RecordType marketingAudience() {
        return new RecordType(AUDIENCE, "Audience", "Audiences", "marketing.audience", "name", NAME,
                Field.choice("kind", "Kind", "LIVE", "Live, worked out each time", "FIXED", "Fixed, only changed by hand").startingWith("LIVE").asRequired(), ABOUT, Field.of("workedOutAt", "Fixed at", Kind.MOMENT).asReadOnly().hiddenInList());
    }

    @Bean
    RecordType marketingTemplate() {
        return new RecordType(TEMPLATE, "Email template", "Email templates", "marketing.template", "name", NAME, Field.text("subject", "Subject").asReadOnly(), ABOUT).beforeSave(d -> d.setIfEmpty("subject", ""));
    }

    @Bean
    RecordType marketingConsent(Consents consents, Access access) {
        return new RecordType(CONSENT, "Permission", "Permissions", "marketing.consent", "email", Field.of("email", "Email", Kind.EMAIL).asRequired().searchable(), Field.link("contactId", "Contact", Contacts.CONTACT),
                Field.choice("state", "State", "PENDING", "Asked to confirm", "ALLOWED", "Said yes", "LEFT", "Left").asReadOnly(), Field.choice("blocked", "Blocked", "BOUNCE", "Mail came back", "COMPLAINT", "Marked as spam").asReadOnly(),
                Field.choice("how", "How they said yes", Consents.HOW), Field.of("wording", "What they agreed to", Kind.LONG_TEXT).hiddenInList(), Field.text("source", "Where"), Field.of("givenOn", "Given on", Kind.DATE).startingWith("TODAY"),
                Field.of("leftAt", "Left at", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-createdAt").beforeSave(consents::check).afterSave(consents::saved).lockedWhen(r -> Optional.of("This is proof, so it stays as it was written down. What happened later is in the list below."))
                .action(new Action("leave", "They want no more mail", CONSENT + ".edit", true, r -> !r.is("state", "LEFT"), r -> { access.edit(CONSENT, r.id()); consents.leave(r.id(), null, null); }))
                .action(new Action("unblock", "Try this address again", CONSENT + ".edit", true, r -> r.is("blocked", "BOUNCE"), r -> { access.edit(CONSENT, r.id()); consents.unblock(r); }));
    }

    @Bean
    RecordType marketingTextConsent(TextCampaigns texts, Access access) {
        return new RecordType(TEXT_CONSENT, "Text permission", "Text permissions", "marketing.text_consent", "phone", Field.of("phone", "Phone", Kind.PHONE).asRequired().searchable(), Field.link("contactId", "Contact", Contacts.CONTACT),
                Field.choice("state", "State", "ALLOWED", "Said yes", "LEFT", "Left").asReadOnly(), Field.choice("how", "How they said yes", TextCampaigns.HOW).asRequired(), Field.of("wording", "What they agreed to", Kind.LONG_TEXT).asRequired().hiddenInList(),
                Field.text("source", "Where").asRequired(), Field.of("givenOn", "Given on", Kind.DATE).startingWith("TODAY"), Field.of("leftAt", "Left at", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-createdAt").beforeSave(texts::checkConsent).lockedWhen(r -> Optional.of("This is proof, so it stays as it was written down. What happened later is in the history."))
                .action(new Action("leave", "They want no more texts", TEXT_CONSENT + ".edit", true, r -> !r.is("state", "LEFT"), r -> { access.edit(TEXT_CONSENT, r.id()); texts.left(r); }));
    }

    @Bean
    RecordType marketingTextCampaign(TextCampaigns texts) {
        return new RecordType(TEXT_CAMPAIGN, "Text campaign", "Text campaigns", "marketing.text_campaign", "name", NAME,
                Field.choice("state", "State", "DRAFT", "Draft", "SENDING", "Started", "PAUSED", "Paused", "SENT", "Sent", "STOPPED", "Stopped").asReadOnly(), Field.link("audienceId", "Audience", AUDIENCE).asRequired(),
                Field.of("text", "Text ({first_name} becomes the name)", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("sendAt", "Not before", Kind.MOMENT), Field.of("cost", "Cost", Kind.MONEY).hiddenInList(),
                Field.link("approvedById", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("startedAt", "Began", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("finishedAt", "Finished", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.text("stopReason", "Why it stopped").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-createdAt").beforeSave(texts::check).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This campaign was started, so it stays as it is."))
                .action(new Action("approve", "Approve", APPROVE, true, texts::waitsForApproval, texts::approve))
                .action(new Action("start", "Start", SEND, true, r -> r.is("state", "DRAFT"), texts::start))
                .action(new Action("pause", "Pause", SEND, false, r -> r.is("state", "SENDING"), texts::pause))
                .action(new Action("resume", "Continue", SEND, false, r -> r.is("state", "PAUSED"), texts::resume))
                .action(new Action("stop", "Stop for good", SEND, true, r -> r.is("state", "SENDING") || r.is("state", "PAUSED"), texts::stop));
    }

    @Bean RecordType marketingTopic() { return RecordType.forSetUp(TOPIC, "Topic", "Topics", "marketing.topic", "name", NAME, Field.text("about", "What people read about it")); }

    @Bean
    RecordType marketingForm(Forms forms, CrmLink crm) {
        return new RecordType(FORM, "Form", "Forms", "marketing.form", "name", NAME, Field.text("title", "Heading on the page").asRequired(), Field.of("open", "Open for answers", Kind.YES_NO),
                Field.of("askPhone", "Ask for a phone number", Kind.YES_NO).hiddenInList(), Field.of("askOrganisation", "Ask for the organisation", Kind.YES_NO).hiddenInList(), Field.of("askMessage", "Ask for a message", Kind.YES_NO).hiddenInList(),
                Field.of("wording", "Permission they can give, in full", Kind.LONG_TEXT).hiddenInList(), Field.link("campaignId", "Campaign", CAMPAIGN), Field.text("source", "Source"),
                Field.text("button", "Words on the button").startingWith("Send").hiddenInList(), Field.of("thanks", "Shown after sending", Kind.LONG_TEXT).startingWith("Thank you. We have got your answer.").hiddenInList(),
                Field.of("makeLead", "Make a lead in CRM", Kind.YES_NO).hiddenInList(), Field.text("code", "Code in the address").asReadOnly().hiddenInList())
                .beforeSave(forms::check).beforeSave(d -> { if (d.yes("makeLead") && !crm.here()) d.problem("makeLead", "CRM is not used here."); });
    }

    @Bean
    RecordType marketingEntry(Access access, ObjectProvider<Records> records) {
        return new RecordType(ENTRY, "Form answer", "Form answers", "marketing.entry", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.of("email", "Email", Kind.EMAIL).asReadOnly(), Field.link("formId", "Form", FORM).asReadOnly(),
                Field.choice("state", "State", "NEW", "New", "DONE", "Answered").startingWith("NEW").asReadOnly(), Field.of("phone", "Phone", Kind.PHONE).asReadOnly().hiddenInList(), Field.text("organisation", "Organisation").asReadOnly().hiddenInList(),
                Field.of("message", "Message", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("agreed", "Ticked the permission", Kind.YES_NO).asReadOnly().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly(),
                Field.text("source", "Source").asReadOnly(), Field.link("campaignId", "Campaign", CAMPAIGN).asReadOnly())
                .sortedBy("-createdAt").createdBySystem().beforeSave(d -> d.setIfEmpty("state", "NEW"))
                .action(new Action("done", "Mark as answered", ENTRY + ".edit", false, r -> r.is("state", "NEW"), r -> { access.edit(ENTRY, r.id()); records.getObject().set(ENTRY, r.id(), Map.of("state", "DONE"), "answered"); }))
                .action(new Action("reopen", "Open again", ENTRY + ".edit", false, r -> r.is("state", "DONE"), r -> { access.edit(ENTRY, r.id()); records.getObject().set(ENTRY, r.id(), Map.of("state", "NEW"), "opened again"); }));
    }

    @Bean
    RecordType marketingLink() {
        return new RecordType(TRACKED_LINK, "Tracked link", "Tracked links", "marketing.tracked_link", "name", NAME, Field.text("url", "Goes to").asRequired(), Field.link("campaignId", "Campaign", CAMPAIGN), Field.text("source", "Source, such as Poster"),
                Field.text("code", "Code in the address").asReadOnly().hiddenInList()).beforeSave(MarketingTypes::checkLink);
    }

    private static void checkLink(Draft d) {
        if (d.isNew()) d.set("code", Addresses.code());
        if (d.text("url") != null && !Texts.isWebAddress(d.text("url"))) d.problem("url", "Enter a complete address that starts with https://.");
    }

    @Bean
    RecordType marketingBrandAsset() {
        return RecordType.forSetUp(com.modulyard.marketing.Marketing.BRAND_ASSET, "Brand file", "Brand files", "marketing.brand_asset", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("kind", "Kind", "LOGO", "Logo", "COLOUR", "Colour", "FONT", "Letters", "PICTURE", "Picture", "VIDEO", "Video", "TEXT", "Text").asRequired().startingWith("LOGO"),
                Field.text("value", "Colour such as #0a66ff, name of the letters, or the words").searchable(), Field.of("rules", "How to use it, and how not", Kind.LONG_TEXT).hiddenInList(), Field.text("source", "Who made it, and what the licence allows").hiddenInList(), Field.of("useUntil", "May be used until, empty without an end", Kind.DATE))
                .beforeSave(d -> { if ("COLOUR".equals(d.text("kind")) && (d.text("value") == null || !d.text("value").matches("#[0-9a-fA-F]{6}"))) d.problem("value", "Write the colour like #0a66ff."); });
    }

    @Bean
    ModuleManifest marketingManifest(RecordType marketingCampaign, RecordType marketingAudience, RecordType marketingTemplate, RecordType marketingConsent, RecordType marketingTopic, RecordType marketingForm, RecordType marketingEntry, RecordType marketingLink,
            RecordType marketingSurvey, RecordType marketingEvent, RecordType marketingGuest, RecordType marketingBrandAsset, RecordType marketingPost, RecordType marketingReferralProgramme, RecordType marketingReferralCode, RecordType marketingReferral, RecordType marketingJourney, RecordType marketingTextCampaign, RecordType marketingTextConsent) {
        var all = new ArrayList<Permission>(List.of(new Permission(SEND, "Start and stop campaigns", false, Staff.NOTHING), new Permission(APPROVE, "Approve campaigns and posts, when the settings ask for it", false, Staff.NOTHING), new Permission(SETTINGS, "Change marketing settings", false, Staff.NOTHING),
                new Permission(RECEIVE, "Hand in bounces, complaints and replies (for an API key)", false, Staff.NOTHING), new Permission(REPORTS, "See marketing reports", false)));
        for (var type : List.of(marketingJourney, marketingCampaign, marketingTextCampaign, marketingAudience, marketingTemplate, marketingTopic, marketingForm, marketingEntry, marketingLink, marketingSurvey, marketingEvent, marketingGuest, marketingBrandAsset, marketingPost, marketingReferralProgramme, marketingReferralCode, marketingReferral)) all.addAll(type.permissions());
        // Writing down that somebody said yes opens the way to mail them, so it is given on purpose.
        for (var type : List.of(marketingConsent, marketingTextConsent)) for (var p : type.permissions()) all.add(p.key().endsWith(".create") || p.key().endsWith(".edit") ? new Permission(p.key(), p.title(), p.scoped(), Staff.NOTHING) : p);
        return new ModuleManifest("marketing", "Marketing", List.of("contacts"), all);
    }
}
