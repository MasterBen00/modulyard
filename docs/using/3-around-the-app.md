# Find your way around

## The screen

![The home page: the menu on the left, tasks and what needs attention in the middle](images/home.webp)

| Where | What |
|---|---|
| Top left | the company you are in. Click it to change, or to make a new one |
| Quick search, or Ctrl and K | finds any record or page. The fastest way to get anywhere |
| Menu on the left | your modules. Click one to open its pages |
| Bottom left | you: your account, light or dark look, and sign out |
| Bell, top right | messages for you |

The menu shows only what your role may see. If a page is missing, ask the owner of the company.

## Lists

Every kind of thing, such as customers, items or invoices, has a list. All lists work the same.

| To | Do this |
|---|---|
| add one | the **Add** button at the top right |
| find one | type in the search box of the list |
| see only some | **Add filter**, such as State is Open |
| see it as a board or a calendar | the box **List** next to the filters |
| keep a filter for next time | **Save this view**, the button beside **Saved views** |
| change many at once | tick them, then **Change a field** |
| get it in Excel | the three dots, **Export to Excel** |

![A list of sales orders](images/list.webp)

A long form starts with the fields that matter. **Show more fields** opens the rest, and the app remembers that on this device. **Save** follows you while you scroll.

## One record

Buttons at the top do the next step, such as **Post** or **Confirm order**. At the bottom are these tabs:

- **Comments:** talk about it with colleagues
- **Tasks:** give somebody something to do. It appears on their home page
- **Files:** drop in a photo or a PDF
- **Linked:** the documents that belong to it
- **History:** who changed what, and when

Fields marked "required" must be filled in before you can save.

**Archive** puts a record away. It is not deleted, and it can come back.

## Bring in your data

Open **Settings**, **Move in**. Start with contacts, items and prices, and goods in stock. There are also steps for opening balances, employees, fixed assets and open deals. Use a `.csv` or `.xlsx` file with headings in the first row.

For one list only:

1. Open the list, such as Contacts. In the three dots choose **Import a file**.
2. Choose **Empty file with headings** to get a file with the right columns. Fill it in with your spreadsheet program.
3. Choose your file and check which column goes where.
4. Choose **Check first** to try every row without saving. When it finishes, you can download the rows to fix with the reason for each.
5. Choose **Import the right rows** to bring in the rows that passed. You can also choose **Import** after matching the columns and skip the check.
6. To take back records the import added, choose **Undo this import** on the result page. Records changed since then are kept.

A row may name a record from a row above it, such as the company a person works for.

In **Accounting settings**, under **Opening balances**, choose the date and add your trial balance. Use Account code or Account name, with Debit and Credit or one signed Amount. A positive amount is a debit.

Unpaid invoices and bills can be in one file or separate files. Use Contact, Number, Date, Due date and the Amount still unpaid in the company currency. For one file, add a Type column with Invoice or Bill. If the trial balance has customer and supplier totals, the unpaid documents replace those totals and must add up to the same amounts. Choose **Preview files**, review the lines and fix anything missing. Save when the preview is right.

Set up asset categories before you bring fixed assets in. Use Cost, Start date and Accumulated depreciation for the opening value. In the trial balance file, put those assets' value after depreciation on the Opening balances account. Do the same for the value of goods you brought in through Stock. The stock and asset imports record these values in their own accounts.

## Take something back

**Settings**, **Undo** lists what was done in the last two weeks. For each one it says what taking it back will do. Nothing is erased: a correction is added.

**Settings**, **Health check** looks for mistakes in your records, such as things entered twice.

## Make it fit your work

No programming is needed for these, all under **Settings**:

- **Custom fields:** add your own field to any form, such as "Shop size"
- **Form layout:** hide or move fields
- **Your own records:** a new kind of list, such as "Keys"
- **Automation:** rules that do small jobs, see [Work together](9-work-together.md#automation)

## On a phone

The app works in the browser of a phone, but only if the phone can reach it. That needs [a server](../guide/9-on-a-server.md).

There is also an **Android app**, for approvals, working time, stock counts, deliveries and your records. Counts and deliveries go on without internet.

1. On the phone, open the [newest release](https://github.com/MasterBen00/modulyard/releases/latest) and download `modulyard.apk` under **Assets**. Releases up to 0.3.5 do not have it.
2. Open the file. Android asks whether your browser may install apps. Allow it.
3. Enter the address of your server, and sign in as in the browser.

It does not update itself. Install a newer file over it, and nothing is lost. To give people the app under your own name, see [its guide](../../mobile/README.md#before-you-give-it-to-people). There is no iPhone app to download. On an iPhone, use the browser.

Next: the guide for [your module](README.md#how-to-do-the-everyday-jobs)
