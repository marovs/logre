# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Logre is Martin's own private project: an Android app where a household shares a dog's meal plan, logs and reminders. Rules in the global CLAUDE.md about how work is run at a job (sprints, Production Ready, changesets, service upgrades, work plugins) don't apply here. The rest of the global file does.

## Read first

- `docs/plan.md`: decisions, order of work and why. Don't reopen a decision without new facts.
- `docs/data-model.md`: every field, write and conflict. It wins where it differs from the plan. Its appendix holds the approved rules for what isn't built yet. When a feature needs a part, move it into `firebase/firestore.rules` and out of the appendix.
- `docs/design.md`: how the app should be to use, and what must survive when a screen is rebuilt.
- `REVIEW.md`: the mistakes that matter most here.

## Issues

The work is in GitHub issues, under #1 (v1 epic) and #16 (after-v1 epic). Blocked-by links give the order. Link the PR to its issue so that merging closes it.

Each issue is implemented in its own worktree and branch, created from `origin/main` with Orca. Don't build a new issue in a worktree made for another one.

Write issues for agents, except the title and a summary of one to three sentences at the top, which are for Martin: plain words, what changes for the household. Put everything else under *For agents*.

## Pull requests

Martin doesn't read code in this repo. Every PR body starts with a risk level, the reason for it, and what could go wrong for the dog, the household or their data.

- **High:** Martin reads the PR body and decides. Write it for someone who won't open the diff: what changes in use, the worst case, how it was tested, how to undo it. An agent reviews the code as well.
- **Medium or low:** an agent review is enough. Fix or answer every finding before calling the PR ready, and put the result in a PR comment.

Claude commits, pushes, opens and merges PRs here without asking each time. This replaces the global rules about stopping before a commit and leaving merges to others. `main` only accepts a PR where the `ci` and `risk` checks pass, also from admins. Merge only when every check is green on the latest commit and every review finding is fixed or answered. A high-risk PR also needs Martin's yes on that PR. Never merge past a failing check, and never change branch protection to get a merge through.

High is any of these, once the app is in real use or if it would take effect there:

- Feeding numbers, or when food goes up or down
- Security rules, sign-in, joining or removing members
- Changing, moving or deleting stored data
- Reminders that could stop arriving
- applicationId, signing, or anything that forces a reinstall
- Costs, or data sent to a new service

When in doubt, choose the higher level.

## CI

- `ci` is the check that counts. It passes when every other job in `ci.yml` passed, or was skipped because only text changed. Add new jobs to its `needs` and its condition.
- `android` runs in shards, and the length of the matrix in `ci.yml` is the only place that says how many. `ci` compares what the shards ran with the test runner's own list, through `.github/scripts/every_test_once.py`, and fails unless every test ran exactly once. `sabotage` is split the same way.
- PRs read the Gradle and emulator caches that runs on `main` save. A PR that changes dependencies is therefore slower.
- When a job fails, its reports and the device log are attached to the run for a week.

## Commands

JDK 25 and Node 22 or newer. `README.md` covers setup and running the app.

```sh
./gradlew ktlintCheck :domain:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug   # what CI's build job runs
./gradlew ktlintFormat
./gradlew :domain:test --tests 'logre.domain.meal.MealKeyTest'
./gradlew :app:recordRoborazziDebug --tests 'logre.app*PicturesTest'   # stores a new look. Look at the pictures before you commit them

cd firebase
npm test                    # security rules
npm run sabotage            # weakens the rules in every way we know, and fails if no test notices. Add a hole for each new rule
npm run test:android        # app tests, needs a running emulator or phone. Uninstalls the debug app
ANDROID_SHARD=2/3 npm run test:android   # one of CI's three parts
npx firebase emulators:exec --project demo-logre --only firestore "node --test --test-name-pattern='far in the future' test/meal.test.js"
```

