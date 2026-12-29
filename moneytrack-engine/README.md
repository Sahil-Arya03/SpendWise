# Money Track engine

Plain Kotlin code that decides what each payment alert means. It has no Android code, needs no internet and saves nothing itself.

Order of work for each alert:

1. **Fraud check** (`FraudCheck.kt`): scores warning signs. 60 or more is blocked, 30 to 59 goes to review with a warning.
2. **Filter** (`Filter.kt`): drops OTPs, offers, failed payments, requests and reminders.
3. **Read** (`Readers.kt`): finds the amount, direction, shop, account, date and reference number.
4. **Mask** (`Masker.kt`): hides long numbers and links before anything is saved.
5. **Match** (`Matcher.kt`): joins alerts about one payment, spots own-account transfers, and asks when unsure.
6. **Decide** (`Engine.kt`): returns a `Decision` for the app to apply.

Run the tests with `./gradlew test` (needs Java 17 or newer, and internet the first time to fetch the build tools).

## Not confirmed yet

- Google Pay, Paytm and Canara Bank wording is a best guess. Replace the samples in the tests with real ones, with private details changed.
- Only SBI wording follows published samples.

## Not built yet

Statement file import, taught formats, categories, UPI Lite top-ups, and the Android app itself.

## Known limits

The check reads text and sender names. A perfect copy of a real debit alert will pass it. Money received never counts until a second source or the user confirms it.
