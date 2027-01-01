# Work together

[Contacts](#contacts) · [Documents](#documents) · [Team chat](#team-chat) · [Your team](#your-team) · [Approvals](#approvals) · [Automation](#automation) · [Connections](#connections) · [AI helper](#ai-helper) · [Your own assistant](#your-own-assistant)

## Contacts

Everybody you deal with is here once: customers, suppliers and people. Tick **Customer** or **Supplier**, or both.

- A person can work at an organisation: fill in **Works at**.
- **Days to pay** and **Credit limit** count for all their invoices and orders.
- **Block new orders** stops sales to somebody who does not pay.

## Documents

1. **Documents**, **Folders**, **New folder**. Choose who else can use it.
2. Drop files into it. You can search the words inside PDF, Word and Excel files, and in scans.
3. Upload a file again to make a new version. The old ones are kept.
4. **Share by link** gives somebody outside one file, with a password and an end date if you like.
5. **Signature requests** let people sign on the screen.

The **Wiki** is for texts you write together, such as how to open the shop. Deleted files wait in the **Recycle bin**.

## Team chat

- **New channel** for a team or a subject. It can be open to everybody or private.
- Type `@` and a name to call somebody.
- Answer in a thread, so the chat stays easy to read.
- The line under the name says who can read it. Even the owner of the company cannot open private chats of others.

## Your team

1. **Settings**, **Members**, **Invite someone**. Type the email and choose a role.
2. They open the link in the email and choose a password.
3. Somebody leaves? Choose **Access** beside their name. What they did stays.

| Role | For |
|---|---|
| Owner | everything. Give it to few people |
| Manager | runs the daily work, without wages and most settings |
| Staff | works with records |
| Auditor | sees the books and what they come from, and changes nothing |

Change these or add your own under **Roles**. Test a new role with a second login before you give it to people.

## Approvals

**Organisation**, **Approval rules**, add one. For example: purchase orders above 1,000 need the manager. The person who has to answer sees it on their home page.

## Automation

**Settings**, **Automation**, **Add rule**. A rule has three parts:

1. **When:** a record is added or changed, or each morning
2. **If:** conditions, such as total is above 50,000
3. **Then:** give a task, tell somebody, send an email or fill in a field

**Try it** shows what the rule would do. Nothing happens until you choose **Save rule**.

## Connections

**Settings**, **Connections** links outside services. You can connect **Stripe** or **SSLCommerz** for payments, **Twilio** or your local SMS service for text messages, **EasyPost** for courier labels, **eBay** for [marketplace orders](../modules/05-sales.md#selling-on-ebay), **Stripe Terminal** for a [card reader at the till](../modules/11-point-of-sale.md#a-card-reader-beside-the-till), and **WhatsApp** for the help desk. Each needs your own account there. The sample company has practice services, so you can try the steps without an account. Email works with any mail service.

## AI helper

Optional, and off until you connect it. You need your own key from the AI service, and you pay that service. Connect it under **Connections** and set the most it may cost in a month.

Then ask from the button at the top right, such as "which invoices are late?". It sees only what you may see, never wages, and changes nothing until you choose **Accept**.

It also builds reports: ask for "a report of sales for each customer this year", read what it will show, and choose **Keep this report**. You find it under **Reports** and can change it like one you made yourself.

It has not been tested with a real key yet.

## Your own assistant

Do you already talk to Claude, ChatGPT or another AI assistant? Let it look things up in Modulyard. Ask "Which invoices are late?" or "Make a quote for Anna for two chairs". You need no extra key, and it costs nothing in Modulyard.

1. Open **Settings**, **Your assistants** and copy the address. It ends with `/mcp`.
2. In the assistant, add a custom connector (some call it an MCP server) with this address.
3. It opens Modulyard. Read who asks, and press **Allow**.

What to know:

- It sees what you may see, without wages, papers of staff, job applications and other private details. What it reads goes to the company that makes the assistant.
- It changes nothing by itself. It prepares a change and gives you a link. There you see each field before and after, and press **Accept** or **Refuse**. If somebody changed the record meanwhile, nothing happens.
- **Your assistants** shows what is connected and when it was last used. **Disconnect** stops it at once. It also stops when you leave the company or lose the right.
- An owner can do this straight away. Others need a role with "Connect an own AI assistant".

An assistant on the web, such as claude.ai, can only reach an app [on a server](../guide/9-on-a-server.md) with https. One that runs on your computer also reaches an app there. In Claude Code:

```
claude mcp add --transport http modulyard http://localhost:8088/mcp
```

Then type `/mcp` in Claude Code, choose `modulyard` and sign in.

Back to [New here?](README.md)