A test that shows a screen with made-up state belongs in `app/src/test`, where Robolectric runs it without a phone. `app/src/androidTest` is for what needs one: Firestore, real touches (`TapGuardTest`), the app being ended and started again, whole flows through the app, and Java that may differ on a phone (`AppClockTest`). What both use, such as `Samples`, is in `app/src/sharedTest`. Every test has one home.

One Android test class, with `npm run emulators` running and the `adb reverse` lines from the README done:

```sh
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=logre.app.data.TwoPhonesTest
```

## Where code belongs

| Package | Holds | May use |
|---|---|---|
| `logre.app` | Start, wiring, moving between screens, `ConfirmWorker` | everything |
| `logre.app.today`, `.dog`, `.food`, `.household`, `.start`, `.unsaved` | One part of the app each: screen, view model and what only they use | `ui`, `data`, `:domain` |
| `logre.app.ui` | The theme, what several parts show, and everything that sets a colour, text style or size | `:domain` |
| `logre.app.data` | Everything that stores or reads. With `logre.app` the only place for Firebase | `:domain` |
| `logre.domain.dog`, `.food` | The dog and its settings, the food and the plan. `DogRecord` ties them together | each other |
| `logre.domain.meal` | Meals and logs | `dog`, `food` |
| `logre.domain.event` | What happens to the dog besides meals, trips outside, treats, sleep and activity | `dog`, `food` |
| `logre.domain.household` | Invites | `dog` |
| `logre.domain.unsaved` | Writes that may be lost | nothing |
| `logre.domain.contact` | Whether a page can be shown and is up to date, and since when not | nothing |

- A part never uses another part. What two of them need goes to `ui`, `data` or `:domain`.
- `ImportRulesTest` in each module fails when this is broken. Change the table and the test together.
- A test lies in the package of what it tests. Helpers for several lie in `logre.app` and `logre.domain`.
- These are packages and not Gradle modules. Split into modules when a measured build is slow because of the rest of `:app`, or when something besides the app needs a part.

## How screens are built

- `docs/design.md`, *How it should look*, has every value and part. `HouseholdScreen` and `DogScreen` show how a screen uses them, and `DogFormScreen` how a form does.
- A new page has a class for what it shows, such as `DogPage`, and its view model gives `PageState<DogPage>`. `Contacts.open(…).asStates(before)` in `data` maps the exceptions, and `WhenReady` in `ui` shows the page or why it can't be shown. Write with `store`, whose `onNotNoted` must tell about everything but meals, events and body checks, because the bar for what wasn't saved has no other write that couldn't be noted.
- A page that says whether it is up to date gives `Page` a `ContactLine` as its `line`. A form gives `FormPage` its `mistake`, `problem` and `obstacle`, and never shows them beside *Save*. What stops *Save* lies in `MayStopSaving` or is a `FormMistake`, so that the form moves there after a tap. `StopsSavingTest` goes through the forms. `Form` needs `decidesSave`, everything that decides what *Save* does, or a double tap would go straight through *Save anyway*. `FormDialog` is the same for a form in a dialog, such as `WeightDialog`.
- A screen is put together from the parts in `logre.app.ui`. It never sets a colour, text size, corner or spacing that isn't in `LogreTheme`, and never uses Material's own buttons, cards, dialogs or fields. `LookRulesTest` fails when one does, and has no exceptions. What it stops belongs in a part in `ui`.
- Use `KeepsHeight` for a line that changes above the meals, or above anything else that must not move.
- A new part, or a new state of one, gets a sample in `PartSheets.kt`. The picture tests and the gallery draw from there. `ScreenPicturesTest` draws whole screens.

## How it fits together

