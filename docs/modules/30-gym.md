# 30 Gym

Front desk, members, training plans, workouts, progress, lockers, challenges and trial visits, with a training page for every member. For gyms, studios, personal trainers and sports clubs. Memberships and their payments come from [Subscriptions](14-subscriptions.md), classes from [Bookings](10-bookings.md).

**Used by:** the front desk, trainers, the manager, accountants and members. **Needs:** 01, 02, 10, 14.

## What it does

- [x] Front desk: scan a card or type a name, and see at once whether somebody may come in
- [x] Warnings at the desk: no membership, paused, a late payment, health questions missing, a doctor must agree, locker over, birthday
- [x] Who is here now, how full it is, the classes of today, and how busy a day like this usually is
- [x] Visits come from the desk, from doors that read cards, and from classes. A day counts once
- [x] Members with number, photo, trainer, goal of their training, injuries and whom to call in an emergency
- [x] Health questions with a signature, in the gym or on the phone; some answers need the word of a doctor first
- [x] A library of exercises with text, photo, video, common mistakes, and what to do when the machine is taken
- [x] Training programmes with days, sets, repetitions, rest and steps; one press gives a member their own copy
- [x] The next training day is known, with the weights of last time and a suggestion for today
- [x] Workouts set by set, with a clock for the rest. A closed page loses nothing
- [x] New bests are found by themselves, and charts show every exercise, weight, body fat and waist
- [x] Goals that are looked at again after each workout, measurement and visit
- [x] Members write to their trainer with a workout, and the trainer answers
- [x] Who may leave: members who never came, stay away, or come half as often as before, with a list of talks
- [x] Trial visits, from the public page or by hand, and one press makes a member
- [x] A map of lockers, rent by the month on the bill of the member, keys, and lockers to empty
- [x] Challenges: days, workouts, weight, kilometres or minutes, with a table of who is ahead
- [x] A page for each member without a password: training, progress, challenges, booked classes, membership and bill
- [x] A page for everybody: how full it is, classes today, and a form for a trial visit
- [x] Emails to members we miss and for birthdays, if you turn them on
- [x] Begin with 30 exercises, 8 health questions and 2 programmes that are ready
- [x] Reports: visits by weekday and hour, members by plan, who may leave, who left, trainers, trial visits, machines, lockers

## Must always be true

- Somebody who should not come in is only let in with a reason, and the reason is kept.
- After an answer that needs a doctor, the member cannot say on their own page that everything is fine.
- A member follows one plan at a time, and a locker belongs to one member at a time.
- The rent of a locker goes on the bill once for each month.
- Nobody outside the gym sees who is there. In challenges, a name is shown to others only when the member agreed.
- Trainers write for the members they look after, unless they have the right for every member.

## Start in ten minutes

1. **Gym settings**: how many people fit in, your units, and **Add them** for the usual exercises, questions and programmes.
2. **Subscriptions**, **Plans**: your memberships and what they cost.
3. **Bookings**, **Services**: a service of the kind Class for each class, then plan its dates.
4. **Members**: choose the contact. A running membership of this contact is found by itself. With an import you add many at once.
5. **Lockers**, if you have them, with the rent for each month.
6. On a member, press **Training page** or **Send the training page**.

The desk works on **Front desk**. Trainers start at **My members**.

## How it works

- **Suggestions.** When every set of the last time reached the highest number of the plan, such as 12 of "8-12", the next weight is one step higher. Otherwise it stays. The trainer writes the step in the plan.
- **What somebody could lift once** is estimated with the formula of Epley from sets of up to 12 repetitions. It helps to compare, and it is not a reason to try that weight.
- **Weeks in a row** counts weeks from Monday with at least one visit.
- **Who may leave** is counted, not guessed: no visit in the days you set, or half as many visits in four weeks as in the four before. Write down a talk with a day to ask again, and the member is off the list until then.
- **The bill of a member** is for lockers and other things you add. The membership makes its own invoices.
- **When a member leaves**, the plan is finished and the locker is free. Cancel the membership on its subscription.
- **The training page.** The address is secret and works without a password. When it gets into wrong hands, make a new one.

Limits: Modulyard does not open a turnstile by itself. A door asks Modulyard through the API whether a card is good; see [Subscriptions](14-subscriptions.md) and [Extending Modulyard](../guide/3-extend.md). It does not read watches or machines; a connection for that is your own work. The health questions are general ones and no medical advice, so check them against the rules of your country. Emails need your own mail account, and paying online needs your own account at a payment provider.

## Main records

Member, Trial visit, Talk with a member, Training plan, Workout, Measurement, Goal, Answers about health, Challenge, Rent of a locker, Locker, Training programme, Exercise, Health question.
