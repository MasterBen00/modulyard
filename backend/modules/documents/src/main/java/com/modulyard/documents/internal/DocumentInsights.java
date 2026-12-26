package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.DOCUMENT;

import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DocumentInsights {

    @Bean
    Insights documentsInsights(DSLContext db) {
        return new Insights("documents", List.of(
                new Watch("documents.pages", "Wiki pages to look at again", Watch.Kind.CHECK, "Read the page. Change what is no longer right, or say that it is still right.", com.modulyard.documents.Documents.PAGE + ".view", day -> Watch.rows(db, com.modulyard.documents.Documents.PAGE,
                        "SELECT name || ', ' || to_char(check_on, 'FMDD Mon'), id FROM documents.page WHERE archived_at IS NULL AND check_on <= ?::date ORDER BY check_on, name", day)),
                new Watch("documents.notice", "Contracts to decide about", Watch.Kind.LATE, "They end or go on by themselves soon. Give notice in time, or keep them.", com.modulyard.documents.Documents.CONTRACT + ".view", day -> Watch.rows(db, com.modulyard.documents.Documents.CONTRACT,
                        "SELECT c.name || ' with ' || c.party || ': notice until ' || " + Contracts.NOTICE + ", c.id FROM documents.contract c WHERE c.state = 'ACTIVE' AND c.archived_at IS NULL AND " + Contracts.NOTICE + " BETWEEN ?::date AND ?::date + 30 ORDER BY " + Contracts.NOTICE + ", c.id", day, day)),
                new Watch("documents.duties", "Promises in contracts that are late", Watch.Kind.LATE, "The day in the contract has passed. Do it, or ask the other side.", com.modulyard.documents.Documents.CONTRACT + ".view", day -> Watch.rows(db, com.modulyard.documents.Documents.CONTRACT,
                        "SELECT c.name || ': ' || d.what, c.id FROM documents.contract c JOIN documents.contract_duty d ON d.parent_id = c.id WHERE c.state <> 'ENDED' AND c.archived_at IS NULL AND NOT d.done AND d.until_on < ?::date ORDER BY d.until_on, c.id", day)),
                new Watch("documents.unread", "Policies people did not confirm in time", Watch.Kind.LATE, "See the report Who read the policies.", Policies.MANAGE, day -> Watch.rows(db, com.modulyard.documents.Documents.POLICY,
                        "SELECT p.name || ': ' || count(*), p.id FROM documents.policy p JOIN documents.policy_reading g ON g.policy_id = p.id AND g.round = p.round JOIN platform.membership m ON m.company_id = g.company_id AND m.user_id = g.person_id AND m.active WHERE p.state = 'ACTIVE' AND p.archived_at IS NULL AND g.confirmed_at IS NULL AND g.due_on < ?::date GROUP BY p.id, p.name ORDER BY p.name", day)),
                new Watch("documents.expired", "Documents that expired", Watch.Kind.LATE, "Add a new version, change the date, or archive them.", DOCUMENT + ".view", day -> Watch.rows(db, DOCUMENT,
                        "SELECT d.name, d.id FROM documents.document d WHERE d.archived_at IS NULL AND d.expires_on < ?::date ORDER BY d.expires_on", day)),
                new Watch("documents.waiting", "Documents in review for more than a week", Watch.Kind.LATE, "Ask whoever decides, or take them back.", DOCUMENT + ".view", day -> Watch.rows(db, DOCUMENT,
                        "SELECT d.name, d.id FROM documents.document d WHERE d.archived_at IS NULL AND d.state = 'REVIEW' AND d.updated_at < now() - interval '7 days' ORDER BY d.updated_at"))),
                List.of(), List.of(new Undo(DOCUMENT, r -> r.is("state", "REVIEW") ? Step.by("takeBack", "The document goes back to draft, and nobody is asked to approve it.") : null)), null);
    }
}
