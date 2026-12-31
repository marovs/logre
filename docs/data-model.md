# Logre: data model

The detailed design behind the data model section of [plan.md](plan.md). Where they differ, this document applies.

## Principles

1. **Store what happened and what people decided. Calculate everything else.** Today's grams, held weights and "logged by both" are worked out by each phone from the same data, so phones that have synced agree.
2. **Two people's work never shares a field.** Firestore keeps the last write to a field, so anything two people can do at once gets its own document or its own map entry.
3. **Nothing is deleted.** Deleting sets `deletedAt`, and undo clears it. History stays complete.
4. **The server checks who and what shape. The app checks sense.** Rules decide membership, authorship and value ranges. "Is this weight a typo?" needs history and is the app's job.

## What changed from the plan

| Plan | Now | Why |
|---|---|---|
| A weight is stored as accepted or waiting | Only a person's decision is stored. Whether one is needed is calculated | The phone logging a weight may not know about the latest one (example 2) |
| Food split and food change are separate settings | One setting, `foodMix` | Separately, starting a change and editing the split could combine into a mix nobody chose |
| Percentage adjustment and pinned amount are separate settings | One setting, `amount` | Otherwise both could be active, with no answer to which one counts |
| The sync job waits for pending writes | It also reads the data back from the server | Waiting reports success even when the server rejected the write |
| The new member record points to the replaced phone | Removing the old phone and making the invite is one step | The new phone is not a member yet, so it can't change the old record |

## Types

- **Weights and food** are whole grams, and energy is whole kcal. No decimals, so no rounding differences between phones.
- **Moments** are timestamps. **Days** are text, `2026-12-28`, in the household's time zone.
- **IDs** are random, except for meals and doses.
- **Common fields** on households, dogs and everything inside a dog except meals and doses: `createdBy`, `createdAt`, `updatedBy`, `updatedAt`, and `deletedAt` when deleted. Times come from the phone, so logging works offline.

## Documents

"?" marks an optional field.

### `households/{id}`

| Field | Type | Notes |
|---|---|---|
| `name`, `timeZone` | text | Time zone such as `Europe/Oslo` |
| `schemaVersion` | whole number | 1. Nobody can change it, and the app never reads it |
| `minAppVersion` | whole number | Can only go up. See *When an app is too old* |

### `households/{id}/members/{uid}`

| Field | Type | Notes |
|---|---|---|
| `name` | text | Only you can change yours |
| `status` | `active` or `removed` | |
| `joinedAt` | timestamp | |
| `inviteCode`? | text | The code they last came in with. Missing for a founder who never left |
| `removedBy`?, `removedAt`? | | |

**You can't remove yourself.** That guarantees that somebody is always left in the household. If two people remove each other at the same time, the first to reach the server wins.

### `invites/{code}`

`householdId`, `householdName`, `createdBy`, `makerCode`?, `expiresAt` (at most 24 hours ahead), `usedBy`?, `usedAt`?. The code is 12 characters without I, L, O and U, which are easy to misread. The app makes invites that last 12 hours, so that a phone whose clock is some hours ahead isn't refused. An invite can't be taken back, only expire or be used. Removing the person who made it also stops it, for good: `makerCode` is the maker's own `inviteCode` when the invite was made, missing if the maker has none, and the invite only works while the two are the same. Everyone who comes back has a new one.

Anyone with the code gets in, so it is kept in memory only, copied only when asked for, hidden from the recent apps, and read only in transactions, which leave no trace in the log or in Firestore's copy on the phone.

### Getting a household

- **Founding or joining is a choice**, and only one of them runs at a time. A founding that nobody waits for any more is not taken into use, so the person can join instead. The app never finishes it without a tap. At the next start it shows the form with the name filled in, and the person can go back and join instead. The household it may have created is empty and stays unused.
- **Joining again is safe.** If the answer was lost but the phone got in, the same code or a new one finds that out, and a new one is not spent.
- **A phone that has a household can't join another one**, because that would hide what is there. The invite is not used. It can when it has lost access: it was removed, or Android has lost its identity. Whoever is in the wrong household, or wants a new one, must clear the app's data. The app says so, and that anything not sent is lost.
- **An identity lost before the first household was finished** starts over with a new one, because nothing can have been stored yet.
- **A full phone** fails before the invite is used, and is told that it is full, not that access is lost.

### Damaged settings

The phone keeps its settings in one file, `settings`, and a copy of all of them in `settings-copy`. Neither leaves the phone. The copy is written after every change, and when the settings are read. The settings are damaged when the file can't be read, or when it has no household and the copy has one. A file that was cut to nothing or is gone is read as empty without any error, so without the copy the phone would look new.

| In the settings | With the copy | When both are damaged |
|---|---|---|
| Which household, and as whom | Comes back | Lost. A new invite is needed |
| A founding or joining under way | Comes back | Lost. A household that was created but not taken into use stays unused, and the invite code is typed again |
| Closed notices about food | Come back | Those from the last two days are shown again |
| `minAppVersion`, as last heard | Comes back | Read again from the household after joining |

- **Nothing is replaced before the person taps.** Until then the app doesn't write to the settings, and says that they are damaged, not that the phone is full. If the phone is too full to replace them, it says so then.
- **What was logged is in other files.** The list of unsent logs, the sign-in and Firestore's copy aren't touched. Logs are still sent while the page about the damage is shown, and after a new start.
- **The household can't be found from the sign-in alone.** The rules let a member read their own record only when the household's ID is known. Allowing a search would open more to everyone, so the ID is kept twice on the phone instead.
- **With a new invite, the phone gets back in as the same person,** as long as Firebase still has the sign-in. The invite isn't spent. If nobody else was in the household, it can't be opened again.

### `dogs/{id}`

`name`, `birthDate` (day), `sex`, `breed`? (free text, never used in calculations).

Everything below lives inside a dog.

### `weights/{id}`

| Field | Type | Notes |
|---|---|---|
| `grams` | 50 to 120,000 | |
| `measuredAt` | timestamp | Not in the future |
| `decision`? | `use` (yes or no), `grams`, `by`, `at` | Counts only while `grams` matches, so correcting the weight cancels an old decision. `by` must be the person who writes it |
| `usedBefore`? | list of up to five: `grams`?, `by`, `at` | Only for the notice about changed food, never for the food itself. See below |

`usedBefore` says which weight was in use just before a change of this one, on the phone that made the change. It is written with every change of a weight.

- A change that gives another weight in use adds an entry with who made it and when. `grams` is missing when no weight was in use.
- A change that doesn't leaves the list as it is, so that the notice about an earlier change stays, with the right name. A new weight then gets an empty list.
- Entries older than two days are left out when a new one is added. Of more than five, the first and the latest four are kept.
- When one change writes two weights, both get the same entry, and the household gets one notice.
- A list that is missing or can't be read means that nobody knows. That is not the same as an empty one. The weight itself is still used.

### `foods/{id}`

| Field | Type | Notes |
|---|---|---|
| `name`, `kind` | text, `dry` or `wet` | |
| `kcalPerKg` | 100 to 9,000 | The app asks about unlikely values, such as 380 for dry food |
| `bag`? | `gramsPerDay`, `dogGrams`, `readOn` | What the bag said, for which weight, and when. The app asks for a new reading when the dog's weight has moved more than 10%, and for a puppy after four weeks. If the bag still says the same, a person can confirm it, and that only changes `readOn` |

