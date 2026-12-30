# Logre: project plan

## Context

Logre is a private Android app for a household and its dogs. The repo holds only a README and a .gitignore.

**First user:** Martin's household and their puppy, a small-to-medium breed that is already home. **The app working well for that dog comes first. Other dogs and a public release are improvements.** That decides the order of work and which cases are tested hardest. It is never built into the app.

**No dog is hardcoded.** Name, birth date, sex, breed, expected adult weight, weights, foods and amounts are all entered in the app as a dog in the household. The code, default values and this repo hold no real dog's data. Tests use made-up dogs.

Logre is built around **a shared daily meal plan whose grams follow the growing puppy**. When scope has to be cut, that survives. The parts exist elsewhere: PawLog gives away a shared log, and Pupkeeper (iPhone and Android) advertises a calorie guide, per-meal amounts from a scanned bag and a prompt before a second feed. Their pages do not mention mixing wet and dry food, amounts that follow new weights automatically, or Norwegian.

Outcome of v1: the household feeds, logs and gets reminded from Logre every day, and nobody needs to ask "has the dog eaten?"

### Decisions

| Topic | Decision |
|---|---|
| Phones | All Android, so native Kotlin |
| Audience | Household first, public later. The data model supports many households |
| Joining | No accounts. Invite code or QR |
| Same meal logged twice | A meal is a fixed slot in the day's plan |
| Reminders | Each person picks theirs. Toilet reminders count from the last event |
| Push to closed apps | Not in v1, so no billing account |
| Food | Dry and wet mixed |
| Calculator | An estimate. Observation wins, and every number can be overridden |
| New weight | Updates the plan automatically. Unusual weights need confirmation |
| Checking amounts | Compare with the bag |
| Languages | Norwegian Bokmål and English |

### Scope

**In v1:** adding and editing dogs in the household, weight log, calculator, meal plan, food change plan, treats and extras, body condition check, toilet logs with stool quality, sleep and activity logs, editing/undo/logging at an earlier time, reminders, Today view, household sharing, widget, weekly overviews, vaccine/medicine/vet records.

**After v1, roughly in this order**
1. **Walks:** recorded with the phone's GPS, with duration, distance and who walked
2. **Accounts:** link the anonymous identity to Google, so a phone can be replaced without another member
3. **GPS dog tag:** choose the tag by whether other apps can use its data. I found no official public API for Tractive, only unofficial ones that can break without notice and a manual GPX export for Premium subscribers. Check this *before* buying a tag
4. **Prediction by machine learning**, such as the next toilet trip. It needs months of the household's own logs, so v1 helps by storing exact times, corrections and who logged. A simple average is the baseline it has to beat
5. Data export, instant push, food left in the bag, sitter summary, training checklist, photos, notices for breeds with unusual energy needs

**Not planned:** AI health advice, poison or first-aid guides, lost-dog QR tags, iPhone, web, Wear OS, raw or home-made diets in the calculator, pregnancy, lactation, weight-loss plans, medicine dose calculation, payments. A Play Store release is a separate decision after v1.

## Stack

Reviewed choice by choice against current documentation. Both phones are Samsung on Android 17 (API 37).

