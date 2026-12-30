package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryTypes.REPORTS;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LaundryReports {

    private static final List<Field> DATES = List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE));
    static final String LATE = "t.promised_on < ?::date AND EXISTS (SELECT 1 FROM laundry.piece p WHERE p.ticket_id = t.id AND NOT p.handed_out AND NOT p.written_off AND (p.missing OR p.progress < cardinality(t.steps)))";
    static final String UNCOLLECTED = "t.ready_on <= ?::date - coalesce((SELECT reminder_days FROM laundry.settings),7) AND t.state IN ('READY','PART')";
    private final DSLContext db;
    private final LaundryStore store;

    LaundryReports(DSLContext db, LaundryStore store) {
        this.db = db;
        this.store = store;
    }

    @Bean Report laundryTurnoverReport() {
        return new Report("laundry.turnover", "Laundry turnover", "Counter charges by service on the days orders were taken.", REPORTS, DATES, a -> {
            var s = sheet(text("Service"), number("Tags"), money("Charged"));
            for (var r : db.fetch("""
                    SELECT p.service,count(*)::int,sum(p.amount) FROM laundry.piece p JOIN laundry.ticket t ON t.id = p.ticket_id
                     WHERE t.taken_on BETWEEN ?::date AND ?::date GROUP BY p.service ORDER BY p.service
                    """, a.date("from"), a.date("to"))) s.row(0, null, Counter.service(r.get(0, String.class)), r.get(1), r.get(2));
            return s.done();
        });
    }

    @Bean Report laundryPiecesReport() {
        return new Report("laundry.pieces", "Piece work by day", "Scans and other work done by each person, including repeat work.", REPORTS, DATES, a -> {
            var s = sheet(date("Day"), text("Person"), text("Step"), number("Scans"));
            for (var r : db.fetch("""
                    SELECT on_date,coalesce(person,'System'),verb,count(*)::int FROM laundry.piece_event
                    WHERE on_date BETWEEN ?::date AND ?::date GROUP BY 1,2,3,person_id ORDER BY 1,2,3
                    """, a.date("from"), a.date("to"))) s.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3));
            return s.done();
        });
    }

    @Bean Report laundryLateReport() {
        return new Report("laundry.late", "Late laundry orders", "Orders past their promised day with work left.", REPORTS, List.of(), a -> {
            var s = sheet(text("Order"), text("Customer"), date("Promised"), number("Tags"));
            for (var r : db.fetch("""
                    SELECT t.id,t.number,c.name,t.promised_on,t.piece_count FROM laundry.ticket t JOIN contacts.contact c ON c.id = t.contact_id WHERE
                    """ + LATE + " ORDER BY t.promised_on,t.number", store.today())) s.row(0, "/r/" + TICKET + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            return s.done();
        });
    }

    @Bean Report laundryUncollectedReport() {
        return new Report("laundry.uncollected", "Laundry still here", "Ready pieces that have waited as long as the reminder period.", REPORTS, List.of(), a -> {
            var s = sheet(text("Order"), text("Customer"), date("Ready"), date("Reminded"), number("Still here"));
            for (var r : db.fetch("""
                    SELECT t.id,t.number,c.name,t.ready_on,t.reminded_on,(SELECT count(*)::int FROM laundry.piece p WHERE p.ticket_id = t.id AND NOT p.handed_out AND NOT p.written_off)
                     FROM laundry.ticket t JOIN contacts.contact c ON c.id = t.contact_id WHERE
                    """ + UNCOLLECTED + " ORDER BY t.ready_on,t.number", store.today())) s.row(0, "/r/" + TICKET + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return s.done();
        });
    }

    @Bean Report laundryClaimsReport() {
        return new Report("laundry.claims", "Laundry claims", "Damage and loss claims by the day they were opened.", REPORTS, DATES, a -> {
            var s = sheet(date("Opened"), text("Tag"), text("Kind"), text("Decision"), money("Value"), money("Award"));
            for (var r : db.fetch("""
                    SELECT id,name,initcap(kind),initcap(decision),opened_on,value,award FROM laundry.claim
                    WHERE opened_on BETWEEN ?::date AND ?::date ORDER BY opened_on,name
                    """, a.date("from"), a.date("to"))) s.row(0, "/r/" + CLAIM + "/" + r.get(0), r.get(4), r.get(1), r.get(2), r.get(3), r.get(5), r.get(6));
            return s.done();
        });
    }

    @Bean Report laundryLinenReport() {
        return new Report("laundry.linen", "Linen at customers", "Current linen held at each customer and losses recorded so far.", REPORTS, List.of(), a -> {
            var s = sheet(text("Customer"), text("Contract"), text("Unit"), text("Owner"), number("At customer"), number("Lost"));
            for (var r : db.fetch("""
                    SELECT t.id,c.name,t.name,CASE WHEN t.unit = 'KG' THEN 'Kg' ELSE 'Pieces' END,CASE WHEN t.rented THEN 'Laundry' ELSE 'Customer' END,
                           t.opening_stock + coalesce(sum(l.clean - l.dirty - l.shrinkage),0),coalesce(sum(l.shrinkage),0)
                    FROM laundry.contract t JOIN contacts.contact c ON c.id = t.contact_id LEFT JOIN laundry.linen l ON l.contract_id = t.id
                    GROUP BY t.id,c.name ORDER BY c.name,t.name
                    """)) s.row(0, "/r/" + CONTRACT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return s.done();
        });
    }
}