The first food becomes the whole mix in the same write, because there is nothing to choose. After that, adding a food changes no amounts until someone changes the shares. The app doesn't offer to delete a food that the mix uses. During a food change that is both foods. A food that yesterday's meals were planned with stays until the next day, because they can be given at night.

### `settings/{id}`

`kind`, `value`, `effectiveFrom`. A setting is never edited. A change is a new document, so the history shows who changed what.

| `kind` | `value` |
|---|---|
| `adultWeight` | `lowGrams`, `highGrams`. Saving the same range again counts as the monthly review |
| `lifeStage` | `puppy`, or `adult` with `targetGrams` and `activity` (`low`, `moderate`, `highImpact`) |
| `amount` | `calculated` with `percent` (−10 is ten percent less), or `pinned` with `dailyKcal` |
| `foodMix` | `parts`: `foodId`, `percent` of kcal, and `change`? |
| `mealSlots` | `slots`: `slotId`, `time` (`17:00`), `percent`, and either `usual` (`breakfast`, `lunch`, `dinner`, `supper`) or `name` |
| `treatShare` | `percent`, 0 to 50 |

A slot keeps its `slotId` when its name, time or share changes, so logs from before the change still belong to it.

A `change` is `toFoodId`, `startsOn`, `days` and `fromPercent`. Pausing saves a new mix with `holdPercent` instead, and resuming continues from there. Everything about a food change is in this one setting, so of two phones that change it offline, the newest applies as a whole.

| What a person does | What is stored | Food today |
|---|---|---|
| Starts a change of 2 to 30 days, from today or up to 30 days ahead | `change` on the part with the old food | The same, unless it starts today |
| Pauses | `holdPercent` with today's share | The same, within one percent |
| Resumes, or changes the number of days, 1 to 30 | A new `change` from tomorrow, with today's share as `fromPercent` | The same, within one percent |
| Cancels before it has begun | The mix without `change` | The same |
| Stops | Only the old food, or only the new one, as the person chose | Changes at once |

- `fromPercent` and `holdPercent` are whole percent, rounded up, so the share of the new food never goes down. That can move a few grams today, so the page shows today's grams with a pause above the button, and the form shows them for another number of days. A share that would be rounded up to 100 can only be stopped. It ends by itself the next day.
- The step follows the household's date, never the time of the tap. A tap while the date changes is not saved, because another day was shown.
- For a day that is over, the mix in force is the one from when that day ended, also for shares that somebody changed by hand. A change after midnight therefore never rewrites yesterday's dinner. A change that was made yesterday without a connection counts for yesterday when it arrives. The newest mix applies from today on.
- There is one food change at a time. No number of days is suggested.
- Nothing can be started or resumed until the grams of every day can be shown. A stop is always possible, because it may be what makes the food possible to calculate again. A food that is deleted or can't be read can't be chosen, and the page says so.
- Changing the shares during a food change keeps it, within the share of the old food. If the old food no longer has a share, the change ends. The form says which. The next save leaves out a change that is over. When the change is over while the form is open, the share typed for the old food no longer means both, so the form says so and shows the shares now before it saves.

### `meals/{date}_{slotId}`

| Field | Type | Notes |
|---|---|---|
| `date`, `slotId` | | Must match the ID |
| `entries` | one per person | See below |
| `resolution`? | `answer` (`same` or `twice`), `covers`, `by`, `at` | `covers` lists each entry that was given, as its key (`by`) and `loggedAt`. The answer counts only while it lists exactly those that are current |
| `updatedBy`, `updatedAt` | | |

Each entry holds:

| Field | Notes |
|---|---|
| `by`, `loggedAt` | Who logged it, and when |
| `doneBy` | Who did it. Usually the same person |
| `state`, `at` | `given` or `skipped`, and when |
| `foods` | List of `foodId`, `name`, `grams` and `kcalPerKg`, as given. Missing when nobody knows how much, as in the first version's entries |
| `planned`? | `foods` in the same shape, `slot` (`usual` or `name`), `dailyKcal`, `weightGrams`?, `settings` (each `kind` and `value`) and `calculator` at that moment. Missing when nothing was calculated |
| `eatenPercent`? | 0 to 100. How much of `foods` the dog ate. Anyone may note it on any entry. Missing means that nobody noted anything, and then all of it counts as eaten |
| `note`?, `deletedAt`? | |

The app asks *same meal* or *fed twice* when two or more current entries are given. A skipped entry beside one that was given asks nothing, because the dog was fed. Logging again changes `loggedAt`, so the question comes back. A correction doesn't.

*Same meal* counts the earliest entry. The card shows the time and amounts of the other one too, because a later correction can contradict the answer. A note about leftovers counts whichever entry it is on. If two notes differ, the higher one counts. Unanswered questions from earlier days stay openly on Today, with their date, as long as Today reads that day. So do answered ones, behind *Show earlier meals*, so that the answer can be changed. More food at the same meal by the same person is logged as an extra.

### `events/{id}`

`type`, `startedAt`, `endedAt`?, `doneBy`, `note`?, `details`.

| `type` | `details` |
|---|---|
| `toilet` | `pee`, `poop`, `accident` (yes or no), `stool`? (`firm`, `soft`, `loose`). Both `pee` and `poop` can be no: went out, nothing happened |
| `sleep` | Empty. No `endedAt` means that nobody has ended it |
| `activity` | `kind`: `walk`, `play`, `training`, `other`. No `endedAt` means that nobody said when it was over |
| `extra` | `name`, `kcal`, and `foodId`? with `grams`? |

Only `sleep` and `activity` can have `endedAt`. It is never before `startedAt`, and at most a day ahead of the server, like `startedAt`.

`readTypes` in `EventDocuments.kt` says which types an app reads. It leaves the others alone, so that a newer app in the household doesn't make it say that it can't read them. An app from before sleep and activity therefore goes on as before.

- **The last trip** is the one with the newest `startedAt`, whoever logged it and whenever. When nothing happened on it, the app also says when something last did. A deleted one doesn't count.
- **A time that hasn't come** is never the last trip. Up to 5 minutes ahead is taken for the difference between two clocks, and counts as now. After that, Today says that a trip is logged for later, and that what it shows is only the last it knows of. When that time comes, the trip counts as any other: nothing stored tells that the clock of the phone that logged it was ahead.
- **Two people who log the same trip** make two events, and both stay in the list. The last trip is still right, and one of them can be undone. The app doesn't guess that two are one, because a dog can be out twice in ten minutes.
- **A correction** writes only what differs. When what happened is changed, all of `details` is written, because an accident and how the stool looked belong to that answer. If somebody else has changed the answer too, *Save anyway* stores all of yours. What still can't be true, such as an accident where nothing happened, is left out when it is read, so every phone shows the same.
- **An event that was deleted** can be restored for two days from Today.