| Choice | Verdict | Reason |
|---|---|---|
| Kotlin, Jetpack Compose, Material 3 | Keep | Two Android phones, and direct access to alarms, notifications and widgets |
| `:domain` (plain Kotlin/JVM) and `:app` | Keep | Calculator, plan and reminder logic run in fast tests, with no Android or Firebase imports |
| Cloud Firestore, Spark plan | Keep | Android's offline-first guide names it as managed sync: disk cache, queued writes and two-way sync. It does not merge conflicts for us, so the data model has to |
| Room with our own sync, or Supabase with PowerSync | Rejected | Sync code we would own, or a second supplier. Neither buys anything for two phones |
| Firebase Anonymous Auth | Keep | An identity for security rules without an account. Upgrades to Google later and keeps its data |
| AlarmManager | Keep | The only choice for timed reminders. WorkManager does not run in Doze |
| WorkManager, DataStore, Glance | Keep | All have stable releases. Android 17 limits widget memory, so the widget uses no large images |
| Constructor injection by hand | Keep for now | Google recommends Hilt where possible. Two modules don't need it yet. Reconsider when wiring becomes a chore |
| Android Lint, ktlint, GitHub Actions | Keep | Missing translations are a lint error |
| `minSdk` | **Changed: 29 to 33** | Both phones are on 37. Starting at 33 removes the old notification and alarm permission paths. Lower it if a public release needs it |
| JDK | **Changed: add 25** | The Firebase emulator now requires JDK 25 or newer. This machine has 21 and 23, so tests would have failed. CI needs 25 too |
| Exact alarms | **Changed** | See Reminders |

**Versions seen in the documentation:** AGP 9.5.3 with Gradle 9.6.0 (supports API 37), Compose BOM 2026.12.00, Firebase BoM 35.3.0 (its separate Kotlin modules are gone), Glance 1.2.0, WorkManager 2.12.0, DataStore 1.3.0. Pinned in `gradle/libs.versions.toml`. Whether AGP still needs the separate Kotlin plugin is checked at scaffolding.

- `compileSdk` and `targetSdk` 37. This machine has KVM but no SDK platform or emulator device. Both get installed first.
- Auto Backup is on by default and could restore old data or identity to a new phone. Exclude Firebase data and app settings from both cloud backup and device transfer.

**Cost:** nothing. Two phones use about 4,000 of the 50,000 free reads a day by my estimate. No billing account. Look at it again only before going public.

## Data model

This is the direction, not the final model. **Before any code**, a deeper design goes in `docs/data-model.md` for Martin's approval. It covers:
- every field with type, unit, whether it is required, and who may write it
- each screen's reads and each action's writes, to find missing indexes and awkward queries
- worked conflicts between two phones: same meal, weight and setting, correction and deletion, joining and removal
- how old app versions meet new fields, and how data is migrated without server code
- what walks, accounts, a GPS tag and prediction will need, so v1 doesn't block them
- the security rules written out for every path

```
households/{householdId}            name, timeZone, createdBy, schemaVersion, minAppVersion
  members/{uid}                     name, joinedAt, inviteId?, replaces?, status: active | removed
  dogs/{dogId}                      name, birthDate, sex, breed (free text)
    weights/{id}                    kg, measuredAt, createdAt, by, status, deletedAt
    settings/{id}                   kind, value, effectiveFrom, createdAt, by, deletedAt
    foods/{id}                      name, kind, kcalPerKg, bag table reading (grams, age, weight)
    bodyChecks/{id}                 score 1-9, checkedAt, by, note
    meals/{date}_{slotId}           entries.{uid}, resolution
    events/{id}                     toilet | sleep | activity | extra, startedAt, endedAt, loggedAt, details
    health/{id}                     vaccine | medicine | vet visit, dueAt
    doses/{healthId}_{date}_{slot}  entries.{uid}
invites/{code}                      householdId, createdBy, expiresAt, usedBy
```

**The plan is calculated, not stored**
- Every phone works out today's plan in `:domain` from the current weight and the settings. The kinds of setting are: adult weight range, activity, percentage adjustment, pinned amount, food split, food change, meal slots, treat share.
- Each kind is separate, so logging a weight can never erase someone's "10% less".
- The current weight is the accepted, non-deleted one with the newest `measuredAt`. The current setting of each kind is the non-deleted one with the newest `effectiveFrom`. Ties go to the newest `createdAt`, then the ID.
- A household can hold several dogs, each with its own weights, settings, foods and meals. v1 is designed and tested for one, with a simple switcher if there are more.
- Undo is a soft delete, and the previous value applies again. Dates in the future are refused for weights.
- A phone with an app older than `minAppVersion` asks to be updated instead of showing different grams.

