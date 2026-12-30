# 24 Team chat

Talk about work beside the work itself.

**Used by:** every employee. **Needs:** 00.

## V1

- [x] Direct, group and channel messages
- [x] Public, private and announcement channels
- [x] Threads, mentions, reactions, edit and delete
- [x] Files, images and voice notes
- [x] Live updates, unread marks and typing status
- [x] Chat linked to any order, task, ticket or other record
- [x] Record cards that respect the viewer's permissions
- [x] Turn a message into a task, ticket or note
- [x] Search in chats the person can open
- [x] Notification choices, mute and quiet hours
- [x] Saved and pinned messages

## Full

- [x] Voice and video calls with screen sharing, for up to 6 people
- [x] Guests with limited access and an end date
- [x] Approve requests from a chat card
- [x] Polls, checklists and scheduled messages
- [x] Bots and commands for custom modules
- [x] Message retention and legal export with strict control
- [x] Catch-up summary with links to source messages
- [x] Urgent messages that need confirmation, as company news
- [x] Company news feed and staff directory
- [x] Message translation through the company's own AI service
- [x] Messages on the phone while the app is closed, through the browser or the app on the home screen

## Must always be true

- Joining a chat never gives access to a linked record.
- A removed person loses access at once, on every device.
- Messages appear once and in the same order for everyone.
- Administrators cannot silently read private chats; any legal access is logged.

## Explain it

Each channel shows who can read it and why they have access.

## Main records

Channel, Channel member, Message, Thread, Reaction, Read marker, Record link, Call, Bot, Retention rule.

## How V1 works

**Who reads what.** Every chat table has a database rule on top of the company rule: a chat is shown only to somebody who may use team chat, and a private channel, group or direct chat only to the people in it. Owners of the company get the same answer as everybody else. So lists, search, reports, exports and API keys cannot show a private chat even by mistake. Chats and messages are not record types, so none of the general screens know them. An API key reads no chat at all.

**Explain it.** The line under the name of a chat says who can read it. It opens a list of these people, each with the reason: started it, added by whom and when, joined, or the channel is public.

**Order.** A message gets the next number of its chat while the chat is locked. The browser gives each message an id of its own, so sending again after a lost answer finds the message instead of adding it twice. Every edit, reaction or deletion raises a second number. After any break the browser asks for everything after the last number it knows.

**Live updates.** Each browser keeps one connection open (Server-Sent Events), shared by its tabs. Servers tell each other over PostgreSQL that a chat changed, with ids only. Each server uses one database connection for that, not one for each person. Access is checked again for every update, and when somebody is removed or suspended their open pages end at once. After a lost connection every open chat asks for what it missed, and a message that could not be sent stays with **Try again**, which never sends it twice. A sign-out elsewhere or a changed role is noticed within 15 seconds on an open page; a new request is refused at once.

**Records.** A message or channel keeps only the id of a record. Each reader's own rights decide whether they see its card or "You cannot open this". Turning a message into a task, ticket or note makes a copy, and the dialog says who can read it. A task without a record gets a small note of its own, owned by whoever does the task. Tickets appear only with the Helpdesk module.

**Alerts.** Somebody who reads a message within five seconds gets no alert. After that there is one alert per chat or thread until they have read it, or a second one when they are mentioned. Alerts and their emails say who wrote, never what, and do not name private channels. Quiet hours move alerts to their end, by the person's own clock.

### Limits