- **Whether the dog is asleep** is worked out by `sleepNow` in `:domain`, and never stored. A nap that has begun and isn't ended goes on. With none, the dog has been awake since the latest `endedAt` of any nap. Not since the end of the nap that began last, because naps can overlap and be logged late.
- **Two open naps** are never taken for one. Today says that there are two and when each began, and each is ended or deleted by itself.
- **The logs are believed for twelve hours.** Somebody may have forgotten to end a nap or to log the next one. After twelve hours Today says that the nap has no end and that the dog may be awake, or only when the last nap ended. The same goes for an open nap at once, when a trip, a treat, an activity or the end of another nap is logged more than 5 minutes after it began. Meals aren't looked at. Twelve hours is about the logs, and says nothing about how much a dog should sleep.
- **A nap that nobody ended leaves Today** when it began before the three days that Today reads, as trips do.
- **A start or an end that hasn't come** is treated as for trips: up to 5 minutes ahead counts as now. After that Today says that what it shows is only the last it knows of. A start ahead is no nap yet, and an end ahead means that the nap goes on.
- **To end a nap** writes only `endedAt`, and never a time before the start, because the phone that started it can have a clock that is ahead. One tap only ends a nap that is believed to go on. For the others a person must say when it ended, and the page suggests nothing that can be saved. Otherwise a forgotten nap would last for days, and the dog would have been awake since now. A nap that this phone knows somebody has ended keeps its end.
- **The start and the end are corrected each by itself,** so a start from one and an end from another both apply. If they don't fit together, *Save anyway* stores both times as they are in the form. When the phone doesn't know about the other's change, the server refuses the later one, and it is in the list of what wasn't saved.
- **The last activity** is the one that was over last, counted from `endedAt`, or from `startedAt` when it has no end.
- **How long something lasted** is the time between the two moments, so a night when the clock is changed is an hour shorter or longer. When a typed end comes twice that night, it is the first one after the start.
- **Sleep and activity never touch the food,** and nothing that works out food may read them.

- **A treat** (`extra`) is anything the dog got besides its meals. `kcal` is what that portion had. For one of the dog's own foods, `foodId` and `grams` come together, the app works out `kcal` from the food as it is then, and `name` is the food's name at that time. A later change of the food changes no treat that is logged already, but the next one gets the new energy, also when it is given again with one tap.
- **A treat never touches the food.** It isn't a meal, isn't in *Last fed*, and is never given to `planDay`. Two phones therefore show the same grams whether or not they have seen each other's treats. Only `treatShare` makes the meals smaller, by exactly that share of the day's kcal.
- **What was given is one answer.** A correction of any of the four fields writes all of them, so two corrections never mix a name from one with the energy of the other.
- **The day a treat counts for** is the household's date of `startedAt`. Today adds up `kcal` for that date and compares with the share in force. While a treat is logged for more than 5 minutes ahead, whatever the date, the sum is only the last known, and Today says which time to check.

### `bodyChecks/{id}`

`score` (1 to 9), `checkedAt`, `note`?.

- **A body check never changes the food.** It is read by itself, beside `DogRecord` and never in it, and nothing that works out food may use it.
- When it can't be read, only its own page says so. The dog, the weights and the food are shown as usual.
- It is never corrected, because it says what somebody felt that day. One that was entered wrong is deleted, and a new one is made. A deleted one can be restored where it was for two days, and under *Show deleted* after that.
- `checkedAt` is the time of the tap when the check is from today, and otherwise noon on the chosen day in the household's time zone. The latest `checkedAt` is the one that counts.

### `health/{id}` and `doses/{healthId}_{date}_{slotId}`

- Health: `type` (`vaccine`, `medicine`, `vetVisit`), `name`, `dueOn`?, `doneOn`?, `note`?, `schedule`?.
- A schedule holds the vet's instructions as text, times, and first and last day. Logre never calculates a dose.
- Doses work exactly like meals, including "given twice".
- **Reviewed again before step 10**, when we know what the vet's papers look like.

### Only on the phone

Household ID and time zone, which app the household asks for, whether it was founded or joined, the name last entered, reminder choices, quiet hours, scheduled alarms, the list of unconfirmed logs, which notices about changed food have been closed, which changes of each dog the phone has had and when late ones came (see *What changed*), and when Today last had contact with the server (see *When the phone may be behind*).

## How a phone works out the plan

**1. The weight to use.** Go through the weights by `measuredAt`, skipping deleted ones, starting with nothing:
- decision is yes: use it
- decision is no: skip it
- no decision, and entered (`createdAt`) after a weight that was measured later: hold it as history until someone says yes to it. A later weight that is deleted or refused doesn't count, so deleting or refusing one can let this weight in. See *Keeping the weight in use* below
- no decision, and nothing is in use yet: use it if it is within 15 percentage points of the growth area, otherwise hold it and ask
- no decision, puppy, lower than the weight in use: **hold it**. Ask for a decision if it is more than 2% lower
- no decision, and the gain is more than 15 percentage points above the growth expected since the weight in use: hold it and ask. A small gain is used, because holding it would feed a slow-growing puppy too little
- otherwise: use it

Percentage points are of the adult weight: the middle of the range for a gain. For the first weight, the lower limit uses `lowGrams` and the upper `highGrams`. Today's adult range and life stage judge the whole history, so correcting a mistyped range also corrects what was held because of it. Changing the range can hold a weight that was in use, too, and the plan then follows an older weight until someone answers. The growth curve keeps its week 8 and week 52 values outside that time.

**Keeping the weight in use.** Changing one weight can change how the others are judged. If a change to a weight that is *not* in use would leave a puppy with a lower weight in use, or none, the app stores `decision` yes on the weight that was in use, in the same write. The food then stays where it was. `weightToConfirm` in `:domain` finds that weight and says whether to ask about it.
- If the weight that was in use would now need a decision, the app also asks about it at once. No answer keeps it.
- A change that raises the weight in use goes through.
- Changing the weight that is in use, saying yes to a lower one, moving an approved one to a later day, or restoring an approved one is a person's own choice. It takes effect, with old and new grams shown.
- The same check runs when a weight is logged. It only matters if a phone's clock is wrong.

Two offline phones can still lower the weight in use when they sync: by logging contradicting weights, or when one corrects an old weight and the other logs the newest. The app then asks.

The question is on Today and on the page for the dog, and an answer stores the same from both. It counts only for the figures that were shown: the weight, the one in use, and why the app asks. When one of them has changed, or somebody else has answered, nothing is stored. The page says that it wasn't saved, and shows the question as it is now, if there still is one. The same answer twice by the same person, such as with two quick taps, counts once and tells nothing. What Today says after a no is under *What changed* below.

**Asking about the adult weight.** For a puppy, `adultWeightQuestions` in `:domain` asks when a calendar month has passed since the range was saved, when a weight in use leaves the growth area, and when one passes 90% of the middle of the range before the first birthday. Saving a range, also the same one, answers all three. The last two come back when the dog has been inside the area, or below the limit, and leaves it again, or when the weight that raised the question is changed. Going straight from above the area to below it, or the other way, also counts as leaving it. Below 8 weeks there is no curve to compare with.

Three limits are accepted for v1:

- "Still right" is stamped with the phone's clock. While that clock is behind the one that saved the range or the weight, the question stays.
- "Still right" tapped offline can put back a range that someone else just changed. The newest wins. The question shows when the range was last saved.
- An answer given before an older offline weight arrives also counts for that weight.

**2. The settings.** For each kind, the newest `effectiveFrom` that isn't deleted. Meal slots are read as they were at midnight, so a new schedule starts the next day. The food mix for a day that is over is the one from when that day ended. A new dog's first slots apply at once. Without a setting, the amount is calculated with 0%, and the treat share is 0%. Adult range and life stage are required when adding a dog. Foods, food mix and meal slots are entered right after, and until then Today says what is missing.