**Meals**
- The ID is the household date plus the slot, so "dinner on 28 December" is one document on every phone.
- Each entry holds time, grams per food or skipped, and **the planned grams and the inputs behind them at that moment**. That preserves history and answers "why 62 g?".
- One entry shows as done. The app warns before saving if the meal is already logged. Two entries show "logged by both" until any member sets `resolution` to *same meal* or *fed twice*. Totals stay marked uncertain until then.
- After midnight, yesterday's unlogged meals stay visible until 04:00, and the app asks which day is meant.
- A changed number of meals applies from the next day.

**Other rules**
- Any member may correct any entry or event. It records `editedBy`.
- `startedAt` is when something happened. Toilet reminders count from it.
- Stool quality is firm, soft or loose. Optional, one extra tap.
- Reminder choices and quiet hours stay on each phone.

### Joining and security

- **Founding:** one batch creates the household and its first member. Rules allow it only if the household did not exist before and `createdBy` is that user. Households can never be deleted from the app, because deleting the document would leave its contents behind for someone to take over.
- **Joining:** a code is 12 random characters (60 bits), single-use, valid at most 24 hours (enforced by rules), also shown as a QR code. A transaction creates the member and marks the invite used, so it needs a connection.
- An invite works only while the person who made it is an active member. Invites can be fetched by exact code but never listed.
- Only active members can read or write. Removed members keep their name in the history but lose access. Data already cached on their phone stays there.
- **New phone:** another member issues a code, and the new member record points to the old one, which is marked removed.

### Offline writes

- Firestore queues writes, but needs a running app to send them. Each log schedules a WorkManager job that waits for a connection and for pending writes to finish.
- Today shows "not sent yet" until then. A write the server rejects is shown to the user, never dropped silently.

## Feeding calculator

**Source:** FEDIAF Nutritional Guidelines, September 2025, pp. 43-56. The coefficients used are the same in the July 2024 edition.

| Step | Rule |
|---|---|
| Puppy, 8 weeks to 1 year | kcal/day = (254.1 − 135.0 × weight / adult weight) × weight^0.75 (table VII-8b) |
| Adult | 95, 110 or 125 × **target** weight^0.75 by activity (table VII-7). Target, not actual, because FEDIAF bases energy on optimal weight |
| Growth curve | Table VII-8a, all five adult-weight bands. The entered adult weight picks the band |
| Grams | Daily kcal, less the treat share, split between foods by your percentage and then between meals. Rounded so the meals add up to the day |

**Not calculated:** under 8 weeks, ill, pregnant or lactating. Those use a manually entered plan.

### Adult weight: the input that has to be revisited

A wrong guess matters little early and a lot later. For a dog that really ends at 8 kg:

| Entered | Week 12 | Week 26 | Week 40 | Week 52 |
|---|---|---|---|---|
| 7 kg | −4% | −9% | −12% | −15% |
| 10 kg | +6% | +12% | +17% | +21% |

- Entered as a lowest and highest expected weight when the dog is added, with a hint to use the parents' weights. One number is allowed. The plan uses the middle and shows the kcal range.
- The expected growth is drawn as an area covering both ends, across bands where needed. The curves jump at band edges: at a 7 kg adult weight, week 8 is 2.32 or 1.99 kg. A single line would mislead.
- The app asks for a review every month, and when the dog passes 90% of the entered weight before one year.
- When the dog leaves the area, it asks whether the adult weight is wrong before anyone feeds more.
- Above the highest entered adult weight it stops calculating for a puppy until the range covers the dog. An adult's food uses the target weight, so the range doesn't stop it.
- It also stops when a puppy would get less than a low-activity adult of the same weight, and asks for a narrower range. That happens above about 1.18 times the middle. Without it, a 13 kg puppy with the range 5 to 15 kg would get 538 kcal, where a quiet adult gets 650.
- Both checks look at the estimate before the household's own percentage.

