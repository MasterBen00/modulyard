# 16 Documents and signing

Keep company documents organised, approved, signed and easy to find.

**Used by:** every team. **Needs:** 00.

## V1

- [x] Folders, tags, document types and custom details
- [x] Drag-and-drop and bulk upload
- [x] Preview for PDF, images, text and office files
- [x] Versions, comments, compare notes and restore
- [x] Access by person, role and folder
- [x] Links to any business record
- [x] Shared links with expiry, password and access log
- [x] Search by name, tag and text inside files
- [x] Templates filled with business data, and PDF output
- [x] Review and approval
- [x] Expiry dates and reminders
- [x] Recycle bin with recovery

## How V1 works

1. Make a folder under Documents, Folders, and choose who else can use it. Drop files into it, or press Upload files.
2. A new top folder is open only to its owner and the owners of the company until a rule says more. Rules are for a person, a role or everyone, and allow opening, changing or managing. They count for everything below, unless a folder uses only its own rules.
3. A rule never gives more than the person's role allows. The database applies the rules, so lists, search, downloads, exports and the API all follow them.
4. A document page shows the file, its versions, who can open it and why, the records it belongs to, and its shared links.
5. A shared link stops at its end date, when it is stopped, when the document is archived, and when whoever made it can no longer open or share the document.
6. Send for review asks the people in the approval rules. Without a rule, anybody else who may approve documents and can open this one decides.
7. Text is read from txt, md, csv, html, pdf, docx, xlsx and pptx files. Older office files are kept, but have no preview and no text search. The words in PNG, JPEG and GIF pictures and in scanned PDF pages are recognised by Tesseract, which runs inside the app. English is built in; set `TEXT_LANGUAGES` in `.env`, such as `deu fra ben`, for more. Files from before are read a few each morning.
8. Archived documents wait in the recycle bin until they are restored or deleted for good.

## Full

- [x] Signing by several people, in order or together. Each has an own address, and signs one version with its fingerprint
- [x] Signing reminders after 3 and 6 days, and the reason when somebody declines
- [x] Signing fields on the pages, and a code told by phone as a check of who signs
- [x] Final PDF with the signatures and their history, and a public page that shows whether a copy was changed
- [x] Text recognition for scans, on your own server: pictures and pages without text, up to 100 pages of a file
- [x] Suggested type and details, confirmed by a person: needs the company's own AI connection
- [x] Contract list: parties, dates, value, duties and renewal
- [x] Clause library and marked changes: write a clause once, put it in any template as `{{clause.short_name}}`; two versions of a file can be compared
- [x] Policies that staff must read and confirm
- [x] Retention times and legal hold
- [x] Company wiki with page tree and owners
- [x] Email-to-folder and scanner folder: each folder can have an address of its own, and `node cli/scan-folder.mjs` watches the folder a scanner saves to
- [x] Watermark and download limits on shared links
- [x] Black out parts of a page: a copy of pictures only, so the covered text is really gone
- [x] File request links for people outside

## How the wiki works

- Pages stand in a tree under **Documents, Wiki**. Each page has an owner. Everybody in the company reads them, and the usual Staff role changes only its own.
- The text has simple marks: `#` for a heading, `-` for a list, `*bold*`, `_italic_`. It never becomes HTML.
- Choose after how many months a page is **checked again**. When the day comes it stands on the morning list, until the owner changes it or says it is still right.
- **Write a wiki page** on any record, such as a project or a customer, makes a page about it. The page is for everybody who may read the wiki, also when they cannot open the record, and the app says so.
- Every earlier text is in the history of the page.

## Must always be true

- A signed file cannot change without the change being detected.
- Links stop working at expiry or when access is removed.
- Search never shows text from a file the user cannot open.
- A document on legal hold cannot be deleted.

The legal effect of electronic signatures differs by country and document type. That needs legal advice before real use.

## Explain it

A document shows who can open it and which rule gave them access.

## Main records

Document, Version, Folder, Access rule, Shared link, Template, Signing request, Signer, Signing event, Retention rule, Wiki page.

## Asking for files

A folder can have links by which somebody without an account sends files. They see the name of the company and what was asked, and nothing of the folder. The files are added as the person who asked, so the link stops working when that person loses the right to add files there. The link ends on its day, or when enough files have come. The app checks the kind of each file, but it has no virus scanner.

## How long documents are kept

A document type can say for how many months its documents are kept. The time counts from the day a document was added, or from the day it expires when that is later. Until then nobody can delete one for good, also not from the recycle bin. After that they stay, the owner is asked, or they move to the recycle bin by themselves. Nothing is ever deleted for good by itself.

A hold, for example during a court case, stops a document from being moved to the bin or deleted, whatever its type says. The app does not know which law asks for which time, so check that first.