**3. Kcal, foods and meals** as described in the plan.
- **When it stops.** In the puppy stage, nothing is calculated while the dog weighs more than `highGrams`, until the range covers it. Saving the same range again is not enough. It also stops when the estimate is lower than for a low-activity adult of the same weight, which happens only when the range is wide. The app then asks for a narrower one.
- These checks look at the estimate before the percentage. Ten percent less is always ten percent less, never "not calculated".
- A pinned amount needs no estimate, so it works while the calculation is stopped. The treat share is taken from it too.
- On day *d* of a food change, the new food's share is `fromPercent` + (100 − `fromPercent`) × *d* / `days`.
- A deleted food that the mix still needs gives "not calculated". So does an amount so small that a meal would be 0 g, and anything about the dog that this version of the app can't read.
- The app asks before it stores an amount more than 30% from the estimate, or a pinned one when there is no estimate to compare with.
- The app asks before it stores a treat share over 10%, and the answer counts for that very number. It refuses a share or an amount that would leave a meal with 0 g today or tomorrow, which is when new meals begin. Before it is saved, the form shows today's grams and the grams after the change.

Ties go to the newest `createdAt`, then the ID.

**4. When the dog eats less than planned.** `poorAppetite` in `:domain` compares what was eaten with what was planned over the last five days before today. Nothing is stored until a person confirms, and then it is an ordinary `amount`.
- What was left is measured against the food that was planned for that day: the kcal of the day, less what was set aside for treats when the meal was logged. The meal has both stored in `planned`, so a share that is changed later doesn't change what was left. A meal that is unlogged, skipped, without a note, without amounts, or with a plan more than 10% from today's kcal counts as eaten.
- When less than planned was given, only what stayed in the bowl counts, not what was never served. When more was given, what the dog ate beyond the plan makes up for leftovers of the same meal.
- A whole day counts as eaten when a meal is logged by several without an answer, was answered as *fed twice*, or can't be read. Leaving it out would make the poor days weigh too much. A day is left out only when nothing usable is logged.
- A day is poor when at least 10% was left. The app proposes the matching amount after three poor days, if at least 10% was left of all counted days together. 50 of 500 kcal left gives 10% less than now.
- Only days after the amount or life stage was last changed, or a food in use was corrected, count. Otherwise the same leftovers would lower the food twice. The food mix and the treat share are not among them: the advice about the vet must not go away because somebody pauses or plans a food change, or sets something aside for treats. They only hold back the suggestion of less food, as below. Declining saves the same amount again, which starts the count over.
- No smaller amount is offered in the cases below. The app then gives each reason that applies (`NoLessFood`) and says to talk to a vet.
  - More than 30% was left on average on the poor days alone. Days when the dog ate well must not hide that it suddenly leaves half. The size of a suggestion still uses all counted days.
  - The result would be more than 30% from the estimate, there is no estimate, or a meal would be 0 g. The kcal in the meals, after what is set aside for treats, must not be more than 30% below the estimate either.
  - There are fewer than three poor days since the treat share was last saved, or one of the counted days had a meal planned with another share than now.
  - There are fewer than three poor days since the food mix was last saved, also when only the coming days changed.
  - The shares of the foods have changed on one of the last five days before today, or today. That covers a food change, for five full days after the last day the shares changed, also when it was paused or stopped, and shares that somebody changed by hand. Five days is what the comparison looks back on, so all of them are then with the same food. The app doesn't claim that the leftovers come from the change, and the advice about the vet is the same.
  - A weight waits for an answer.
  - A puppy's newest weight that nobody has refused is lower than an earlier accepted one, also when the difference is too small to ask about.
  - The weight in use is below what a puppy is expected to weigh *today*, not on the day it was weighed. Before week 8 there is no curve, so nothing is offered.
  - An adult dog's newest weight is below its target.
  - The newest weight is more than 30 days old.
  - The amount in force is lower than calculated or than an earlier amount, and the dog hasn't been weighed since it was set.

**5. What changed.** For two days, Today shows what gave the dog other grams, who did it, and the day and time it was done. It also tells about a no to a weight that waited. `recentChanges` works this out.
- **A setting:** by taking that one change back and calculating again. With several changes at once the dog may never have got those grams, so the label is *without this change*. Undo sets or removes `deletedAt`. A value that a later setting replaced is not told about by itself, but the line about the food before all of it goes back past it.
- **A food change** is told about once, when somebody starts, pauses, resumes or stops it. The daily step is part of it and gives no notice. What only changes the days to come is told about at once as *The food for the coming days has changed*, with undo, and not again when it begins. The food before a change is what the dog got that day, never today's step. Whatever puts an end to a change that isn't over says so by name: a stop, a cancel, shares by hand, or a change from a phone that didn't know about it.
- **A setting that was saved again:** when the food is the same with and without it, because somebody has saved the same value or another one that gives the same grams, the first change is still told about, with who made it. The label is then *before this change*, and the food is what the dog really got just before it, never a calculation with today's weight. When that isn't stored, the notice says so instead. The second save gives no notice. The same goes for meals that start tomorrow.
- **Undo of a setting** is offered only when it is worked out that it gives the food in the notice, as the record is now. So the first of two equal settings has none. A food change that was stopped, paused, slowed down or taken back is brought back only until its next step, normally the same day. Later it would have come further, and the dog would jump over the steps between. Then somebody starts a new change instead.
- **Changes of different kinds that hide each other:** an amount fixed at what a new weight just gave makes both look as if they changed nothing. When nothing else would be told about and the food is another than it was, the latest change that brought it to what it is now is told about, with what the dog got before it, and without Undo.
- **A change that came late** is one that somebody else made on a phone without a connection, and that reaches this phone a day or more after it was made. It is told about for two days from when it came, and not from when it was made. The notice then also says when it was made and when it came, so that nobody takes it for a change from today.
  - Each phone remembers which changes it has had (`KnownChanges` in `:domain`). What isn't among them is new to it. When something new is at least 24 hours old, or older than what came late before it, everything new from others at that moment came late together. A newer change that isn't late by itself could otherwise be compared with food that this phone never showed.
  - Nothing about it is in the stored documents. A server time in them wouldn't help the phone that was itself away, and would change the rules and every document.
  - What comes together, or within a minute, counts as one step. Nothing is said about the food between, because this phone never showed it. Of the weights that came late together only the newest is told about, with what the dog got here before all of them. The phone remembers which weight it used before each step, because the phone that made the change may have used another.
  - The order of the notices follows when this phone got the changes. The food never does: `effectiveFrom` still decides which setting wins, and nothing that works out food reads what came late.
  - **A new or reinstalled phone,** one that was cleared, and one that can't read what it remembered tell about nothing late. They begin with what the server answers first. Until then nothing is noted, because a copy may be old. The same goes for the first start after the update that brought this.
  - What the phone's own person did is never late, also when it was sent days later.
  - Only Today notes what is new, for the dog it shows. A change of another dog counts from when that dog is shown. The pages for the dog and the food read it, so that *Undo* there says the same.
  - When this phone's clock was ahead and has been put right, a time of arrival that hasn't come is moved to now. While a clock is wrong by more than a day, a change can be called late when it isn't, or the other way around. It is told about all the same.
  - New meals of the day are not told about, late or not.