- `:domain` is plain Kotlin with no Android or Firebase imports. Everything that decides something belongs there: dates, meal status, the calculator, later reminders. `:app` stores and shows it.
- `LogreApplication` wires everything by hand, and `ViewModels` builds the view models from it. There is no DI framework.
- `Backend` exists once per build type. Debug sets the Firebase options in code and only talks to local emulators in the `demo-logre` project. Release gets the names from `google-services.json` in `~/logre-release` when it is built (`WriteFirebaseOptions` in `app/build.gradle.kts`), and `release/check_apk.py` stops a release that knows the emulators.
- `NewEnough` shows a page that asks for an update instead of `Logre` when the household asks for a newer app. `HouseholdVersions` in `data` listens, and raises `minAppVersion` when `SAME_FOOD_SINCE` is higher. *When an app is too old* in `docs/data-model.md` says when to raise that.
- `StartScreen` shows the rest of the app once the phone has a household. `Sessions.open()` only reads what is saved, and works offline.
- `Logre` shows the parts in the bar and the pages inside them, and is the only place that moves between them. `Place` decides where a tap or *Back* leads. A form belongs to its view model and lies on top of its page, so `hasBar` must know of every new one. There is no navigation library: a preview while swiping back would show Today before the swipe ends, and the tap guard would then count from too early.
- `Frame` puts the bar for what wasn't saved above the bar at the bottom, around every screen.
- Each part keeps its scrolling. A page with something at the top that must be seen therefore scrolls with `rememberPageScroll`, and gives it every such warning. The tap guard doesn't see scrolling, so it is told when a page moves by itself (`PageScroll.movedAt`). Today only decides when it opens, and never moves later.
- `FirestoreSessions` signs in anonymously and founds or joins a household. Both go through one `SharedRun`: a screen that goes away stops waiting, but the run goes on, the same request joins it, and another request waits for its turn. Anything that changes the saved IDs must go through it. Founding saves the IDs first, so a retry finishes the same household.
- `CopiedSettings` keeps the settings in two files, and is the only place that says they are damaged (`DamagedSettings`, or `StorageException.damage`). `StartScreen` shows that instead of the rest of the app, so no page needs to know of it. Never open the `settings` file around it, or give it a handler that replaces it by itself: the phone would forget its household in silence.
- `LostAccess` in `ui/Pages.kt` is the only screen for lost access. `FirestoreSessions.joinHousehold` is the only place where one household replaces another on the phone, and tells `HouseholdAccess` so.
- Firebase exceptions stop at the repositories. The view model sees `NoConnectionException`, `AccessLostException`, `StorageException`, `JoinException`, `RefusedException` and `NotNotedException`.
- `DogRecord` in `:domain` holds a dog with its weights and settings. `changeWeight` works out everything one weight change must store together, so never write a weight without it.
- `Weight.usedBefore` is only for the notice about changed food. `WeightChange.stored` fills it in, and nothing that works out food may read it.
- `DogRecord.plan(date)` is where every amount of food comes from. It is worked out on each phone and never stored, except as `planned` in the entry of a logged meal. `DogRecord.mealsOn` pairs the plan with what was logged.
- What a person types is a draft in `:domain` (`FoodDraft`, `MealSlotsDraft`, `AmountDraft`). What was shown when the form was opened only tells what the person changed. Every figure called "now", every estimate and every check comes from the record as it is now. If somebody else has changed the same thing meanwhile, the form says so and shows the new value before it saves.
- `Observed.expected` is what will be stored: the documents with `Unsettled.coming` laid on top. Forms, and what is worked out when something is saved, build on it. What the screens show, and all food, comes from `Observed.value`. Never show `expected` as stored, because the write may still fail.
- `Unsettled` is everything about what is on its way at one moment, and `expected`, `under` and `sent` always come from the same one (`Reading`, `untilConfirmed`). Never give them ways of their own to the page: a change made between the two would be compared with the old value and dropped. At the tap only the reader that knows a write says that it is on its way (`knows`), because a page puts several readers together. The others say so once it is noted. `OnItsWayTest` and `ChangedBackAtOnceTest` guard this.
- The ID of the form for a new dog or food, or of the dialog for a new weight, becomes the ID of what it adds, so that a form that comes back after it was saved can't add a second one. `closeIfAdded` in the view model then closes it.
- `AsksBeforeLeaving` in `ui/Leaving.kt` is the only place that asks before something typed is thrown away. Every form goes through `Form`, a dialog that can be stopped from saving through `FormDialog`, and other dialogs with fields through it directly. Hold the draft in `rememberTyped`, let it implement `Draft` in `:domain`, and pass on what somebody else has changed as `meanwhile`.
- `DogRecord.undoable` in `:domain` decides what has *Undo* on the thing itself, and which deleted weights and foods stay in place. Show it with `UndoButton`, which has the tap guard, because *Restore* comes where *Undo* was. Never offer undo of a weight from anything else, such as the last change on this phone: somebody may have corrected it since.
- `ChangedBy.kt` is the only place that says who changed what a form shows. `asItCame` gives what the typed values are compared with, so that a change that was never saved is stored with the next one. Whether it was lost is decided field by field, by whether the document is at a version in `Observed.under` with the same value there, never by which is older: a change made offline arrives late with an old time. The stamp alone is no proof either, because somebody else's field can be under an own stamp.
- `DogRecord.answer` in `WeightQuestion.kt` is the only place that takes an answer to a question about a weight, for Today and for the page for the dog. It gives null when the figures are no longer those that the person was shown, and then nothing may be stored. `QuestionMessage` in `ui` keeps a tap from answering another question than the one it was meant for.
- `Meal.status` is the only place that decides whether a meal is given, skipped, or logged by several. An answer to *same meal* or *fed twice* counts only while it covers exactly the entries that are there.
- `nextMeal`, `unlogged` and `lastFed` in `:domain` decide which meal stands out, whether it says *Not given yet* or *Not logged*, and when the dog was last fed. `LastFed.entry` is null while the logs don't say which one counts. Never pick one from `possible` instead.
- A `BodyCheck` is never in `DogRecord`, and nothing that works out food may read one. `BodyCheckRepository.observe` answers at once and never fails, so that it can't take the page for the dog down with it. Null means not read yet, or with `incomplete` that they can't be read, whatever the server says about them alone. Never show that as no checks.
- `lastTrip` in `:domain` decides when the dog was last out. A trip with a time that hasn't come makes the answer uncertain, and never counts as the last one. It is worked out in `ShownDay.at`, so that the time never stands still on an old page.
- `eventsFrom` in `data` answers at once and never fails, so that events never hold back the meals. Null means not read yet, or with `incomplete` that they can't be read, whatever the server says about them alone.
- `sleepNow` in `:domain` is the only place that decides whether the dog is asleep, since when, and when the logs aren't to be believed. It gets every type of event, because a walk after a nap began says that the nap may be over. Never pick one of several open naps, and never end one of `doubted` with the time now.
- `Events` holds what all types have in common for `TodayViewModel`, and `Trips`, `Treats`, `Naps` and `Exercises` what is their own. `TripActions` and the like are what the screens may do. `EventPage` is the page around each form, and `asKnown` says how certain a quick button is. All of them come from one read, `ShownDay.events`. `TodayViewModel.kinds` must know of every one, or the bar stays over its page. A new type of event needs a branch in `EventDocuments.kt`, `EventTexts.kt` and `WhatWas.kt`, a rule with its holes, and its name in `readTypes`. The compiler finds the first ones, because `EventDetails` is sealed.
- An `Exercise` is what is stored as `activity`. `Activity` in `logre.domain.dog` is how active the dog is, which decides food.
- A treat never changes a meal, *Last fed* or the plan, and nothing that works out food may read events. Only the setting `treatShare` makes the meals smaller, in `planDay`. `treatsOf` in `:domain` adds up a day's treats, only to show them. `perDay` in `ui` shows the kcal in the meals, without what is set aside.
- `atThisTime` in `TodayViewModel` is the only place that moves Today to a new day, or past the end of the night. Every page goes through it, also the one kept from before, because the reads may take long to answer. What depends on the date or the clock belongs in `shownDay` or `ShownDay.at`, never in a read. The marks on the other dogs are worked out there too, from `TodayPage.several`. `canBeGiven` in `:domain` decides whether a meal can be logged with one tap.
- `poorAppetite`, `recentChanges` and `yesterdaysMeals` in `:domain` are worked out from the record and the logs every time. Only what a person confirms is stored. The app never lowers the food by itself.
- `KnownChanges` in `:domain` decides what came late to this phone, and `StoredChanges` in `data` keeps it. `DogRecord.cameLate` is only for notices: `recentChanges` and `foodJustBefore` order what happened by `known`, and nothing that works out food may read it. Only `TodayViewModel` reads with `tells = true`, because the two days count from there. A new kind of document that can change the food must be in `DogRecord.changes()`.
- `FoodMix.changeOn(date)` in `FoodChanging.kt` is the only place that decides how far a food change has come. A new mix is built on `settledOn(today)`, which leaves out a change that is over, and what the dog gets on a day is `percentPerFood(date)`, never `parts`. The newest mix applies today and later. For a day that is over, use `planOfPast(date)`, which takes the mix from when that day ended.
- `needsAnswer` in `:domain` decides which of the other dogs are marked on Today. It asks about the same as `Messages` does for the dog that is shown, but only what somebody must answer.
- `foodJustBefore` in `EarlierFood.kt` is the only place that works out what the dog got before a change. It answers null when that isn't stored. Never guess instead.
- Every write goes through `NotedWrites`, which notes it in `SavedLogs` first and keeps the note until the document has been read back. A meal, an event or a body check that can't be noted is kept there too (`keepUnwritten`), so `LogKeeper` is the only place that says one of them wasn't saved. `UnsavedLog.kt` in `:domain` decides whether a write arrived and whether it may be sent again. `UnsavedLogs.next` decides what *Try again* does with it. A log keeps its old time until `stampedAnew`, right before it is sent, so that one that was stored after all is found. Only settle one through `answered`, which ignores an answer that came too late. `NotedWrite.beside` holds the weights and settings that a write was judged with as the phone knew them, and `isBeside` compares what they say, never their stamps. `OnlyNotedWritesTest` fails if a class writes around it. Transactions may, because they fail offline instead of queueing.
- What can never be read in the list of unsaved logs is an `UnknownLog`. It is kept as it was found, never sent, and only a person removes it. `Unsaved.isUnreadable` is another state, and goes away by itself. *Changing the format* in `docs/data-model.md` says what a change of `UnsavedLogsFile` needs.
- The phone's own copy includes changes that the server may refuse, so what it says is never proof of what the server had. `NotedWrite.earlier` holds the states the server may still be in.
- `ContactWatch` in `:domain` is the only place that decides whether Today is up to date. `Contacts.follow` feeds it, saves the time through `SavedContacts`, and reads everything again when the phone has slept. A new read that Today is built from must count in `TodayPage.contact`. Only the marks on the other dogs (`needsAnswer`) don't. Any other page opens with `keeps = false`, because its time would be too new for Today.
- `HouseholdAccess` is the only place that says this phone was removed. `LocalCopy` clears the times of last contact and then Firestore's cache on the strength of it, before Firestore is used in the next start.
- Everything saved for a restart goes through `savedValue` or `rememberSaved`. They drop state from another version of the app instead of crashing.

