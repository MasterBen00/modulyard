package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.APPLICANT;
import static com.modulyard.hr.Hr.EMPLOYEE;
import static com.modulyard.hr.Hr.INTERVIEW;
import static com.modulyard.hr.Hr.OFFER;
import static com.modulyard.hr.Hr.OPENING;
import static com.modulyard.hr.Hr.POSITION;

import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Openings, the people who want them, talks with them and offers. */
@Configuration
class HiringTypes {

    @Bean
    RecordType hrOpening(Hiring hiring, Headcount headcount) {
        return new RecordType(OPENING, "Job opening", "Job openings", "hr.opening", "name", Field.text("name", "Job").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Draft", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(),
                Field.link("positionId", "Position", POSITION), Field.link("departmentId", "Department", "organisation.department"), Field.link("branchId", "Branch", "organisation.branch"),
                Field.of("places", "People needed", Kind.WHOLE_NUMBER).asRequired().startingWith("1"), Field.choice("kind", "Kind of work", "FULL_TIME", "Full time", "PART_TIME", "Part time", "TEMPORARY", "For some time", "INTERNSHIP", "Internship").startingWith("FULL_TIME").asRequired(),
                Field.text("pay", "Pay, as people see it").hiddenInList(), Field.of("about", "About the job", Kind.LONG_TEXT).hiddenInList(), Field.of("onPage", "Show it on the jobs page", Kind.YES_NO).startingWith("true").hiddenInList(),
                Field.of("openedOn", "Opened on", Kind.DATE).asReadOnly(), Field.of("closesOn", "Last day to apply", Kind.DATE),
                Field.link("approvedById", "Headcount approved by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.of("approvedAt", "Headcount approved at", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-openedOn").beforeSave(d -> {
                    if (d.get("places") instanceof Integer n && (n < 1 || n > 1000)) d.problem("places", "Use between 1 and 1,000.");
                    headcount.checkOpening(d);
                })
                .beforeArchive(r -> {
                    if (r.get("approvedAt") != null || r.is("state", "OPEN") && headcount.controlled(r))
                        throw Problem.conflict("Close or withdraw this requisition before archiving it.");
                })
                .action(new Action("approve_headcount", "Approve requisition", Headcount.APPROVE, true, r -> !r.is("state", "OPEN") && r.get("approvedAt") == null && headcount.controlled(r), headcount::approve))
                .action(new Action("withdraw_headcount", "Withdraw requisition", OPENING + ".edit", true, r -> !r.is("state", "OPEN") && r.get("approvedAt") != null, r -> headcount.close(r, "requisition withdrawn")))
                .action(new Action("open", "Open it", OPENING + ".edit", false, r -> !r.is("state", "OPEN"), hiring::open))
                .action(new Action("close", "Close it", OPENING + ".edit", true, r -> r.is("state", "OPEN"), hiring::close));
    }

    @Bean
    RecordType hrApplicant(Hiring hiring) {
        return new RecordType(APPLICANT, "Applicant", "Applicants", "hr.applicant", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("openingId", "Job", OPENING).asRequired(),
                Field.choice("state", "Step", "NEW", "New", "TALKS", "In talks", "OFFER", "Has an offer", "HIRED", "Hired", "REFUSED", "Not chosen").asReadOnly(), Field.of("email", "Email", Kind.EMAIL), Field.of("phone", "Phone", Kind.PHONE),
                Field.choice("source", "Came through", "PAGE", "The jobs page", "BY_HAND", "Added by hand").asReadOnly().hiddenInList(), Field.of("appliedOn", "Applied on", Kind.DATE).asReadOnly(), Field.of("letter", "Letter", Kind.LONG_TEXT).hiddenInList(),
                Field.of("refusedWhy", "Why not", Kind.LONG_TEXT).hiddenInList(), Field.of("eraseOn", "Details are erased on", Kind.DATE).hiddenInList(), Field.link("employeeId", "Employee", EMPLOYEE).asReadOnly().hiddenInList())
                .sortedBy("-appliedOn").beforeSave(hiring::check)
                .action(new Action("offer", "Make an offer", OFFER + ".create", false, r -> r.is("state", "NEW") || r.is("state", "TALKS"), hiring::startOffer))
                .action(new Action("hire", "Hire", EMPLOYEE + ".create", true, hiring::mayHire, hiring::hire))
                .action(new Action("refuse", "Not chosen", APPLICANT + ".edit", true, Hiring::going, r -> hiring.refuse(r, false)))
                .action(new Action("refuse_mail", "Not chosen, and send a polite email", APPLICANT + ".edit", true, r -> Hiring.going(r) && r.text("email") != null, r -> hiring.refuse(r, true)))
                .action(new Action("again", "Consider again", APPLICANT + ".edit", false, r -> r.is("state", "REFUSED"), hiring::again));
    }

    @Bean
    RecordType hrInterview(Hiring hiring) {
        return new RecordType(INTERVIEW, "Interview", "Interviews", "hr.interview", "name", Field.text("name", "Title").asReadOnly().searchable(), Field.link("applicantId", "Applicant", APPLICANT).asRequired(), Field.link("interviewerId", "Who talks to them", Field.MEMBER).asRequired(),
                Field.of("startsAt", "Starts", Kind.MOMENT).asRequired(), Field.of("minutes", "Minutes", Kind.WHOLE_NUMBER).startingWith("45").asRequired().hiddenInList(), Field.text("place", "Place or link").hiddenInList(), Field.of("about", "What to find out", Kind.LONG_TEXT).hiddenInList(),
                Field.of("score", "Score, 1 to 5", Kind.WHOLE_NUMBER).asReadOnly(), Field.choice("opinion", "Would hire", "YES", "Yes", "UNSURE", "Not sure", "NO", "No").asReadOnly(), Field.of("reason", "Reason", Kind.LONG_TEXT).asReadOnly().hiddenInList(),
                Field.of("answeredAt", "Answered", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-startsAt").beforeSave(hiring::checkInterview).afterSave(hiring::interviewSaved)
                .lockedWhen(r -> r.get("opinion") == null ? Optional.empty() : Optional.of("The interviewer answered already."))
                .action(new Action("invite", "Invite by email", INTERVIEW + ".edit", true, r -> r.get("opinion") == null, hiring::invite));
    }

    @Bean
    RecordType hrOffer(Hiring hiring) {
        return new RecordType(OFFER, "Job offer", "Job offers", "hr.offer", "name", Field.text("name", "Title").asReadOnly().searchable(), Field.link("applicantId", "Applicant", APPLICANT).asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "SENT", "Sent", "ACCEPTED", "Accepted", "DECLINED", "Declined", "TAKEN_BACK", "Taken back").asReadOnly(), Field.link("positionId", "Position", POSITION),
                Field.of("pay", "Pay", Kind.MONEY).asRequired(), Field.choice("payFor", "For each", "HOUR", "Hour", "DAY", "Day", "WEEK", "Week", "MONTH", "Month", "YEAR", "Year").startingWith("MONTH").asRequired(),
                Field.of("startsOn", "First working day", Kind.DATE).asRequired(), Field.of("validUntil", "Answer by", Kind.DATE).asRequired(), Field.of("terms", "What else we agree", Kind.LONG_TEXT).hiddenInList(),
                Field.of("answeredOn", "Answered on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("answerNote", "Their answer", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .sortedBy("-startsOn").beforeSave(hiring::checkOffer).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("It was sent. Take it back to make another one."))
                .beforeArchive(r -> { if (r.is("state", "SENT")) throw Problem.conflict("Take the offer back first."); })
                .printed(r -> "Job offer", r -> null, "state", "answeredOn", "answerNote")
                .action(new Action("send", "Send by email", OFFER + ".edit", true, r -> r.is("state", "DRAFT"), hiring::sendOffer))
                .action(new Action("take_back", "Take back", OFFER + ".edit", true, r -> r.is("state", "SENT"), hiring::takeBack))
                .action(new Action("accepted", "They accepted", OFFER + ".edit", true, r -> r.is("state", "SENT"), r -> hiring.answer(r, true, null, null)))
                .action(new Action("declined", "They declined", OFFER + ".edit", true, r -> r.is("state", "SENT"), r -> hiring.answer(r, false, null, null)));
    }

    @Bean
    OpenDocument openJobOffer(Hiring hiring) {
        return new OpenDocument(OFFER, r -> List.of(), List.of(new OpenDocument.Answer("accept", "Accept the offer", true, hiring::canAnswer, g -> hiring.answer(g.record(), true, g.name(), g.note())),
                new OpenDocument.Answer("decline", "Decline", false, hiring::canAnswer, g -> hiring.answer(g.record(), false, g.name(), g.note()))));
    }
}