- **A plan that starts again** is told about, without old grams or Undo. The first settings of a new dog are not.
- **When it isn't stored what the food was,** and nothing else would be told about, the notice says that a setting was changed and that nobody knows what the dog got before. That happens when an old weight and the adult weight or life stage have both changed, or a setting was taken back and restored. Now and then the food was the same all along. Telling once too often is better than silence. It asks people to check the amounts only when there are any.
- **Grams are stated as a fact only when the dog got them.** *Without this change* is a calculation, and says so. When it isn't certain that the food has changed, the title says that a setting has changed, not the food. When it is certain that it hasn't, there is no notice. An earlier change also gets the weaker title when a food in use is renamed.
- **A food that is corrected, renamed or deleted** makes what the dog got before unknown only if it was in the mix then.
- **A setting taken back or restored more than once in two days:** only the last time is stored, so the line about the food before can be wrong. There is still a notice. This is accepted, because it takes three changes of the same setting.
- **A weight:** by calculating with the weight in `usedBefore`, and today's settings, beside the one in use now. There is no notice about food when the grams are the same, such as for a corrected weight that nothing depends on, or a yes that only keeps the food as it is.
- **A no to a weight that waited:** changes no food, but Today says that the weight isn't used, which one is, and who said no. It is worked out from `decision`, so everybody in the household sees it. After a no to a lower weight, it repeats the advice to weigh again and contact a vet.
  - It is there for two days after the no (`decision.at`), so an older no is never told about. It goes away before that when the app would no longer ask about the weight without the no: a newer weight is used or waits, the weight was corrected, deleted or approved, or the adult weight or life stage has changed so that it needs no answer.
  - Undo removes `decision`, and the same question is back. It never says yes. It is offered only when it changes neither the weight in use nor another weight. Otherwise the notice leads to the dog.
  - A no that changed the food is told about once, as a change of food. When that was a no to a lower weight, that notice has the same advice.
  - The list of weights has no Undo for it. There the status says that the weight is marked as wrong, and *Use this weight* is in its menu.
- **A change that was taken back:** when a later change of the same weight puts the weight in use back to what it was, the changes between are not told about again. Examples are a mistyped weight that was deleted, and a no that got a yes. The change that put it back is still told about. A new weight that was deleted is not told about as new either, also when another weight was logged in between. If the food is another than two days ago, there is at least one notice, so such a change is told about when nothing else would be. One example is a weight that two people logged, where the first is deleted. The one exception is more than five changes of one weight, below.
- **More than five changes of one weight in two days** that each gave another weight in use: the list keeps the first and the latest four. The app can then tell about a change that was taken back. When the first one turns two days old, the one after it may be gone, so the food can also be another than two days ago without a notice. Both are accepted, because it takes so many changes of the same weight.
- **A weight without `usedBefore`:** the notice says that a weight was changed, without old grams, Undo, or a claim that the food changed.
- **Undo of a weight** is offered for one that was logged, deleted or refused, when that is the last thing that happened to it. The app first works out that it puts back the weight that was in use before, as the record is now. A newer weight can make that impossible. It never gives another weight a yes. It gives the refused weight its yes back only when that weight itself comes into use, and no other weight has been changed since. A corrected weight has no Undo, because its own old figure isn't stored. A restored one looks the same as a corrected one, so it has none either. A new weight that changed no amounts isn't told about on Today, but has Undo in the list of weights by the same rule. It has none there when no weight was in use before it, because the food would be left without one.
- **Before all of it:** with several changes, `foodsBefore` adds one line with what the dog got before the first of them. It starts from changes of weight that are not told about, when they came just before, so that a deleted mistake never looks like the food the dog used to get. It doesn't go back past a notice that the person has closed. It does the same for settings. With only one notice, the line is there only when it says something that the notice doesn't. The line is left out when it isn't stored what the food was: when a food that was in the mix has been corrected since, when a changed weight has no `usedBefore`, when an old weight was changed after the adult weight or life stage, or when a restored setting may or may not have been there.

Which notices a person has closed is kept on the phone. A full phone can't save it. The notice then stays closed until the app is started again, or for good if a later one can be saved. Two phones that change weights offline at the same time each note what they saw, so a notice can then be missing or have the wrong old grams. The same goes for what the dog got before a setting when the clock of one phone is hours wrong, because the order comes from the clocks. The food is right all the same.

**6. Around midnight.** Until 04:00 on the household's clock, Today also shows yesterday's meals that nobody has logged. *Given* on a meal that is also missing from yesterday asks which day is meant. The answer keeps the time of the tap, and the question is dropped when the date changes. A time typed before 04:00 belongs to the night after, for meals from noon on. Today moves to the new day from what the phone already has, both when it stays open over midnight and when it is opened again later. It never waits for the server to do so. *Given* only logs a meal from the household's today, or from yesterday until 04:00. If the page was from another day, the tap logs nothing and the page moves.

**7. The first birthday.** From that day the app suggests feeding the dog as an adult, with the middle of the adult range as target weight. The dog is fed as a puppy until a person has confirmed the target and chosen the activity. A target outside the adult range must be confirmed once more, here and in the dog form.

## What each screen reads

| Screen | Reads | Roughly |
|---|---|---|
| Today | Household, members, dog, settings, weights, foods, meals from today and the five days before, events from three days | 170 documents |
| Today, for each other dog | Settings, weights, foods, meals from the same days. Only with several dogs | 50 to 100 documents |
| Body check | Same dog, weights, settings and foods, and all body checks | A few more |
| Weekly overview | Four weeks of events and meals | 1,000 |
| Alarm | Today's meal, or the newest events | 1 to 5 |
| Health | All health records and recent doses | Tens |

- The other dogs are read to mark those that need an answer (`needsAnswer` in `:domain`). They are read when Today opens, and followed while it is open, like the dog on the screen. Choosing another dog on Today the same day then reads only its events anew. Those of the other dogs are never read, because no mark is about them.
- Each query filters and sorts on one field, so Firestore's automatic indexes are enough. Deleted items are filtered on the phone.
- Today reads events with two queries: those with `startedAt` since midnight two days ago, and those with `deletedAt` since then. The second is there so that an old one can be restored after it was deleted, and is nearly always empty. Sleep and activity come from the same two, so they add documents and no queries: about ten a day in a household that logs six naps and four activities.
- **Events never hold back the meals.** When a query finds nothing on the phone and the server doesn't answer, Firestore waits for about ten seconds before it says so. Until then the events that were on the screen stay, or Today says that the last trip isn't known yet, and the same for the others. If the server refuses events alone, only they can't be read. A person who was removed is told by the other reads.
- Rules add at least one read per request, for membership.
- 20 opens a day is about 3,000 reads of the 50,000 free. The weekly overview is the expensive screen, but would have to be opened dozens of times a day to matter.

## Writes

| Action | Writes | Offline? |
|---|---|---|
| Ask for a newer app | `minAppVersion`, in a transaction | No |
| Start a household | Household and first member, together | No. Anonymous sign-in needs a connection the first time |
| Add a dog | Dog, first settings and weight, together | Yes |
| Add the first food | Food and food mix, together | Yes |
| Log a meal | Your entry only, replaced as a whole | Yes |
| Correct a meal, undo it, or note how much was eaten | The changed fields of one entry | Yes |
| Answer *same meal* or *fed twice* | `resolution` | Yes |
| Log a weight, event, body check or setting | One new document. For a weight, also `usedBefore`, and the yes described in the next row if it is needed | Yes |
| Correct, delete, restore, approve or refuse a weight | The changed fields, and `usedBefore` if another weight is in use after it. For a puppy, also `decision` yes on the weight in use if the change would lower it, together | Yes |
| Correct an event, a food or the dog | The changed fields | Yes |
| Undo | `deletedAt` | Yes |
| Change your name | `name`, in a transaction | No |
| Invite | Invite | No |
| Remove someone | `status`, `removedBy`, `removedAt`, in a transaction | No. A removal in a queue would look done without being so |
| Join | Member and invite, in a transaction | No |
| Replace a phone | Old member removed and invite created, together. Then join | No |