- Messages are not encrypted against whoever runs the server and its database. Inside the app, the only way to read chats somebody is not in is a request to read chats, described below.
- Somebody added to a private channel or group can read its earlier messages. The dialog says so.
- A public channel stays public and a private one private. Start a new channel to change that.
- Editing keeps no older versions. Deleting removes the text and files for good, except in backups.
- Alerts show in the app and by email. While the app is closed they show on devices where somebody [switched them on](00-platform.md#notifications-while-the-app-is-closed).
- Voice notes are at most 5 minutes, files at most 25 MB and 10 for each message. A voice note recorded in one browser may not play in a very old one.
- A thread shows its newest 500 answers. A search shows the newest 60 messages and the newest 60 files.
- Messages that were not sent stay only until the page is closed or loaded again.

## Keeping messages and legal requests

**How long chats stay.** Set a number of days for all chats, or for one kind of chat. Each morning older messages lose their text and files for good. When two rules fit, the shorter one counts. Pinned messages go too. Without a rule, everything stays.

**A hold** keeps everything in the chats of one person, whatever the rules say, for example during a court case. It ends on its last day, or when it is archived.

**Request to read chats.** Somebody with this right says whose chats, which days and why. A second person with the right has to agree, and that is never the one whose chats these are. Then only the one who asked can download them, for seven days. Every step and every download stays in the history. The file holds the messages of the chats this person was in, from the time they were in them. Nobody has these rights but the owner, until you give them to somebody. Check the law of your country first: in many places staff have to know that this is possible.

## Votes, lists and later messages

A vote or a list belongs to a message, so it is read by whoever reads the chat. In a list, one tick counts for everybody. A message for later is sent as the person who wrote it, with the rights they have at that time. If they may not write there any more, it stays in their list with the reason.

## Company news and colleagues

Whoever may write news makes a post and publishes it. Everybody who may use team chat gets a notice and reads it on the page News. A post can ask everybody to confirm that they read it. The writer then sees who still has to. A published post cannot be changed, because people confirmed those words: take it down and write a new one.

The page Colleagues lists everybody with a login. With the HR module it also shows their job, team, branch, work phone and work email, never anything private.

## Bots, commands, catching up and guests

**Bots.** The manager of a channel adds a bot under "About this channel" and gets a secret address, shown once. Another program sends `{"text": "Build 12 is done"}` there with a POST request. A bot can only write in that one channel. It reads nothing, and nobody can change what it said.

**Commands.** Typing a slash offers questions the app can answer: `/find` in all lists, `/stock` for an item, `/away` for colleagues. The answer uses the rights of who asks, and only they see it until they put it in a message. A custom module adds its own with one bean:

```java
@Bean
ChatCommand salesToday(Sales sales) {
    return new ChatCommand("sold", "", "What was sold today", "sales.order.view", text -> ChatCommand.Answer.of("Sold today: " + sales.today()));
}
```

The names of commands and of beans must be different from all others.

**Catch up** shows, for each chat with something new, the messages that most likely matter: those that mention the reader first, then those with answers, reactions, a vote, a question or a file. Each one leads to the message itself. No text is rewritten and nothing is sent to an AI service.

**Guests** come from outside the company. A manager of a private channel, with the right to invite guests, enters an email and a last day. The guest gets the role "Chat guest", which holds nothing but the chat, and the database shows them only the chats they were added to. They see no company news, no list of colleagues, no public channels and no commands. After the last day they see nothing, and the next morning their way into the company is closed too.

## Calls

The phone button in a chat starts a call. In a chat of two or a small group it rings for the others; in a channel the button shows who is in it. Sound and pictures go straight from browser to browser, encrypted by them. The app only says who is there, keeps nothing of a call but its start and end, and writes "Started a call" into the chat.

- Everybody sends to everybody, so a call is for at most 6 people.
- Within one network it works as it is. Between networks browsers need a STUN and a TURN server. Run one of your own, such as coturn, and set `CALL_FINDERS` (such as `stun:turn.example.com:3478`), `CALL_RELAYS` (such as `turn:turn.example.com:3478,turns:turn.example.com:5349`) and `CALL_RELAY_SECRET` (the `static-auth-secret` of coturn).
- Browsers allow a microphone only on https, or on your own computer.
- Not there: recording, calls in the phone app, calls with people outside the chat.

## Translation

When the company has an AI service connected, "Translate" in the menu of a message shows it in the language of the reader's browser. The text of that message goes to the AI service. Only the reader sees the translation, and it is not kept.
