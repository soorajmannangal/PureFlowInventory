# PureFlow

Android app for a water-purifier service business: sale inquiries, service requests, invoices, spare-part stock and service reminders. It replaces the Windows program, which is kept on the `legacy-windows` branch.

There is no server. The app reads and writes a **private** GitHub repository, one JSON file per record and one commit per save.

- `core/` business rules, roles and GitHub sync. Plain Kotlin, no Android.
- `app/` the screens (Jetpack Compose).
- `tools/admin.py` creates the first owner, and can do the same to users as the app when no owner can sign in.
- `tools/release.sh` builds the signed APK and publishes it to the `releases` branch, where the app finds updates.

## How saving works

Every save is an operation in `core/.../Ops.kt` that checks its rules against the newest data and returns the files to write. GitHub accepts the commit only if nobody saved in between; otherwise the app fetches the new data, checks the rules again and retries. Stock is always the sum of a part's movements, never a stored number. Saves made offline wait on the phone.

Roles (owner, accountant, technician) are enforced by the app only. The engineering admin is an owner with `admin: true` (`tools/admin.py make-admin`): they see app health instead of sales, and the app hides them from everyone else. They can also work as anyone else (*Users*, a person, *Work as*). Those saves carry that person's name and rights, and the commit message ends with `Done by:` and the admin's username. Messages stay private. A phone's key can technically read and write the whole data repository. Phones may share a key, but then a lost phone can only be cut off by replacing that key on all of them; a key per person avoids that.

Everything in the data repository is plain text, including ID card numbers and photos, so keep it private. Only two things are protected: login passwords are stored as hashes, and `data/move.json` holds the new GitHub key locked for each phone.

## On a tablet

Accountants get their own layout on a wide screen (`app/.../ui/Desk.kt`): a menu at the side, a dashboard, each list next to the record that is open, and forms in two columns. It is chosen by the room the app has (from 600 x 480 dp), not by the device, so it follows turning the tablet and split screen. From 900 dp wide the list and the record stand next to each other; below that the record covers the list. Other roles, and accountants on phones, have the phone layout.

## Setting up phones

1. On GitHub, create a fine-grained personal access token for the data repository only, with **Contents: Read and write**.
2. First phone: add the first owner with `tools/admin.py`, commit and push the data repository, then choose *For PureFlow support* in the app and enter the repository, username and key.
3. Everyone else: an owner opens *Users*, picks the role and sends the setup message, or lets the person scan the code on the screen. An owner can also edit staff and reset their passwords there. Only the engineering admin and the one *admin owner* they choose (on that owner's page, kept in `data/admin-owner.json`) can delete or deactivate users, or change another owner's login. Other owners are not told that there is an admin owner, so keep it out of release notes and of anything they see. Nobody can delete themselves, and a deleted username is never reused (`data/former-users`).

## Moving the data, or replacing the key

The engineering admin does both under *More, Data storage*; owners and staff never see where the data is. Every phone from version 2.7 on reports a public key with its daily check-in. A move (`core/.../Move.kt`) copies all data to an empty private repository, compares it, and then leaves `data/move.json` in the old one with the new address locked separately for each phone. GitHub accepts that file only if nobody saved since the copy, so no save is left behind. Phones follow at their next sync and send their waiting saves to the new place.

The same file replaces the key of the current repository on all phones, for example when it expires or a phone is lost. Delete the old key on GitHub only when the page says all phones have changed over. Phones older than 2.7 cannot follow and keep saving in the old place until its key is deleted.

## Records added in 2.8

Payments, handed-over cash, purifiers, AMC contracts, visits, follow-ups, part prices and suppliers each have their own folder in `data/`. Phones older than 2.8 ignore those folders and drop fields they do not know when they rewrite a file, so new facts go into new files, and existing enums get no new values. An older phone can still make invoices, but they carry no payment or purifier.

Job photos are on a separate branch, `photos`, of the data repository. Phones fetch one only when someone opens it. The job record (`data/jobs`) lists which photos exist.

The 11 owner reports are built in `core/.../OwnerReports.kt` and shared as PDF or Excel (`Xlsx.kt`). Only owners and the engineering admin can open them.

Texts on the technicians' pages are translated by `app/.../ui/Malayalam.kt`. A text that is missing there is shown in English.

## Backup and restore

The engineering admin's phone makes a copy every night and keeps the last ten. Under *More, Data storage* they can add a second private repository for the copies, best in another GitHub account, because a copy on the phone is lost with the phone. A restore puts business records back for everyone. It never brings back `data/move.json`, phone keys, app settings, deleted users or old passwords, and invoice numbers keep counting from the highest one used.

## Fingerprint lock

Each person can turn it on under *More*. It uses the phone's own fingerprint, face or screen lock, on that phone only.

## Building

Needs JDK 17 or newer and the Android SDK.

    ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug

The app comes in two builds from the same code. `release` is published on GitHub and updates itself. `play` is for Google Play: it cannot install updates, shares the Play link, and has version codes 1000 above the GitHub ones so that it can replace a GitHub install. Play must sign it with the same key (Play Console, Play app signing, *Change key*), or phones refuse to switch and have to reinstall. Build the file to upload with

    tools/play-bundle.sh path/to/folder

Play refuses a version code it has seen before, so raise `versionCode` in `app/build.gradle.kts` for each upload.

Never commit `keystore.properties`, the keystore, GitHub keys or business data: this repository is public.

## Reset

The app no longer offers a reset. The core still has `SetTestMode` and `ResetData`, because phones must keep refusing entries that were made before the last reset (`resetAt` in `data/app.json`).

## Messages

Users write to each other in the app. A conversation is stored as one file a day in `data/chats`, so anyone with a key to the data repository can technically read it. Phones check for new messages every few seconds while a conversation is open, every 30 seconds while the app is open, and about every 15 minutes when it is closed.