### Two changes right after each other

A write shows on the phone once it has been noted, which can take a moment, or fail when the phone is full. Until then the screens show what is stored, and *Not sent yet*. The food on Today never changes before its write has been noted.

A form, and everything that is worked out when something is saved, builds on what will be stored: the documents with this phone's own writes on their way laid on top, in the order they were made. A change made right after another therefore gives the same documents as with plenty of time between them, also `usedBefore` and the yes to another weight.

A page hears that a write is on its way and what it is in the same moment. Otherwise a change back to the old value would look like no change, and be dropped. The part of the page that knows the write tells at the tap. Other parts, and pages about something else, tell once the phone has noted it.

- If a write couldn't be noted, nothing that was worked out from it is stored either. That goes for all writes about the same dog, except meals, events and body checks, which are never worked out from each other. The app says that it wasn't saved. Those three are then told about in the bar described below, and other changes on the page where they were made.
- An open form that showed such a change says that it was not saved, and what is stored now. If the person still saves, everything they see in the form is stored. The same goes for a change that the server refused.
- A change counts as lost only when the document is back at a version that the change was built on, by `updatedBy` and `updatedAt`. Those are what was stored, the phone's own changes before it, and what the note says was there. An older time alone means nothing, because a change made offline arrives with the time when it was made.
- The stamp alone isn't enough. Each field is stored by itself, so what somebody else stored just before a change from this phone keeps its value under this phone's stamp. Each field of a weight, a food, the dog or a trip is therefore judged by itself. It counts as lost when the document is at a version that the change was built on, and the field is as it was there. What the person sees in that field is then stored, also when somebody else has changed another one.
- When it can't be told, such as when somebody else's change of the same field arrived as well, what they stored is kept, and only what the person changed in this form is saved. The form shows the new value first.
- The dialog for correcting a weight does the same as a form, for the figure, the day, the answer to a question about it, and a deletion. The time of day is never shown, so a change of only that isn't told about. Nothing is asked when what is stored is just what the person has typed, unless it is deleted or marked as wrong.
- If an earlier one of the person's own changes was refused and a later one stored, the old value is kept as well. The form for a food then says that the change was not saved, and that only what they change now is.
- A form tells whether somebody else or the person has changed the same thing, from `updatedBy`. That is the phone, not the human behind it.
- A new dog that is on its way is named with *Saving*, and isn't among the dogs until it has been noted. The same goes for a new food. The person can still go on with another dog, or add one more.
- A new dog or food gets its ID when the form is opened, and keeps it. If Android ends the app after a save and brings the form back, the form closes as soon as the phone finds that ID, and what is stored is shown. A new dog can be saved once the list of dogs has been read. If the same form is saved again after all, the server refuses all of it, because `createdAt` differs, so nothing that somebody has changed since is undone. A new weight gets its ID when the dialog is opened, in the same way.
- Two dogs or foods may have the same name. Nobody is stopped or asked.
- If the server refuses a write after it was noted, a later one that was built on it may still be stored. It holds only what the person saw and saved in it. The refused one is in the list of what wasn't saved. `usedBefore` in the later one may then tell about a weight that was never stored.

### Making sure a log arrived

1. The phone notes each write in a small local list before writing: which documents and fields, and what they were before. What is stored together is one log.
2. A background job waits for a connection and for Firestore to send its queue. An open app does the same at once.
3. It then reads the documents from the server and compares. A match clears the note. Otherwise a bar at the bottom of every screen says "Not saved: Dinner 28 Dec 2026, given 17:02", with a way to try again.

**When the phone can't note a meal,** most likely because it is full, nothing is sent. The meal is still in the same bar, with the same way to try again, until it is saved or the person removes it, which also works while the phone is full. The app writes it into the list together with the next change that the list has room for. Until then only the running app knows it, so it is forgotten if the app is ended first. It never replaces a log about the same meal that still waits for an answer. The same goes for an event and a body check.

**What counts as a match.** `NotedWrite.isIn` in `:domain` compares only the fields that were written and changed something.
- A new document has arrived when it exists. A log in a meal is found by its own fields, so another person's log or correction doesn't matter.
- A field that somebody has given a newer value since has not been lost. A field that this phone has written again no longer counts for the first write.
- Each write also remembers what the document was before this phone's own changes that weren't confirmed yet. If the server has any of those values, the write is lost. So is everything in an entry that isn't in the meal, because nobody can remove one.
- When a waiting log is replaced by one that was built on it, its entry in `usedBefore` moves along. The entry gets the new time when that log is sent again, or a change that reaches the others days later would be told to nobody. Otherwise each log keeps its own list, so trying again never sends a newer one.
- `usedBefore` isn't compared, because it says nothing about whether the weight arrived.
- When it can't be told whether a write was refused or changed back, the app says that it wasn't saved. Asking once too often is better than losing a log in silence.

**Trying again** is a transaction, so it is stored once or not at all. It gives up, and says so, when
- the document has been changed since, or your own entry for a log in a meal. The stamp alone doesn't tell: what somebody else stored just before an earlier change from this phone is under this phone's stamp. Every field that would be written must therefore also be as it was when the change was made. In a weight, so must every other field, because a restored weight or an answer is only right for the grams the person saw
- somebody has changed another weight, for a weight, an amount, an adult weight or a life stage. The food depends on them, so the person has to look first. A fixed amount from 1.5 kg must not come back at 2.6 kg
- somebody has changed a setting of the same kind, for a setting

**What counts as changed** for the other weights and settings is what they say, never who changed them last or when. The phone notes each of them whole, as it knew them when the change was made. There must be the same ones, and everything in them must be the same, except `updatedBy`, `updatedAt` and `usedBefore`, which the food doesn't follow.
- Somebody else's grams under this phone's stamp are therefore noticed, and several changes by the same person that all arrived stop nothing.
- When a weight is sent again before the amount that was chosen for it, only its new times are noted. The person may have corrected that weight after choosing the amount, and the new grams go along when it is sent. The amount is then not sent.
- A list from before version 2 only has the time of each document. That is never taken for the same, so the person has to look.
- While the phone has unsent changes of its own in one of them, it can't tell what the server has. It then waits, and compares later.

**The first time something is sent, nothing is compared.** An amount that was chosen offline is stored also when somebody else has changed the weight meanwhile. Today then tells everybody, as under *What changed*, with who chose it, when, and the food with and without it. That also goes for one that arrives more than two days later. See *A change that came late* there.

The other weights and settings are read just before the transaction, because a transaction can't run a query on a phone. A weight that is stored in that moment isn't seen. That is accepted for v1.

**Before it sends anything, it looks for the change on the server.** The phone can have been removed, or the app ended, after the server took it in and before that was read back. The change is therefore noted with its old time until right before it is sent, and what builds on it keeps pointing to that version. It is stored already, and only leaves the list, when
- everything it says is there, whoever wrote it. There is then nothing to send. A value that comes from a later change in the list is left to that one
- or a document has its stamp, or it made a document that is there. But if the later change has been removed from the list and its value never arrived, the list showed something that isn't stored. It then says that what it builds on isn't the same any more, instead of disappearing