### Weight checks

- Accepts "4,2" and "4.2". The first weight must be within 15 percentage points of the growth area for the entered age and adult range.
- A gain more than 15 percentage points above the growth expected since the weight in use needs confirmation. Slower growth than expected doesn't, because holding it would feed too little.
- A weight entered after a newer one is history, and is held until someone says yes to it.
- Deleting, refusing or correcting a weight that isn't in use never lowers a puppy's food. If it would, the app confirms the weight that was in use in the same write, and asks about it if it now looks unusual.
- **Before one year, a lower weight never lowers the food by itself.** Above 2% loss the app asks for a new weighing and says to contact a vet if it is confirmed. The plan keeps using the previous weight until a member decides.
- Automatic changes are shown in Today as old and new grams, with undo.
- Weekly weigh-in reminder, because an old weight underfeeds a growing puppy.

### Turning one year

The equations do not meet: at 7.8 kg, about 572 kcal as a puppy becomes 443 to 583 as an adult depending on activity. The app proposes the switch on the first birthday and changes nothing until a member confirms the activity level and target weight.

### Food

- **Energy** is entered and stored as **kcal per kg**, as most foods state it. A value that is implausible for dry or wet food asks whether it was per 100 g or in kJ, and offers to convert. Entering 380 instead of 3,800 would give ten times the food.
- **Estimating energy from the label** is postponed unless a food in use lacks a kcal figure. It needs moisture, which dry food labels often omit.
- **Food change plan:** on day *d* of *n*, the new food supplies *d/n* of the kcal the old one did. Wet and dry shares stay as set. You choose the number of days. It can be paused or slowed.
- **Treats and extras:** you may reserve a share of the day's kcal for them. Extras never reduce a meal by themselves.
- **Bag check:** stores the age and weight the bag figure was read for, and asks for a new reading when either has moved on. It shows the bag, the estimate and the adjusted plan together, with a notice above 20% difference.

### Observation wins

- *Adjust by a percentage* keeps following the dog's growth, and is the default way to correct the plan. *Pin an amount* stays fixed, with the current estimate beside it.
- **Body condition check:** FEDIAF's 9-point scale, starting with feeling the ribs, because a thick or curly coat hides the shape. FEDIAF recommends 4 to 5 for adults. It never changes grams. FEDIAF also notes that overfed puppies do not necessarily score higher, so the growth area is shown beside it.

The 2, 15, 20 and 90% limits and 04:00 are my engineering choices, not veterinary figures. Adjust them after real use.

### How the numbers are checked

1. **Reference cases** computed outside the app:

| Case | Expected |
|---|---|
| 2.27 kg / adult 8 kg | 399.1 kcal/day |
| 3.47 kg / adult 8 kg | 497.2 kcal/day |
| 10 kg / adult 25 kg | 1,125.2 kcal/day |
| 5.75 kg / adult 7, 8 and 9 kg | 531.8, 583.2 and 623.3 kcal/day |
| 3.47 kg, 70% dry (3,800 kcal/kg), 30% wet (900) | 91.6 g dry, 165.7 g wet |
| Food change, day 2 of 4, 497.2 kcal, old 3,800 and new 4,000 kcal/kg | 65.4 g old, 62.1 g new |
| Adult, target 8 kg, low / moderate / high-impact | 451.9 / 523.3 / 594.6 kcal/day |

2. **Property tests:** grams sum to the day, a food change keeps kcal constant, a lower weight never lowers a puppy's food unconfirmed, nor does deleting, refusing or correcting a weight that isn't in use, and results are never negative.
3. **Hand check:** before the first real meal, work the real dog's case on paper, outside the repo, from the FEDIAF table and compare it with the bag.
4. **The dog:** weekly weight and body condition. FEDIAF calls its values starting points and says maintenance recommendations may overestimate by 10 to 60%.

