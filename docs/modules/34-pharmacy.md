# 34 Pharmacy

Prescriptions with safety checks, labels, batches, the book of controlled medicines, claims to insurers, fridges, reminders and a page for each patient. For pharmacies and for shops that hand out medicines.

**Used by:** pharmacists, their assistants, accountants and patients. **Needs:** 01, 02. Works with stock (03), purchasing (04), the [point of sale](11-point-of-sale.md) and the [website](19-website-store.md).

**Read this first.** The app knows nothing about medicines by itself. Its checks compare a prescription only with what your pharmacist wrote down. They help a pharmacist, and never take the place of one. Which records a pharmacy has to keep differs in each country, so ask your authority before you use this instead of a book on paper.

## What it does

- [x] Medicines on top of the items in your catalogue: who may get them, what works in them, warnings for the label, where they lie
- [x] Patients with their day of birth, allergies, other medicines and insurer
- [x] Prescriptions with a dose, days and how often again, with a photo of the paper
- [x] A counter that shows what is made ready, what lies ready, who asked something and who runs out soon
- [x] Checks for allergies and their families, medicines that do not go together, the same substance twice, age, and too early for more
- [x] The pharmacist answers each finding, and the answer stays with the prescription
- [x] The same medicine of another maker, when substances, amounts and form match and the doctor did not forbid it
- [x] Batches and expiry dates. Those that expire first go first, and expired or held batches are refused
- [x] Labels of 80 by 50 mm with the dose in large letters
- [x] A second person checks, when you want that
- [x] Who collected it, what they showed, that it was explained, and a signature
- [x] The book of controlled medicines: every delivery, every pill handed out and every count is a line that nobody can change
- [x] Insurers with the part that the patient pays, rules for single medicines, claims with an invoice, and what they refused
- [x] Fridges with their limits. A temperature outside them needs a word about what you did
- [x] Patients hear that their medicine lies ready, and are reminded before it is used up. No message names a medicine
- [x] A page for each patient to see what lies ready, ask for more and ask a question, behind their day of birth
- [x] The till and the online store refuse what needs a prescription, or more than you allow at once
- [x] What lies ready can be paid at the till together with other things
- [x] Reports: medicines, insurers, findings, the book, temperatures

## Must always be true

- Nothing leaves the shelf for a patient before somebody with the right to check said that it is right.
- A finding without an answer stops the check.
- No more is handed out than the doctor wrote, neither at once nor in total.
- For one prescription, one thing is made ready at a time.
- Lines in the book of controlled medicines are added, and never changed or removed.
- Controlled medicines are handed out only by a person with the right to check, and only with what the collector showed.
- What was handed out is on one claim at most.
- Allergies, illnesses and other medicines are shown only to people with the right to see them.
- The page of a patient shows nothing before the day of birth is right.

## Start in ten minutes

1. **Substances**: press **Add them** in **Pharmacy settings** for twenty common names, and add your own.
2. **Not together**: your pharmacist writes down which substances do not go together, from a source you trust.
3. **Medicines**: choose the item, who may get it, and what works in it. Without that, the checks cannot compare it, and say so.
4. **Patients**: a person with the day of birth. Ask about allergies and write the answer down, also when there are none.
5. **Prescriptions**: write one down and press **Make it ready**. At the counter, answer what the checks found, print the labels, and press **Everything is right**.
6. When the patient comes, press **Hand it out**.

## How it works

- **The shelf.** Goods leave the stock when the pharmacist says that everything is right, and come back when you open it again or cancel it.
- **The book** counts a controlled medicine when it is handed over, not when it is put aside. So the page compares the book with the shelf and with what lies ready.
- **What insurers pay** is their part of the medicines. The patient pays the rest and your fee. A fixed amount for the patient counts once each time.
- **Allergies in a family.** When a substance has a family, an allergy to one member is reported for all of them.
- **Used up around** is the day it was handed out and the days you wrote on the line. Without days there is no reminder.
- **A prescription that was used** stays as the doctor wrote it. For a change, cancel it and write down a new one.
- **At the till without a connection**, a medicine that needs a prescription cannot be stopped. The sale is marked for somebody to look at.

Limits: there is no list of medicines or interactions in the app, no connection to electronic prescriptions of a country, and claims go out as an invoice, not in the file format of an insurer. A developer can add these, see [connections](21-connections.md).

## Main records

Prescription, Medicines to hand out, Patient, Question of a patient, Claim, Medicine, Substance, Not together, Doctor, Insurer, Fridge.