A newer value from somebody else never counts as proof here, as it does for a log that was never answered: this one may have been refused.

The new time is noted before anything is sent. If the phone can't note it, nothing is sent, and it tries later. An answer that comes after the person has asked once more is about the time before, and is ignored.

It never sends a value that this phone has changed since. A field that was written again is left out of a change. A new document or a meal entry has to be whole, so it gets the newest values instead. The list describes what would be sent.

Lost logs that it builds on go first, such as the meal behind a note about leftovers. Weights and settings are stamped with the new time, also in `usedBefore`, so that Today tells the others about changed food. When the dog was weighed or fed stays as it was.

**When this phone was removed.** Only the server's own record of the member, with the status `removed`, counts as proof. A refusal, a full disk, no connection or a lost sign-in never does. The logs are then marked as lost, and Firestore's copy is cleared the next time the app starts, because Firestore can't clear it while in use. Nothing is cleared while a log is still waiting. If clearing fails, the next start tries again. The list of lost logs stays until the person removes them from it.

- **Let back in with a new invite,** the phone asks the server before it takes the household into use. It then keeps its copy, and the lost logs can be sent.
- **In another household instead,** the lost logs still belong to the old one, and can only be sent there. The next start clears the old household's data once nothing is waiting. The new one is then read from the server again.

**When the phone has lost its sign-in** it can neither send nor check anything, and an anonymous person can't sign in again. The list then shows every log that wasn't confirmed, says why, and clears nothing. If the phone can't read the list itself, the bar says so, and the job tries again later.

**When something in the list will never be readable,** because the file is damaged or another version of Logre wrote it, it is kept as it was found, beside the logs that can be read. Those work as before.
- The bar says that something may not be saved. *View* shows the dog and when it was logged, if a log from another version still says so. Nothing in a damaged line is trusted. What says nothing about itself is shown as one.
- It is never sent, compared or marked as lost. What Firestore already had in its queue is still sent, because Firestore has its own copy.
- It may be a log that is waiting, so Firestore's copy isn't cleared while it is there, also on a phone that was removed.
- It goes away only when a person removes it from the list. A later version that can read it doesn't take it back as a log by itself: what the phone has changed since then was never noted in it.

This is another state than a list that can't be read right now. That one shows no logs, goes away by itself, and has nothing to remove.

**How the list is stored.** `UnsavedLogsFile` writes one line of JSON for each log, each household this phone was removed from, and each thing that can't be read. The first line is the number of lines after it, so that a file that was cut off is noticed. Each line starts with a checksum, so that a damaged amount is never taken for a real one, and has its own `version`. A file that is gone altogether looks like a list that was never written.

**Changing the format.** A new field that may be missing needs nothing. Anything else needs a higher `VERSION`, and a reader for each version before, because a phone may have logs waiting when it is updated. The names of states and kinds are written out in `SavedLogs.kt` and don't follow the code. `dogName`, `at` and `zone` in `log` must keep their meaning in every version. `unsaved-version-1.txt` and `unsaved-version-2.txt` hold what phones have stored, and must always be readable. In version 1, `beside` had only the time of each document. From version 2 it has the whole document.

### When the phone may be behind

An offline phone can't know that someone else fed the dog. Today says so whenever something it shows comes from the phone's own copy and not from the server.

**What counts as contact.** The server must have answered every read that Today is built from: the list of dogs, the members, and the dog's weights, settings, foods, meals and events. One of them from the phone's own copy is enough for *not up to date*. What is read about the other dogs, to mark those that need an answer, doesn't count: Today never waits for it, and says nothing about how new it is. A mark can therefore come late, or be about something that somebody has just answered. A write that was accepted isn't contact, because it says nothing about what others have done.

**Three states**, worked out by `ContactWatch` in `:domain`:

| State | When |
|---|---|
| Up to date | Every read is answered, and the phone hasn't slept since. Today that is opened again starts with *checking* |
| Checking | Not answered, but for less than 5 seconds. Also after contact is lost |
| Not up to date | Not answered for 5 seconds |

The last two have the time of last contact, *never*, or *unknown*. When in doubt, the time is too old rather than too new:

- **A dead connection takes up to a minute to notice.** Firestore says that everything is current until then. The last contact is therefore 90 seconds before the loss was noticed, but not before the answer itself.
- **A phone that sleeps hears nothing,** and Firestore may still say that everything is current when it wakes. After more than 5 seconds of silence Today reads everything again, and the last contact is from before the sleep.
- **The clock can be wrong or changed.** Beside the time, the phone stores how long it had been on, and which start of the phone it was. While it stays on, the age comes from that and not from the clock. After a new start, a time that is later than the start is *unknown*. When Today is open after the clock was changed, every stored time is put right by its age, so that it also survives a new start.
- **One time can still be too new.** The clock was ahead at the last contact, somebody put it right, and the phone was started again before Today had been opened. The phone then has nothing to tell it by, unless the time is later than the start.

**What is stored,** for each household and dog: `at`, `sinceStart` in milliseconds and `start`. For each dog, because the meals of a dog that nobody has looked at for a while are older than those of the one on the screen. It is saved when contact is made or lost, when Today closes, and once a minute in between, since Android may end the app at any time. It can then be 2.5 minutes too old. Saving never holds up the screen, and what can't be saved leaves an older time. When something stored can't be read, the phone remembers that, and a dog without a time is *unknown* and not *never*.

Only Today stores a time. The pages for the dog and the food follow their own reads. When they open, they show the time that Today stored. If they have been up to date themselves and then lose contact, they show their own time, which is right for what is on them. They never store it: they don't read the meals, so it would be too new for Today.

It is cleared for all households right before Firestore's copy, in the same start, together with what the phone remembers of changes, which lies in the same file. If the app is ended in between, the time is gone and the copy is cleared the next time, never the other way around.

## When two phones disagree

| Both offline, then | Result |
|---|---|
| **1.** Both log dinner, 61 g and 64 g | Both entries survive. "Logged by both" until someone answers |
| **2.** Last known weight is 4.0 kg. A logs 4.3 at 08:00, B logs 4.1 at 09:00 | B's phone sees a normal gain. After syncing, every phone sees 4.1 after 4.3, a 4.7% loss, and holds it. **Food is not lowered** |
| **3.** A logs a weight, B sets "10% less" | Both apply |
| **4.** Both change the food mix | The newest applies, the other stays in the history, and Today shows who changed it |
| **5.** A corrects 3.9 to 4.1 kg, B confirms 3.9 | The confirmation no longer matches, so the app asks again if it still needs to |
| **6.** A answers "same meal", then C's entry arrives | The answer didn't cover C, so the app asks again |
| **7.** A changes the meal slots, B logs a meal from the old ones | The meal still shows, marked as no longer in the plan |
| **8.** Both start a nap | Two open naps, and Today says so. Someone deletes one, or ends each |
| **9.** A deletes an event, B corrects it | It stays deleted with B's correction, and undo brings that back |
| **10.** A corrects B's meal entry while B logs it again | The one that reaches the server last wins. **A correction can be lost here and in example 13, and a decision in example 12, but nowhere else.** Both are about the same entry, and the result is visible to both |
| **11.** B is removed while offline and has unsent logs | The server rejects them and B's phone says so. It then clears its local copy |
| **12.** A corrects an old weight, which confirms the one in use, while B refuses that one | The decision that reaches the server last wins, so B's "no" can be lost. Both see which weight is used, and B can refuse it again |
| **13.** A and B correct the same thing about a trip, such as the time or what happened | The one that reaches the server last wins. Both see the result. Corrections of different things both apply |
| **14.** A deletes a weight while B has the dialog for it open | B is told before anything is saved. If B still saves, the weight stays deleted with B's figure, and the food stays the same. *Restore* uses B's figure, and asks about it like any other correction |
| **15.** A ends a nap at 13:50, B corrects its start to 14:00 | The one that reaches the server last is refused, and that phone says so. Nothing is lost for the other |

