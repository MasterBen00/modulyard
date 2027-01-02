# The phone app

A Flutter app for Android and iPhone, for the work people do away from a desk:

| Part | What it does | Without a connection |
|---|---|---|
| Work | Every list of every module this person may see: search, steps, records with their buttons, comments, new ones and changes. Help desk tickets show the conversation and can be answered | No |
| Approvals | Shows everything that waits for this person, with the whole record, and says yes or no | No |
| Time | Arriving, leaving, the last 7 days and the leave that is left | No, as the time is that of the server |
| Counting | Stock counts, shelf by shelf, with the camera, a hand scanner or by typing | Yes, after a count was opened once |
| Deliveries | The route of a driver: arriving, cash, photo, signature, code, parcels, failed stops | Yes, after the route was loaded once |

People see only the parts that their company uses and that their roles allow. **Work** is made from what the server says about its records, so a module you add or build yourself shows up there without a change to this app. Reports, settings and special pages are in the web app, which also works on a phone.

## Run it

You need [Flutter](https://docs.flutter.dev/get-started/install), and the app itself running (`node dev.mjs full`).

```
node dev.mjs phone
```

Then enter the address of the server in the app:

- Android emulator: `10.0.2.2:8088`
- iPhone simulator: `localhost:8088`
- Android phone on a cable: run `adb reverse tcp:8088 tcp:8088` once, then use `localhost:8088`
- A real server: its address, always with https. Without https the app accepts only addresses inside the own network.

## Test it

```
flutter analyze
flutter test
```

`node dev.mjs test` runs both too when Flutter is installed.

## How it works

- **Same rights as in the browser.** It uses the ordinary sign-in, with the second step, and the same addresses of the server. The phone shows up as "Phone app" under Account, Devices, and can be signed out there.
- **What is on the phone.** The session is in the safe storage of the phone. Passwords are never kept. The route and the counts are files that only this app can read, are left out of phone backups, and are deleted when the person signs out. Work that was not sent yet stays, and goes out when the same person signs in again.
- **Nothing is lost and nothing happens twice.** Every step of a driver is written to the phone before anything else, has its own key and the time it really happened, and is sent in order. What the office refuses is shown until the driver decides.
- **Two people can count the same list.** Different lines are put together. When both counted the same line, the app asks whose number is right.
- **Sending** happens when the app is open: at once, every 45 seconds, and when someone comes back to it. It does not send while it is closed.
- **The place of a driver** is watched only while a route runs, only when the driver switched it on, and only while the app is open.

| Folder | What is in it |
|---|---|
| `lib/core` | The connection, sign-in, storage on the phone, numbers and dates, shared screens, camera |
| `lib/records` | The Work part: lists, records, forms and tickets, for any kind of record |
| `lib/approvals`, `lib/attendance`, `lib/stock`, `lib/delivery` | One folder for each part |
| `test` | Tests with a small made-up server (`fake.dart`) |

To add a part, make a folder with a page and add one line to the `tabs` in `lib/home.dart`, with the module and the right it needs.

## Before you give it to people

**Android.** You need Flutter and Java. Make the key that signs your app, once, and then build the app:

```
node dev.mjs phone-key
node dev.mjs phone-build
```

The file is in `mobile/build/`. Send it to a phone and open it there. Android asks once whether it may install apps from that place.

Keep a copy of the folder `modulyard-keys`, which is in your home folder. Android installs a new version over the old one only when the same key signed both. Keep the key secret: who has it can make an app that replaces yours.

`node dev.mjs phone-key --github` also stores the key in the secrets of your GitHub repository, for a workflow that builds the app there. For the Play Store you need a developer account with Google, and `flutter build appbundle`. That has not been tried yet.

**Other things**

- iPhone: this needs a Mac with Xcode and an Apple developer account. The iPhone app has not been built or tried yet.
- Push messages are not part of the app yet. They need an account with Google and Apple.
