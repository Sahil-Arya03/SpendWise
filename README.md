# SpendWise

An Android app that builds your expense list from the payment alerts your phone already receives. It reads Google Pay and Paytm notifications, SBI and Canara Bank SMS, and downloaded statements, then joins alerts about the same payment into one expense.

Everything is stored on the phone in an encrypted database. The app has no internet permission.

> **Status: early development (version 0.1).** The capture, matching, storage, import and backup code is in place. The screens follow one visual design, built from the theme and components in `ui/theme` and `ui/components`.

## Contents

- [Features](#features)
- [How it works](#how-it-works)
- [Project structure](#project-structure)
- [Getting started](#getting-started)
- [First run](#first-run)
- [Testing](#testing)
- [Privacy and security](#privacy-and-security)
- [Known limits](#known-limits)
- [Version control](#version-control)

## Features

- **Automatic capture:** records Google Pay and Paytm notifications as they arrive. You can add other bank apps by package name.
- **SMS reading:** reads SBI and Canara Bank messages from the inbox, going back 1, 3, 6 or 12 months.
- **Statement import:** accepts Google Pay PDF and Paytm Excel or PDF files, with a preview before saving and an undo afterwards.
- **Duplicate matching:** a payment seen in an app, an SMS and a statement becomes one expense. Uncertain matches go to Review.
- **Fraud check:** scores each alert for warning signs such as lookalike senders, unknown links and requests for a PIN.
- **Own transfers:** recognises money moved between your own accounts and UPI Lite top-ups, and leaves them out of spending.
- **Places:** can tag a live payment with its location, a saved place or an area name.
- **Manual control:** add, edit, split, merge or delete expenses. Later alerts never overwrite a field you edited.
- **Encrypted backup:** exports to a password-protected file, with a reminder when the last backup is over 7 days old.
- **App lock:** uses the phone's fingerprint, face or screen lock.

## How it works

```mermaid
flowchart TD
    N[App and SMS notifications] --> R[ExpenseRepository]
    S[SMS inbox] --> R
    I[Statement files] --> R
    M[Manual entry] --> R
    R <-->|alert in, decision out| E[spendwise-engine]
    R <--> D[(Encrypted database)]
    D --> U[Compose screens]
```

The engine is plain Kotlin with no Android code. It decides what an alert means, and the app applies that decision. Each notification or SMS goes through these steps:

1. **Fraud check:** a score of 60 or more is blocked, and 30 to 59 goes to Review with a warning.
2. **Filter:** drops OTPs, offers, failed payments, payment requests and reminders.
3. **Read:** finds the amount, direction, shop, account, date and reference number.
4. **Mask:** hides long numbers and link targets before anything is saved.
5. **Match:** compares the payment with saved expenses.
6. **Decide:** creates, merges, ignores or blocks, or asks for a review.

Statement rows and manual entries arrive already split into fields, so they start at the matching step.

**What counts as spent:** only confirmed expenses, minus confirmed refunds. Money waiting for review is shown separately. Money received stays in Review until a second source, a statement or you confirm it.

## Project structure

```text
.
├── app/                        Android app
│   ├── schemas/                Exported Room schemas, one file per database version
│   └── src/
│       ├── main/java/spendwise/app/
│       │   ├── capture/        Notification listener and SMS scanning
│       │   ├── data/           Database, repository, merge rules and backup
│       │   ├── importer/       PDF and Excel statement readers
│       │   ├── location/       Location tagging and area names
│       │   ├── security/       Database key and app lock
│       │   └── ui/             Setup, Home, Expenses, Details, Review and Settings
│       └── androidTest/        Tests that run on a device or emulator
├── spendwise-engine/          Payment engine, a standalone Gradle build
├── docs/VERSION_CONTROL.md     Git workflow for this repository
└── gradle/libs.versions.toml   App dependency versions
```

| Area | Technology |
| --- | --- |
| Language | Kotlin 2.4 |
| UI | Jetpack Compose, Material 3 |
| Storage | Room 2.8 with SQLCipher |
| Background work | WorkManager, NotificationListenerService |
| Build | Gradle 9.9 (wrapper included), Android Gradle Plugin 9.5 |
| Android versions | Minimum 11 (API 30), target 16 (API 36) |

Room is kept at 2.8 on purpose: Room 3.0 removes the interface SQLCipher plugs into.

## Getting started

You need:

- JDK 17 or newer
- The Android SDK with platform 36, most easily installed through Android Studio
- A phone or emulator running Android 11 or newer
- Internet access for the first build, to download dependencies

Clone the repository:

```bash
git clone https://github.com/Sahil-Arya03/SpendWise.git
cd SpendWise
```

Android Studio finds the SDK by itself. For command-line builds, set `ANDROID_HOME` or create `local.properties` in the project root:

```properties
sdk.dir=C:/Users/you/AppData/Local/Android/Sdk
```

Build the app, or build and install it on a connected device:

```bash
./gradlew assembleDebug
./gradlew installDebug
```

In PowerShell, use `.\gradlew.bat` in place of `./gradlew`. On macOS or Linux, run `chmod +x gradlew` once if you get "permission denied". The APK is written to `app/build/outputs/apk/debug/`.

No release signing is configured yet, so only debug builds can be installed directly.

## First run

Setup has six steps. Each can be skipped, and Settings has a button to run setup again.

| Step | What it is for |
| --- | --- |
| Privacy | Explains what is read and kept |
| Notification access | Records payments as they happen |
| SMS | Fills in payments the notifications missed |
| Accounts | Lets the app recognise transfers between your own accounts |
| Location | Optional. Tagging payments while the app is closed needs "Allow all the time" |
| App lock and backup | Turns on the lock and makes a first backup |

If Android calls notification access a restricted setting, open the app's **App info** page, tap **⋮**, choose **Allow restricted settings**, then try again.

## Testing

| Command | What it runs | Needs a device |
| --- | --- | --- |
| `./gradlew :spendwise-engine:test` | Engine unit tests | No |
| `./gradlew connectedDebugAndroidTest` | Database, capture, SMS, location, import, backup and UI tests | Yes |
| `./gradlew verifyDebugOffline` | Offline audit of the debug build | No |

Use an emulator or a spare device for the device tests, not a phone holding your real expense data.

The offline audit fails if the merged manifest asks for internet access or if a known analytics or crash-reporting library is bundled. It also runs as part of `assembleDebug`, `assembleRelease` and `check`.

## Privacy and security

- **Database:** encrypted with SQLCipher. Its random key is itself encrypted by a key held in Android Keystore.
- **Message text:** only a masked copy is saved. A payment's reference number is kept because matching needs it.
- **OTPs and personal messages:** never stored.
- **Statement files:** read in memory and not kept.
- **Backups:** encrypted with AES-256-GCM, using a key derived from your password. A lost password cannot be recovered. Restoring replaces everything currently in the app.
- **Screens:** hidden from Recents, and screenshots are blocked.

**One feature sends data off the phone.** To show area names, the app passes a payment's coordinates to Android's address lookup, which is usually run by Google and goes online itself. No other payment details are sent. You can turn this off in Settings under **Saved places**.

### Permissions

| Permission | Used for |
| --- | --- |
| Notification access | Reading alerts from the payment and SMS apps you choose |
| `READ_SMS` | Reading bank messages from the inbox |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | Tagging where a payment happened |
| `ACCESS_BACKGROUND_LOCATION` | Tagging payments while the app is closed |

## Known limits

- Google Pay, Paytm and Canara Bank alert wording, and all statement layouts, are best guesses that still need checking against real samples. Only the SBI wording follows published samples.
- The inbox scan covers SBI and Canara Bank, plus senders you have confirmed.
- The fraud check reads only the text and sender name. A perfect copy of a genuine debit alert will pass it.

## Version control

The project uses Git, with `main` as the main branch. Work on a short-lived branch and open a pull request:

```bash
git switch main
git pull
git switch -c feat/short-description
# make and test your changes
git add path/to/changed-file
git commit -m "feat: describe the change"
git push -u origin feat/short-description
```

See the [version control guide](docs/VERSION_CONTROL.md) for branch names, commit messages, database changes, releases, undoing mistakes and what must never be committed.

## License

No license has been added yet.
