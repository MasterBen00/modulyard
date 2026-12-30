# 25 Learning

Train staff and customers, or sell courses.

**Used by:** trainers, employees, students. **Needs:** 01.

## V1

- [x] Courses with sections, text, video, files and links
- [x] Order, required lessons and prerequisites
- [x] Quizzes with question banks, time limits and attempts
- [x] Assignments, marking and feedback
- [x] Enrol by person, department, role or self-registration
- [x] Due dates and reminders
- [x] Progress and resume
- [x] Classroom and live online sessions, with attendance
- [x] Certificates with check code and expiry
- [x] Reports: progress, scores, overdue and course feedback

## Full

- [x] Learning paths by position, role or department
- [x] Courses for a skill gap: what a position needs and a person misses, and a finished course writes the skill into HR
- [x] Automatic enrolment on joining, promotion or certificate expiry
- [x] Paid courses, bundles, coupons and memberships: courses are sold as an item, so invoices, the store, tills, discount codes and subscriptions all work
- [x] Classes with timetable, breaks and trainer, for coaching centres: planning puts each session lesson on the next day of the timetable, gives everybody a place, and never books a trainer twice
- [x] Questions under each lesson, when the course allows it: learners answer each other, and the trainer has a list of what is still open
- [x] Practical checks signed by a supervisor
- [x] SCORM and xAPI course import: SCORM 1.2, SCORM 2004 without its rules between parts, and xAPI packages
- [x] Offline lessons on phones: words and pictures of the pages stay on the phone, and what was read is sent later
- [x] Captions, transcripts and full keyboard use: add a .vtt or .srt file to a video, correct the words, and learners read along or jump to a line
- [x] Surveys at the end and some weeks later: choose the weeks on the course
- [x] Question drafts from course text, reviewed by the trainer: needs the company's own AI connection, and only ticked questions are added
- [x] Manager progress view, with permission: the people of the own department, without scores
- [x] Points and badges, optional

### How learning paths work

A path is a list of courses in order. Write a course rule and choose the path in place of one course. Each person gets the first course, and the next one on the morning after they finished it. A course that is not open yet holds people there. The report **Learning paths** shows how far each person is.

## Must always be true

- A finished attempt keeps the questions and marks used at that time.
- Correct answers are never sent to the browser before submission.
- A certificate is issued only when every rule is met.
- Changing a course does not remove past completion.

## Explain it

"Not complete" lists the exact lesson, score or session still needed.

## Main records

Course, Course version, Lesson, Question, Quiz attempt, Assignment, Enrolment, Session, Learning path, Certificate.

## How V1 works

- **Versions.** Publishing a course keeps its lessons as a new version. Someone who finished an earlier version stays finished.
- **Quizzes.** An attempt gets a copy of its questions and rules when it starts. The time is counted on the server, and the right answers are sent only after handing in, if the course allows it.
- **Learners.** People who sign in learn at `/learning/my`. Others get a private link by email. A person who registers on the public page confirms their email address first, and the page never tells whether someone already learns here.
- **Still needed.** Progress names each lesson, score or session that is missing. A certificate is made only when nothing is left.
- **Certificates.** Each has a code of 16 characters. The check page tells whether it is valid, ended or taken back.

Limits: a video can have 1 GB, a course file 100 MB and work handed in 50 MB. Videos are played as uploaded, so use a format every browser knows, such as MP4. An online session is a link to a meeting service of your choice.

## Course packages from other tools

Add a lesson of the kind "Course package" and choose the zip file. The lesson is done when the course says that it is completed or passed, and the learner goes on where they stopped.

Such a course is a program that somebody else wrote, so it never gets the rights of this app. Locally it runs under `127.0.0.1` while the app runs under `localhost`. On a server, give it a host name of its own that leads to the same place, in `LEARNING_PLAY_URL`, and never sign in there. Without that setting the browser seals the package off completely. Then courses that build their page out of several frames may not work.

- A course decides itself what it reports, and a clever learner can fake that. Use our own quizzes where it matters.
- The best score is shown to the learner. It does not count in the quiz score of the course.
- The rules of SCORM 2004 about the order of parts are not used. "In order" of the course is.

## Selling courses

Make an item, then a "Course for sale" with that item and one or more courses. Leave the days empty for access that never ends.

- **Paid means given.** When an invoice or till receipt with the item is paid in full, a person who bought one place gets an email and can start. Somebody who bought several places, or an organisation, gets a page to say who takes them.
- **Undone means ended.** When the payment is undone or the invoice is credited, access stops by itself. Finished courses and their certificates stay.
- **Memberships.** Give the days, such as 31, and sell the item as a subscription. Each paid invoice adds its days to the end. A course that is added to the offer reaches everybody with time left on the next morning.
- **Coupons** are the discount codes of the store and the till.

A buyer without an email address gets nothing at once: the owner of the offer is told.

## Course rules

A rule gives a course to everybody, a role, a department or a position. It is looked at every morning, so new people and people with a new role get the course by themselves. It starts a new round before a certificate ends. Somebody whose course was stopped by a person is left alone.
## Mandatory learning

A Trainer can publish a mandatory learning requirement from a published course. Choose a staff role, a deadline and, if needed, a number of days from completion to renewal. Each issue fixes the current audience and the published course version. Publish another issue to assign an updated version or to ask staff to repeat a course. Staff added to the role later can take the requirement on a new issue.

The course panel shows who still needs to finish, who finished and who has an approved exemption. An exemption records its reason, approver and date. Earlier issues keep their evidence when the course is republished. Learners can see their deadlines and renewal dates in **My learning**.
