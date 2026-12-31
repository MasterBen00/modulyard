package com.modulyard.contacts.internal;

import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ContactInsights {

    private static final String SEE = Contacts.CONTACT + ".view";

    @Bean
    Insights contactInsights(DSLContext db) {
        return new Insights("contacts", List.of(
                new Watch("contacts.twice", "Contacts that may be there twice", Watch.Kind.CHECK, "Two contacts have the same email address. Open one of them and join them, so that nothing is counted or sent twice.", SEE, day -> Watch.rows(db, Contacts.CONTACT, """
                        WITH same AS MATERIALIZED (SELECT (array_agg(id ORDER BY id))[1:20] AS ids FROM contacts.contact WHERE archived_at IS NULL AND email IS NOT NULL GROUP BY lower(email) HAVING count(*) > 1 ORDER BY min(name) LIMIT 1000)
                        SELECT c.name || ' and ' || o.name || ': ' || lower(c.email), c.id FROM same JOIN contacts.contact c ON c.id = ANY(same.ids) JOIN contacts.contact o ON o.id = ANY(same.ids) AND o.id > c.id
                         WHERE c.organisation_id IS DISTINCT FROM o.id AND o.organisation_id IS DISTINCT FROM c.id ORDER BY c.name""")),
                new Watch("contacts.unreachable", "Customers without email and phone", Watch.Kind.CHECK, "You cannot send them an invoice or a reminder. Add an email address or a phone number.", SEE, day -> Watch.rows(db, Contacts.CONTACT, """
                        SELECT name, id FROM contacts.contact WHERE customer AND archived_at IS NULL AND email IS NULL AND phone IS NULL ORDER BY name"""))),
                List.of(new Figure("contacts.new_customers", "New customers", "Customers that were added in these days and are not archived.", SEE, Kind.WHOLE_NUMBER, Better.MORE, false, null, between(db, """
                        SELECT count(*) FROM contacts.contact WHERE customer AND archived_at IS NULL AND (created_at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date BETWEEN ?::date AND ?::date"""))),
                List.of(), null);
    }
}