## Reminders

One pure function, `nextReminders(state, preferences, now)`, decides what is due. Android code only sets alarms and shows notifications.

| Type | Timing |
|---|---|
| Meals, medicine, vaccines, weigh-in | Fixed time |
| Toilet | Your interval since the last trip, with your shorter interval after waking or eating |
| Sleep | Your maximum awake time since the last nap |
| Activity | Time since last, or fixed |

The household sets the intervals. The app makes no veterinary claim about them.

- **Alarms:** `setExactAndAllowWhileIdle` with the `USE_EXACT_ALARM` permission, which is granted automatically and cannot be revoked. Google Play restricts it, but Logre is installed privately. A Play release would have to switch to the permission users grant themselves.
- **Samsung is the largest risk.** Its phones put apps to sleep, and community reports say alarms then stop, after as little as three days without use. There is no known fix in code. Setup therefore walks each person through setting battery use to unrestricted and adding Logre to Samsung's *Never auto sleeping apps*. The status screen repeats it when alarms arrive late, since a firmware update may undo it. I found nothing yet that covers Samsung on Android 17.
- **Android's limits:** about one such alarm per nine minutes in Doze, so close reminders are combined. An app that is seldom opened gets as few as one or two alarms an hour.
- **Re-arming:** after every log, sync, alarm, app start, reboot, update, and clock or time-zone change, plus a periodic job.
- **When an alarm fires:** ask the server (not the cache) with a short time limit. If it is already logged, stay silent and set the next one. Otherwise ring, and say when the phone last synced.
- **Notification actions:** *Done* and *Snooze* work offline. *Done* finishes only when the log is stored on the phone.
- **Status screen:** notification permission, battery restrictions, how restricted Android has made the app, next alarm, and how late recent ones were.

**Known limits:** without push, another person's log can move a reminder *earlier* and your phone won't know until it syncs. A force-stopped app gets no alarms until it is opened.

**Experiment before building this,** on both phones: does a server request finish from an alarm in Doze, do alarms survive four days without opening the app, with and without the Samsung setting, and is `setAlarmClock`, which wakes the phone from Doze, worth its status-bar icon?

## Verification

| Part | How |
|---|---|
| Calculator, plan, reminder logic | JVM tests with a fake clock, including daylight saving, midnight and the first birthday |
| Any dog | Calculator tests across all five bands and at every band edge. UI test that adds a dog from an empty household |
| Settings and weights | Two offline phones change different things and both survive; corrected, deleted and backdated weights |
| Security rules | Emulator tests: founding, taking over an existing household, outsider, removed member, expired, reused and overlong invite, invite from a removed member |
| Sync | Two clients both log dinner offline with different planned grams, and both entries survive. A rejected write becomes visible |
| Queued writes | Log in flight mode, let Android end the process (not force stop), reconnect, check the server |
| Reminders | `adb shell dumpsys deviceidle force-idle`, reboot, notifications turned off, time change. Then seven days on both phones comparing planned and actual times |
| Screens and widget | Compose tests for main flows, both languages, large text, manual widget check |

## Order of work

The first puppy is already home and growing, so feeding comes first. Each row is one PR or a short stack.

0. **Data model document**, approved by Martin before any code
1. **Walking skeleton** (below), using the approved model
2. **Calculator:** domain code and reference cases, no screens
3. **Dogs and meal plan:** add and edit a dog, adult range, weights and checks, foods, settings, bag check, Today view
4. **Household:** invite, join, remove, replace phone
5. **First real install.** Final applicationId, real Firebase project, release-signed build, the dog added through the app like any other, hand check. **Daily use starts with meals and weight**
6. **Toilet logs** with stool quality
7. **Reminder experiment**, then meal, toilet and weigh-in reminders, notification actions, status screen
8. **Treats and extras, food change plan, body condition check**
9. **Sleep and activity logs** with their reminders
10. **Vaccines, medicine and vet visits**
11. **Widget**
12. **Weekly overviews**, then two weeks of use and fixes for v1