## Easy to get wrong

- A meal is one document, `{date}_{slotId}`, with one entry per person. The date is the household's, not the phone's. Log only your own entry, with `mergeFieldPaths`. A plain `set` would erase the other person's entry.
- `MealRepository.log` replaces your whole entry. To correct, undo or note something, use `correct`, which writes only the changed fields and also works on somebody else's entry.
- An offline write doesn't return until the server answers. Never make the screen wait for it. Where failing is better than queueing, as when founding, use a transaction.
- Food, mix or meals missing from the phone may still be on the server. Never ask for them to be entered while the read is not current.
- `Settings.mealSlots` are the meals as they were when the household's day began. `savedMealSlots` are the newest. The first ones apply at once.
- Offline, a cached meal can look like nobody fed the dog. Show when it wasn't read from the server.
- Firestore says `isFromCache = false` for up to a minute after a connection has died, and after the phone has slept. Never use the time now as the time of last contact. `ContactWatch.NOTICED_WITHIN` allows for it.
- `waitForPendingWrites` also succeeds when the server refuses the write. `TwoPhonesTest` proves it.
- Nothing that comes and goes while the app is open may move the meals. Otherwise a person logs the wrong meal. A new message on Today goes in `MessageList`, under the meals, and is counted in `Messages`, so that `MessageSign` above the meals tells about it. The sign, the status line and a meal card always take the same space, through `KeepsHeight`. A new text in one of them must also be among its alternatives (`allStatuses`, `allContactTexts`, `AllLabels`), and what has no longest text, such as a name or a food somebody typed, is shortened. What still moves them: a meal that several have logged, a new plan or person, and the end of the night, when yesterday's meals go away. `StillMealsTest` and `MealsOnAPhoneTest` compare where the buttons are.
- Some things still move the meals or change their buttons, such as a log from another phone. A card in the list on Today, and a form or dialog that opens from it, therefore needs `ignoresTapsForOthers`. It drops taps for a moment after what it guards has appeared, moved or changed. Give it everything that decides which buttons there are. Clicks from a test rule never meet it, because they carry the clock of the test. Use real touches as in `TapGuardTest`.
- In a `FormPage`, *Save* moves with the keyboard, and a tap could hit what took its place. A new part that changes something therefore needs `ignoresTapsWhenKeyboardMoves` before its `clickable` or `toggleable`. It does nothing outside a form. Leave it off text fields. `FormTapTest` goes through the parts.
- A household and its first member are created together, and the dog in a later write, because the rules only see the membership once it is stored.
- Two quick taps are two writes, and the second is made before the first shows. Work out what is saved from `expected`, never from the record on the screen. `FastAndSlowTest` and `SavedTwiceTest` compare quick taps with slow ones, and `LateChangesTest` lets a change from another phone arrive in between. Add new changes of the dog, its weights or its food to `Tapping`.
- An invite code opens the household for anyone. Keep it as `InviteCode`, which hides itself, never as text in an exception or in saved state on the phone that made it. Read invites only in transactions: a listener that is refused writes the path, and so the code, to the log.
- Firestore's `snapshots()` ends with a `CancellationException` when the server says no, with the reason inside. Read through `observe`, which unwraps it. Otherwise lost access is never noticed.
- A tap returns before its write has been noted. An Android test that reads what was stored after a tap must use `Phone.stored`, or call `waitUntilConfirmed` first.
- The auth emulator closes a connection that has been idle for 6 s, and a sign-in on its way just then fails with `unexpected end of stream`. Set up phones in tests with `phones.start`, the only place that signs in again, and only on that error.
- Read the time from `AppClock`, also in Android tests, unless a test sets the time itself. Java that works on a computer can fail on a phone: `Clock.tick` with microseconds crashed joining.
- Robolectric only measures text when `robolectric.properties` says `graphicsMode=NATIVE`. Without it every letter is one pixel wide, nothing wraps, and tests of large text pass whatever the screen does. `ScreenTestSetupTest` guards this, the size of the screen and the clock. When a screen test is moved from a phone, break the screen and see it fail.
- WorkManager stores the full name of `ConfirmWorker`. Once the app is in real use, moving or renaming it needs its own handling and test.
- AGP 9 has Kotlin built in. Don't apply `org.jetbrains.kotlin.android`.
- Every text needs both `values/` and `values-nb/`. A missing one fails lint.
- `logre.applicationId` can never change. To try a release build on a device, use another ID and a throw-away key, never the real ID: Google may record which key an ID was first seen with.
- Never run `firebase deploy` directly. In a project without a database it makes one in the USA, for good. `npm run rules:deploy` checks first. Only Martin runs it.
- Dogs are entered in the app. No real dog's data in code, tests or docs.