## Changing the model later

- **New fields are always optional.** Old data is read with a default, never rewritten in bulk.
- **Rules go out before the app**, because rules reject unknown fields. They keep accepting the old shape, since a phone may still have old logs queued.
- Apps update only the fields they know, so an old app can't erase a new one's data.
- If old and new would calculate different grams, the first updated phone raises `minAppVersion`. The other phone then asks for an update instead of showing its own numbers.

### When an app is too old

**What is compared.** Each app has a number, `logre.version` in `gradle.properties`, which is also its version code. It is too old when that is lower than `minAppVersion` in the household.

**Who raises it.** `SAME_FOOD_SINCE` in `:domain` is the first version that works out the same food as this one. When a phone has an answer from the server, and the household asks for less than `SAME_FOOD_SINCE`, it raises `minAppVersion` to that, in a transaction. No person has to do anything.

**When the food changes in a release:** set `SAME_FOOD_SINCE` in the app and `sameFoodSince()` in `firestore.rules` to the new `logre.version`, in the same PR. That also goes for a change that is taken back: the new version then works out other food than the one before it. A release that changes no amounts leaves both alone, and the phones can be updated on different days. A test fails if the two numbers differ, or are above `logre.version`.

**The rules** let any member raise it, never lower it, and never above `sameFoodSince()`. Without that limit, one mistake could lock every phone out for good. The rules go out first, so the limit is there before the app that needs it.

**What an app that is too old shows.** One page instead of everything else: why it shows no amounts, that what was saved is still there, and to ask or look at the other phone before feeding. The bar for what wasn't saved is still there, and what waits is still sent. It logs nothing new, because a log holds the amount.

**Outside the app.** Everything that shows an amount without `MainActivity`, such as reminders (#10) and the widget (#14), must ask `AppVersions.isTooOld` first, and show no amount when it says yes.

**Without a connection.** The phone saves the number for each household, so it asks for an update offline too, also right after a start. A phone that hasn't been in contact since the other one was updated can't know, and shows its own amounts until then. *Not up to date* says so already.

**A way out.** The phone follows the number on the server, also down. If it is ever wrong, it can be corrected in the Firebase console.

## Room for what comes after v1

| Later | What v1 already does |
|---|---|
| Walks | `activity` events of kind `walk`. A route goes in its own document, so Today stays small |
| GPS tag | Imported walks get an ID from the tag's own ID, so importing twice changes nothing |
| Accounts | Linking keeps the same user ID, so nothing moves. One person on two phones would share an entry key, so code uses `by` to find the author, never the key |
| Prediction | Exact times, when it was logged, corrections, naps, meals, and trips where nothing happened |

## Security rules

| | Read | Create | Change |
|---|---|---|---|
| Household | Members | Anyone, with themselves as first member | Members, only `minAppVersion`, and only up to the newest that is needed |
| Member | Members, and yourself | Yourself, as founder or with a valid invite | Your name. Removing others. Returning with a new invite |
| Invite | Anyone with the exact code. No listing | Members | Claiming it while joining |
| Dog, weight, food, event, body check, health | Members | Members, as themselves | Members |
| Setting | Members | Members | Only delete and undo |
| Meal, dose | Members | Members, own entry | Own entry, correcting others' entries, answering "fed twice?". Never removing an entry |

"Members" means active members. Nobody can delete anything.

**What rules can't check:** that food or meal percentages add up to 100, the content of lists other than `usedBefore`, or the shape of a correction to someone else's entry. The app does. Members are trusted not to attack each other, only protected from overwriting each other by accident.

**Tested:** `npm test` in `firebase/` runs the rules in the Firestore emulator, including two people who log offline, two people racing for one invite, and two members removing each other. `npm run sabotage` weakens them in every way we know, and fails if no test notices. `TwoPhonesTest` proves on Android that a rejected write disappears although `waitForPendingWrites` succeeds, and that one entry can be replaced without touching the others.

<details>
<summary>Rules for what isn't built yet</summary>

What is built is in `firebase/firestore.rules`, and only that file applies. Left here are doses and health records, as they were approved. When a feature needs a part, move it there with its tests and its holes in `firebase/sabotage.js`, and remove it here. The functions that aren't written out are in the file. `entriesOk` is there under meals, and must move out from it to be shared.

What has been built became stricter than what was approved, and these parts must too: `deletedAt` is a time (`deletedOk`), a map such as a dose entry, its answer or `details` holds only known fields, and an answer carries the name of the person who writes it.

Two choices about what is built:

- Only `minAppVersion` of a household can be changed, and only up to `sameFoodSince()`. The approved rules let members change its name, time zone and `schemaVersion` too. The feature that needs to change more must allow only the fields it writes.
- That a returning member's code differs from the last one isn't checked, since a used code is refused anyway.

```
        // Doses: one map entry per person, as for meals
        function entryOk(e) {
          return e.by == uid() && e.state in ['given', 'skipped']
            && notFuture(e.at) && e.loggedAt is timestamp;
        }
        function sharedOk(keys, before) {
          return new().keys().hasOnly(keys.concat(['entries', 'resolution', 'updatedBy', 'updatedAt']))
            && new().updatedBy == uid() && new().updatedAt is timestamp
            && new().entries is map && entriesOk(before)
            && optional('resolution', new().resolution.answer in ['same', 'twice']
                 && new().resolution.covers is list && new().resolution.by is string);
        }

        match /doses/{id} {
          function doseOk(before) {
            return id == new().healthId + '_' + new().date + '_' + new().slotId && day(new().date)
              && sharedOk(['date', 'slotId', 'healthId'], before);
          }
          allow read: if active(h);
          allow create: if active(h) && doseOk({});
          allow update: if active(h) && doseOk(old().entries);
        }

        match /health/{id} {
          function healthOk() {
            return new().keys().hasOnly(['type', 'name', 'dueOn', 'doneOn', 'note', 'schedule'].concat(meta()))
              && new().type in ['vaccine', 'medicine', 'vetVisit']
              && text(new().name, 80)
              && optional('dueOn', day(new().dueOn))
              && optional('doneOn', day(new().doneOn))
              && optional('note', text(new().note, 2000))
              && optional('schedule', new().schedule is map);
          }
          allow read: if active(h);
          allow create: if active(h) && stamped() && healthOk();
          allow update: if active(h) && restamped() && healthOk() && new().type == old().type;
        }
```

</details>

## Sources

- Rule conditions and limits: https://firebase.google.com/docs/firestore/security/rules-conditions
- Field rules: https://firebase.google.com/docs/firestore/security/rules-fields
- Offline behaviour: https://firebase.google.com/docs/firestore/manage-data/enable-offline
- Automatic indexes: https://firebase.google.com/docs/firestore/query-data/index-overview
- `waitForPendingWrites`: https://firebase.google.com/docs/reference/kotlin/com/google/firebase/firestore/FirebaseFirestore
- Limits: https://firebase.google.com/docs/firestore/quotas