If time runs short, cut from the bottom.

**Until step 5, feed by the bag, the breeder and the vet, not by Logre.**

## First PR: walking skeleton

**The path:** open the app, get an anonymous identity and a household, see today's *Dinner*, tap *Given*, and see it stored in Firestore through real security rules and still there after a restart.

**Contents**
- Gradle wrapper, version catalogue, `:domain` and `:app`
- One Compose screen, in Norwegian and English
- `MealRepository` with a Firestore implementation using the meal ID and per-person entries above
- `firebase/firestore.rules` for founding, member and meal, with emulator tests including takeover of an existing household
- Tests: meal date and ID (JVM), rules, two-person merge, one UI test of the whole path
- `.github/workflows/ci.yml`: ktlint, Android Lint, JVM tests, rules tests, debug build, one emulator run. Actions pinned by commit SHA
- README: how to build, test and run

**Repo setup, also in this PR** (added through an Orca handoff on Martin's behalf)
- `.worktreeinclude` with `local.properties`, which the Android build uses to find the SDK
- `orca.yaml` with one setup step: `npm ci` in `firebase/`, needed by the rules tests. Check the file format against Orca's documentation first
- `REVIEW.md` in the root, telling `/code-review` what to look for: changed feeding numbers without a reference case and source, a real dog's data or breed-specific values in code, writes that can erase another person's data, rules changes without tests, Android or Firebase imports in `:domain`, reminders not re-armed, missing translations, a committed secret. It is read from `main`, so it takes effect after the merge
- `CLAUDE.md`, made with `/init` once the skeleton works and kept short. It says this is Martin's private project and that work process rules in the global CLAUDE.md do not apply

**Not in it:** adding dogs, calculator, invites, reminders, widget, real grams. The skeleton creates a placeholder dog with one *Dinner* slot, and step 3 removes both.

**Done when** CI is green, a debug build works against the emulator on this machine, and a test proves two people's entries both survive.

- Emulator builds use a `demo-` project with Firebase options set in code, so no `google-services.json` is needed yet. Prove this first. The fallback is a dummy file for the demo project.
- The repo is private, so the emulator job spends the GitHub plan's Actions minutes. It runs on pull requests only.

## applicationId and signing

- **The ID is `io.github.marovs.logre`, for good.** Decided by Martin. No domain is bought. A changed ID is a different app to Android, and so is a changed signing key in practice: both force a reinstall, which loses the phone's identity. Code packages use `logre.*`, independent of it.
- **The key and `google-services.json` are kept outside the repo.** `release/build.sh` signs with Android's own tool, so the password never goes through Gradle, a file or the shell history.
- **Releases aren't shrunk.** R8 could remove or rename something that only fails in the installed app, and what it saves is download size, which doesn't matter for two phones.
- **`logre.version` in `gradle.properties` is both the version code and the name.** One number to raise, and the one a person reads is the one `minAppVersion` compares with.

### Google's developer verification

Read on 2026-12-30.

- Google checks since 2026-09-30 that apps from certain stores come from a verified developer, in Brazil, Indonesia, Singapore and Thailand. From January 2027 this [spreads to all countries and all ways to install](https://developer.android.com/blog/posts/android-developer-verification-2027), over several months. **No date for Norway or Europe is given.**
- [Installing with adb needs no verification](https://developer.android.com/developer-verification/guides/faq), and that is how Logre is installed and updated. Unregistered apps can still be updated that way.
- Without adb, a phone can allow unverified apps through a setting that takes a day the first time.
- The [free account for limited distribution](https://developer.android.com/developer-verification/guides/limited-distribution) allows 50 devices, for hobby use. It needs no ID document, but a Google payments profile with legal name and address, and each phone must be approved. It only takes [application IDs that have never been seen on Android](https://support.google.com/android-developer-console/answer/17131204).
- **Not known:** whether an ID that is already installed with adb counts as seen, and whether an installed app that isn't registered keeps running. Google says neither.
- **So:** no account is needed now. If Martin ever wants to install without a computer, registering the ID *before* the first install is the only way that is sure to work with the free account.

### The free quota

Read on 2026-12-30. One database per project gets [50,000 reads and 20,000 writes a day, and 1 GiB](https://firebase.google.com/docs/firestore/quotas). None of Google's pages ties that to a region, and none says outright that it covers all of them. [`europe-north2` is in Stockholm](https://firebase.google.com/docs/firestore/locations), and a location can't be changed afterwards. On the free plan there is no card to charge.

Anonymous users are deleted after 30 days only in projects that are [upgraded to Identity Platform](https://firebase.google.com/docs/auth/android/anonymous-auth). **Never upgrade it:** both phones would lose their place in the household.

## Needed from Martin

The steps are in issue #7 (install on both phones). Three things can't be changed later: the region of the database, the applicationId, and the signing key. The key and its password must be kept in a password manager as well as on the computer.

The dog's details are entered in the app at step 5.

**Before going public:** the user-granted alarm permission, breed notices, a closer look at large breeds (the curves jump most there, and overfeeding carries the greatest skeletal risk), label estimate, privacy policy, data deletion, export, account linking, abuse protection, cost review, FEDIAF's terms for reuse, and Play's closed test (12 testers for 14 days on newer personal accounts).

## After approval

The `plan-reviewer` agent has already attacked this plan. Its five blockers and most other findings are fixed above.

1. Save this file as `docs/plan.md`, show the diff and stop. Commit and push only when Martin says so.
2. Write `docs/data-model.md` and stop for approval. Then the skeleton.
3. Once the first PR is merged with green CI, remind Martin once to protect `main`: PR and passing checks required. The repo is private, so this may need a paid GitHub plan.

## Sources

- FEDIAF 2025: https://europeanpetfood.org/wp-content/uploads/2025/09/FEDIAF-Nutritional-Guidelines_2025-ONLINE.pdf
- Alarms: https://developer.android.com/develop/background-work/services/alarms
- Doze: https://developer.android.com/training/monitoring-device-state/doze-standby
- Alarm limits by app use: https://developer.android.com/topic/performance/power/power-details
- Force stop in Android 15: https://developer.android.com/about/versions/15/behavior-changes-all
- Offline-first guide: https://developer.android.com/topic/architecture/data-layer/offline-first
- Android 17 changes: https://developer.android.com/about/versions/17/behavior-changes-17
- Samsung and background apps (community): https://dontkillmyapp.com/samsung
- Firebase emulator requirements: https://firebase.google.com/docs/emulator-suite/install_and_configure
- Firebase regions: https://firebase.google.com/docs/firestore/locations
- App signing: https://developer.android.com/studio/publish/app-signing
- Auto Backup: https://developer.android.com/identity/data/autobackup
- Firestore offline: https://firebase.google.com/docs/firestore/manage-data/enable-offline
- Firestore rules and batches: https://firebase.google.com/docs/firestore/security/rules-conditions
- Firestore deletes: https://firebase.google.com/docs/firestore/manage-data/delete-data
- Firestore quotas and pricing: https://firebase.google.com/docs/firestore/quotas and https://firebase.google.com/docs/firestore/pricing
- Android Gradle Plugin: https://developer.android.com/build/releases/gradle-plugin
- Developer verification: https://developer.android.com/developer-verification
- Play closed testing: https://support.google.com/googleplay/android-developer/answer/14151465
- PawLog: https://www.pawlog.pet/how-it-works
- Pupkeeper: https://apps.apple.com/app/id6820896216 and https://pupkeeper.web.app
