# How Logre should be to use

How the app works for the person holding the phone: what each screen is for, how you move, and what it does when something goes wrong. `docs/data-model.md` decides what is stored and calculated, and wins where they differ. The looks (colours, text styles, spacing, icons, components) come in their own section at the end, from #57 (how it should look).

**Decided by Martin on 2026-12-29:** yes to all six choices below and to the rule for *Next*, "for now, we may revisit later once the app is installed and tested". Nobody has used the app on a real phone yet, so the first weeks of real use may change them. Until then, don't reopen one without new facts.

The choices were made from pictures, which are not in the repo. What mattered in them is written here. The app works like this now. What isn't built yet names its issue.

## What comes first

1. Has the dog eaten, how much, and who gave it
2. Which meal is next, and logging it with one tap
3. That the phone may not know everything, when it isn't up to date

Nothing may hide these, or make a wrong tap easier.

## 1. Moving around: a bar at the bottom

Three parts now: **Today**, **the dog** (its name, or *Dogs* when there are several) and **Household**. **Overview** comes second in the bar with #15 (weekly overview). Five is the most it can hold, so other new things go inside a part.

- The bar is hidden while a form is open. The bar for what wasn't saved stands right above it.
- A tap in the bar only changes the page. It never logs anything.
- Each part stays as it was left. It opens at the top when something there must be seen, such as a question or that the phone isn't up to date (`rememberPageScroll`). *Back* from the dog and Household goes to Today. *Weight and growth* and *Food and meals* are part of the dog, and *Back* from them goes to where they were opened. A tap on the dog in the bar, while one of them is open, goes to the dog page.
- There is no preview of Today while swiping back. It would be drawn before the finger lets go, and a quick tap on *Given* right after could log a meal.
- The words in it grow to 1.3 times at most. At 2.0, *Husstand* is cut off.

**Why:** it is always in the same place, and shows what the app has. Google advises a bar for [three to five parts of equal importance](https://developer.android.com/develop/ui/compose/components/navigation-bar).

**Turned down:** tabs along the top (the last ones are off the screen). A menu behind a button (one more tap, and you don't see what is in it. On websites, hidden menus made things [almost half as easy to discover](https://www.nngroup.com/articles/hamburger-menus/)).

### The map

| Part | Holds |
|---|---|
| **Today** | The meals, the form for one meal, how much was eaten, the food change that is on its way, *Why this much?*, messages, earlier meals. Trips outside, sleep, activity and treats |
| **Overview** | With #15 (weekly overview): the week, and everything that was logged |
| **The dog** | Questions about a weight, then *Log weight*. Rows for weight and growth, food and meals, body check, and about the dog. Add another. The questions also stand under weight and growth, where the weight can be changed. *Body check* has the latest score in words, the growth beside it, earlier checks, and what the scale is. *Food and meals* holds the food change. Later health (#13) |
| **Household** | People, invitations, change phone or household. Later reminders and their status (#10) |

Welcome, with *Start* and *Join a household*, comes before all this and has no bar.

## 2. Today: same places, the next meal stands out

From the top:

1. The dog and the date. The dog switcher, when there are several. Another dog that somebody has to answer about is marked there
2. *Last fed 12:10 by you*, and under it whether the phone is up to date (choice 6)
3. The line about messages (choice 4)
4. The meals, always in the order of the plan
5. Quick buttons (choice 5), each with the last that was logged under it, then the messages

**A meal card** has the name and time, the grams, and one line that says how it stands. *Given* is large and on the right. The text buttons are at the bottom left.

| The meal | Says | Buttons |
|---|---|---|
| Next | *Next* by its name, and as below | *Given*, filled. *Other choices* |
| Its time hasn't come | *Not given yet* | *Given*, outlined. *Other choices* |
| Its time has come | *Not logged*, in a marked field | The same |
| Logged by you | *Given 12:10 by you*, and a check mark | *Undo*, *Change*, *Eaten?* |
| Logged by somebody else | *Given 07:05 by Bo*, and a check mark | *I fed it too*, *Change*, *Eaten?* |

- **Every card is equally high in all these states**, also in Norwegian and with large text. Then a log, an undo or a correction from another phone moves nothing. A log with more or longer foods than the plan is shortened with *+1 more*, never the grams, and all of it is under *Change*. Names longer than 16 letters are shortened too. With large text, *Given* gets a line of its own under the text, and *Next* stands beside *Not given yet* instead of beside the name.
- **Undo is far from where *Given* was**, so a slow second tap doesn't undo the meal and lead to a second one.
- *Restore* says what comes back: *Restore given 12:10* or *Restore skipped 12:10*.
- Undoing somebody else's meal takes two taps, through *Change*.
- *Not logged* is all the app knows. It never says that the dog should be fed, because somebody may have done it without logging.
- Three meals fit on a phone of 411 × 914 dp without scrolling, at normal text size.
- **Exceptions:** a meal logged twice may need a higher card. A new plan or a new person can change all of them. At four in the morning yesterday's meals go away. The tap guard covers them.

**Last fed** is the latest meal that counts as given, and who gave it (`doneBy`), not who logged it. Skipped and undone ones don't count, and treats don't either. For a meal answered *same meal*, it is the entry that counts. From yesterday it says so, and before that it gives the date.

**Why:** you get the answer without reading the cards, and no button changes its meaning. **Turned down:** as it was (all meals look alike, and *Given* for dinner is off the screen once two meals are logged). One large card for the next meal (when somebody else logs dinner, the card becomes another meal under your finger, against #39, still meals).

### Which meal is *Next*

1. It is the unlogged meal closest in time, before or after now.
2. If two are equally close, it is the one further down the list.
3. A meal is never next when a meal further down that day is logged.
4. Only meals of today, by the household's clock, can be next. Until 04:00, none is while a meal from yesterday isn't logged.
5. If none is left, none is marked.

Skipped, logged by several and unreadable count as logged. Undone doesn't. The rule is per dog. It only decides what stands out: every unlogged meal keeps its *Given* in the same place.

Of two meals at the same time, the lower one is next first. Once it is logged, the upper one is never next.

With meals at 07:00, 12:00 and 17:00:

| Time | Logged | Next | Says *Not logged* |
|---|---|---|---|
| 06:50 | Nothing | Breakfast | None |
| 09:00 | Nothing | Breakfast | Breakfast |
| 09:30 | Nothing | Lunch, as equally close | Breakfast |
| 10:00 | Nothing | Lunch | Breakfast |
| 17:20 | Breakfast, lunch | Dinner | Dinner |
| 18:30 | Lunch, dinner | None | Breakfast |
| 00:40 | All but yesterday's dinner | None | Yesterday's dinner |
| 00:40 | All of yesterday's | Breakfast | None |

## 3. Saving and undoing: one tap saves, undo stays

- A tap that says what happened saves at once, such as *Given* or *Same meal*. **Anything typed needs *Save*.**
- Undo stands where the thing is, and stays there. It doesn't disappear after some seconds. When undo is offered, and for how long, is in `docs/data-model.md`.
- *Undo* is on the weight in the list, and beside the shares, the meals and the amount on *Food and meals*. A weight or a food that was deleted stays where it was, with *Restore*, for two days. After that it is under *Show deleted*. The notices on Today have the same *Undo*. Closing a notice doesn't take it away from the thing itself.
- **What is set aside for treats** is on *Food and meals*, under the daily amount. The form says that the meals become smaller, shows the grams a day now and after, and asks once more above 10%. Wherever the kcal of the day stand beside the grams, they are those in the meals, and what is set aside is named after them.
- **A food change** is on *Food and meals*: how far it has come, and the grams of each day. *Pause* and *Cancel* save at once, because today's food stays. A pause can move a few grams, so today's grams with a pause stand above the button. Starting, resuming, another number of days and a stop have a form that shows the grams before *Save*. Today shows the same change under the meals, without buttons.
- *Undo* takes back what somebody did. *Restore* brings back what was deleted or undone.
- Ask *are you sure?* only when something can't be undone, such as removing a person.
- **Leaving a form or dialog with something typed asks** *Discard what you have entered?*, with *Keep editing* and *Discard*. Back, the arrow, the back swipe, *Cancel* and a tap outside a dialog do the same. Nothing is asked when nothing differs from what was shown when it was opened. What a form says about somebody else's change meanwhile is in the question too. Deleting the food or undoing the log from its own form doesn't ask, and neither do the pages for starting and joining a household or its name. What was typed is also lost if this phone loses access.
- *Save* is at the bottom of the form, always visible, and above the keyboard. What stops it from being saved stands at the top, and the form moves there. Beside *Save* it would take the room from the field.
- *Save* therefore moves when the keyboard comes or goes. For 0.7 seconds after that, buttons, choices and rows in the form ignore taps. *Save* does so only after it has come up over something else. After it has gone down, a tap on it counts at once. Text fields never wait.

**Why:** people [stop reading questions about routine things](https://www.nngroup.com/articles/confirmation-dialog/), and a message that disappears [doesn't give everybody enough time](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html). **Turned down:** undo in a message that goes away, and asking before every log.

## 4. Warnings and questions: a line at the top, details under the meals

- The line is always there and always equally high. It says what it is about, how many there are, and whether one needs an answer. *View* goes to it.
- Questions come before news. A question is answered where it stands, also the one about a weight.
- The line says *A weight needs an answer*. With other messages as well, it says *2 messages, 1 to answer*. The text is this short so that the first meal can be logged without scrolling, also with the largest text.
- After a *No* to a weight, the question becomes news for two days at most: the weight isn't used, which one is, and who said so. *Undo* asks again. After a no to a lower weight, the advice to weigh again and contact a vet stays there.
- A notice about a change says who made it, and the day and time. One that reached the phone days later begins with that: *This change was made 26 Dec, but didn't reach this phone until 28 Dec.* Many at once only make the list under the meals longer.
- *Was the dog fed twice?* stands on the meal itself.
- With several dogs, the switcher on Today marks each of the others that has a question about double feeding or a weight: a red sign and *Bella, to answer*. TalkBack also says what it is about. News, the adult weight and *Eats less* give no mark. The dog that is shown has none either, since the line tells about it. The switcher is always as high as with all the others marked. No mark means only that this phone knows of no question, and nothing says that all is well.
- Red only when a question can affect the food, something wasn't saved, or the phone isn't up to date. The words always say it too.

**Why:** #39 (still meals) and #34 (notices when a weight changes the food) solved this on purpose. This keeps their place. **Turned down:** a page of their own (far from the meal, and easy to put off). Above the meals (moves them when a message comes).

## 5. Quick buttons: under the meals

Toilet, sleep, activity and treats each get a button that also says how it stands: *Toilet, 2 h 10 min ago*. A tap on toilet opens a sheet from the bottom, where one more tap says what happened. The others work the same way.

- **The sheet** has four answers that look the same: *Pee*, *Poo*, *Pee and poo* and *Went out, nothing happened*. One tap saves and closes. What is optional stands under them and is chosen first: an accident inside, and how the poo looked. An answer that can't be true with what is chosen is off.
- **Another time, somebody else or a note** has a page with *Save*, because something is typed there. A correction uses the same page.
- **What the button says** is as certain as what the phone has read: *Last known: 2 h 10 min ago: pee. Others may have been out with the dog.* From a day on it says the day and the time. When nothing happened on the last trip, it also says when something last did. Before the phone has read the trips it says *The last trip isn't known yet*, and never that there were none. The meals don't wait for them.
- **The last trip** stands under the button with *Undo* and *Change*, and so does the one that was logged or undone last, when that is another. *Show the last three days* shows the rest. A trip that was undone keeps its place, with *Restore*, for two days.

- **Sleep** says *Asleep for 40 min* or *Awake for 2 h 10 min*. It is as certain as what the phone has read, like the trips, and also only as certain as the logs: *The nap from 13:20 has no end. The dog may be awake.* With two open naps it says *Asleep. 2 naps have no end*, and when each began. When it stops believing the logs is in `docs/data-model.md`. It never says whether that is much or little.
- **The sheet for sleep** has *Start a nap now*, and above it one button for each open nap: *End the nap from 13:20 now*. For a nap that Today doesn't believe in, it is *Say when the nap from 13:20 ended* instead, which opens the page. A nap that somebody else ends while the sheet is open keeps its place there, turned off, so that *Start* doesn't come under the finger. Every open nap stays in the list under the button.
- **Activity** says *1 h ago: walk, 40 min*, counted from the end when it has one. The sheet has *Walk*, *Play*, *Training* and *Other activity*, which log that it starts now.
- **An end** is on the page for both, with its own day, because a night has two. Another day for the start moves the end along. The page says how long it lasted, so that a wrong day is seen before *Save*. *No, still asleep* takes an end away again. *Undo* in the list is about the whole nap, not only its end.
- **Treats** says how much the dog has got today: *45 of 50 kcal today*, or only the kcal when nothing is set aside. More than the share is told as a fact, *104 kcal today, 54 more than you set aside*, without a colour or advice. It is as certain as what the phone has read, like the trips.
- **The sheet for treats** gives the last four different ones again with one tap. With none to repeat, the button opens the page at once. The page asks for one of the dog's own foods in grams, or a name and the kcal, and says that a treat never changes the meals.

**Turned down:** a floating button (it can cover *Given*, and says nothing about the last time). Fixed above the bar (takes room from the meals all the time, and only one is left with large text).

## 6. Not up to date: a clear field with the time

- The line under *Last fed* always says how it stands: *Up to date*, or *Not up to date since 14:02. Others may have fed the dog.* Then the whole field is marked, and the line above says *Last known: fed 12:10 by you*. The day is there when it isn't today. Without a time it says *Never up to date on this phone*, or that the last contact is unknown.
- The pages for the dog, the food and the household have the same line at the top. There, others may have *changed something*.
- When the app has just opened, the server hasn't answered yet. It then says that it is checking, and the time of last contact when it is known. It isn't marked until a few seconds have passed, or it would flash at every start.
- It also says when a log on this phone hasn't been sent. Then, and with text above 1.5, there is only room for one sentence: *Others may have fed the dog since 14:02. Not sent.* With text above 1.5 another day than today is without the time. A line more would push *Given* off a small phone.
- The space is always kept, so nothing moves. *Given* still takes one tap.

**Why:** a meal can look as if nobody gave it, and that must be seen before the food is in the bowl. **Turned down:** small grey text, as it was. Asking before every log offline (it comes too late, and people stop reading it).

## The same everywhere

- **Loading, empty, failed:** what happened, what it means for the dog, and one button for what to do. The same parts on every page.
- **One word for one thing.** *Change* (*Endre*) replaces *Correct*, *Edit*, *Rett* and *Rediger*. *Undo* (*Angre*) takes back what somebody did. *Delete* and *Remove* stay for foods and weights, and for people.
- Everything works in both languages, with text at 2.0, on a phone 360 dp wide, and with TalkBack. Buttons are [at least 48 dp](https://developer.android.com/develop/ui/compose/accessibility/api-defaults).

## Must survive from today's app

These are easy to lose when Today is rebuilt:

- **The meals stay still** (#39), and `StillMealsTest`
- **The tap guard,** `ignoresTapsForOthers`, on every card and on what opens from it
- *I fed it too*, which opens the form. It is how a real second meal is logged
- *Restore* after an undone log
- On a meal logged twice: *Same meal* and *Fed twice*, *Change*, *Undo* and *Eaten?* for each log, and *Change the answer*
- *Other choices*: skipped, another time, another person, other amounts
- Yesterday's unlogged meals until 04:00, and the question about which day is meant
- Unanswered questions from earlier days, and *Show earlier meals*
- *Not sent yet*, and the bar for what wasn't saved
- *Why this much?*

## Taps

No task may take more taps without a reason. The first two were counted at normal text size with three meals.

| Task | At the decision | Suggested |
|---|---|---|
| See whether the dog has eaten | 0, may need scrolling | 0 |
| Log the next meal | 1, and scrolling for dinner | 1 |
| Log a meal given earlier | 4 and the time | The same |
| Undo your own meal | 1 | 1 |
| Undo somebody else's | 2 | 2 |
| Log that you also fed the dog | 2 | 2 |
| Log a weight | 4 and the weight | 3 and the weight |
| Give less food | 5 and the percentage, and scrolling | 5 and the percentage |
| Invite somebody | 2, then the other person joins | The same |
| Remove somebody | 3 | 4. It can't be undone, so the name is tapped first |

Seconds are not measured. That needs a person and a real phone.

## How it should look

**Decided by Martin on 2026-12-29:** corners, letters, our own colours and the dog as recommended, and the palette "blueberry" on a warmer, creamier page. The goal is a "cosy tool": warm and friendly, but easy to use. Colours mean one thing, and belong together. No pink.

#58 (shared components) built this, and #59 (every screen) moved the app to it. Screens use the components and names below, and never set a colour, text size or spacing themselves.

### Colours

*Blueberry and cream*. Our own on both phones, never from the wallpaper. The app follows the phone between light and dark.

| Material role | Light | Dark | For |
|---|---|---|---|
| `surface` | `#F8EFDC` | `#291C13` | The page, and the card of a meal that is given or skipped. Also `background` |
| `surfaceContainerLow` | `#FEFAF1` | `#39291C` | Cards, bottom sheets |
| `surfaceContainerLowest` | `#FFFDFA` | `#21170F` | Not used yet |
| `surfaceContainer` | `#F0E5CC` | `#342418` | The bar at the bottom, the field around *Save*, small menus |
| `surfaceContainerHigh` | `#FEF8EB` | `#3F2D20` | Dialogs |
| `surfaceContainerHighest` | `#E9DDC2` | `#4E392A` | *Skipped*. Also `surfaceVariant` |
| `surfaceDim` | `#E2D6BC` | `#291C13` | Not used yet |
| `surfaceBright` | `#FEFAF1` | `#564132` | Not used yet |
| `onSurface` | `#2C1E17` | `#EDE3D3` | Text. Also `onBackground` |
| `onSurfaceVariant` | `#5B493D` | `#CABBA8` | Help text, and the grams of a meal that is given |
| `outline` | `#847060` | `#988672` | The edge of fields, outlined buttons and chips |
| `outlineVariant` | `#D7C9AB` | `#604938` | The edge of cards, and lines between rows |
| `primary` | `#3E437F` | `#B3BBE6` | What can be tapped, and the next meal. Also `surfaceTint` |
| `onPrimary` | `#FFFAEE` | `#191C39` | Text on it |
| `secondaryContainer` | `#CBD1F1` | `#404566` | Tonal buttons, the chosen chip, the chosen part in the bar. Also `primaryContainer` |
| `onSecondaryContainer` | `#20234F` | `#DFE3F9` | Text on it. Also `onPrimaryContainer` |
| `secondary` | `#434973` | `#BBC2E5` | The name of the chosen part in the bar |
| `onSecondary` | `#FFFAEE` | `#1C1F39` | Text on it |
| `tertiary` | `#724B2B` | `#DEB58E` | Not used yet. A warm brown |
| `onTertiary` | `#FFFAEE` | `#3E2613` | Text on it |
| `tertiaryContainer` | `#F0D5BC` | `#513A27` | Not used yet |
| `onTertiaryContainer` | `#3C2111` | `#F1E2CF` | Text on it |
| `error` | `#992418` | `#F19173` | Red text, signs and edges on a page or card |
| `onError` | `#FEF8EA` | `#2E100C` | Text on it |
| `errorContainer` | `#992418` | `#BD3F2D` | A red field, and the button that removes |
| `onErrorContainer` | `#FEF8EA` | `#FFFAEE` | Text on it |
| `inverseSurface` | `#3D2C23` | `#E8DCCA` | Not used yet |
| `inverseOnSurface` | `#F9F1E0` | `#39291C` | Text on it |
| `inversePrimary` | `#B2BAEB` | `#404683` | Not used yet |

Material has more roles, and gives them its own purple when nobody sets them. Set all of them:

- `primaryFixed` and `secondaryFixed` `#CBD1F1`, their `Dim` `#B2BAEB`, `on…Fixed` `#20234F`, `on…FixedVariant` `#3E437F`
- `tertiaryFixed` `#F0D5BC`, `tertiaryFixedDim` `#DEB58E`, `onTertiaryFixed` and `onTertiaryFixedVariant` `#3C2111`
- `scrim` `#000000`

Material has no colours for these, so they stand beside it, in the way Google describes for [custom themes](https://developer.android.com/develop/ui/compose/designsystems/custom):

| Logre's own | Light | Dark | For |
|---|---|---|---|
| `given` | `#445F25` | `#B1C887` | The check mark on a given meal |
| `onGiven` | `#FFFAEE` | `#1A260E` | The check in it |
| `givenContainer` | `#D5E8BB` | `#344226` | The label *Given 07:05 by Bo* |
| `onGivenContainer` | `#283913` | `#DFEAC9` | Text and sign on it |
| `warning` | `#875814` | `#EBC070` | Yellow text and signs on a page or card |
| `onWarning` | `#FFFAEE` | `#341F05` | Text on it |
| `warningContainer` | `#F5D58F` | `#62441A` | A message worth checking |
| `onWarningContainer` | `#41270D` | `#FAEAC6` | Text and sign on it |
| `notLogged` | `#3D2C23` | `#E2D6C2` | The label *Not logged* |
| `onNotLogged` | `#FBF5E7` | `#2C1D11` | Text and sign on it |

There are no shadows. Cards have an edge instead. While the app starts, before Compose draws, the background is `surface`, also in dark mode.

### What the colours mean

| Looks like | Means | Always with |
|---|---|---|
| Blue | It can be tapped, or it is the next meal | Its own words |
| Green | Given | `check_circle`, and who gave it |
| Dark label (light in dark mode) | *Not logged*. Not a warning, since it is all the app knows | `radio_button_unchecked` |
| Quiet label | *Skipped* | `do_not_disturb_on` |
| Red | It can affect the food, wasn't saved, isn't up to date, or is wrong in a form. Also the button that removes | `error` or `cloud_off`. The button has its word |
| Yellow | Worth checking, but nothing has stopped | `warning` |
| No colour | News | `info` |

- **Never colour alone.** For somebody who can't tell red from green, they are almost the same, so the sign and the words carry the meaning.
- Red comes in two forms: a whole field (`errorContainer`) for lines across the screen, and an edge, sign and title (`error`) on an ordinary card for what can be answered. Never a pale red field.
- Advice to ask the vet is red, as it is today.
- Text has a contrast of at least 4.5 to 1, and signs and edges of controls at least 3 to 1. A card's edge may be weaker, since nothing depends on it. All 84 pairs that were measured pass, and the weakest text has 5.2.

### Text

[Rubik](https://github.com/googlefonts/rubik), from a file in the app and never downloaded. Set it in every style of `Typography`, also the *emphasized* ones, which are the same as the ordinary.

| Style | Size / line, sp | Weight | For |
|---|---|---|---|
| `grams` (own) | 26 / 32 | 600 | The amount of food. The largest on a meal card |
| `foodName` (own) | 18 / 32 | 400 | The food after the grams, on the same line |
| `fieldText` (own) | 18 / 24 | 400 | What is typed in a field |
| `strong` (own) | 16 / 24 | 700 | A sentence that stands out, such as when several have logged a meal |
| `headlineMedium` | 28 / 36 | 600 | The invite code. Also the larger styles, which aren't used |
| `headlineSmall` | 24 / 30 | 600 | Title of a dialog, and of a whole page that is empty or failed |
| `titleLarge` | 22 / 28 | 600 | Title of a page, and *Last fed* |
| `titleMedium` | 18 / 24 | 600 | Title of a card or row, and large buttons. *Next* is 800 |
| `titleSmall` | 16 / 22 | 600 | Section headings, names of groups in a form, title of a message |
| `bodyLarge`, `bodyMedium` | 16 / 24 | 400 | All ordinary text. Labels are 700, and *Not up to date* too |
| `bodySmall` | 14 / 20 | 400 | The name of a field, on its edge. Apart from the bar and the chart, nothing is smaller |
| `labelLarge` | 16 / 20 | 500 | Buttons and chips |
| `labelMedium` | 13 / 16 | 500 | The bar at the bottom. Grows to 1.3 times at most |
| `labelSmall` | 12 / 16 | 500 | Numbers on the growth chart |

- Lines are centred in their height, and nothing is trimmed: `LineHeightStyle(Alignment.Center, Trim.None)`.
- All text grows with the phone's setting. From 1.3 times and up, large buttons on a meal card get a line of their own.
- The font file has the Latin letters only, 127 kB. Others, such as in a name, come from the phone.
- A widget (#14) [can't use an app's own letters](https://developer.android.com/develop/ui/compose/glance/build-ui), so it has the phone's. It uses our colours.

### Spacing and corners

| Spacing | dp | For |
|---|---|---|
| `xs` | 4 | Between lines that belong together. Above and below the lines across the screen |
| `s` | 8 | Between cards, buttons and chips. Between a sign and its text |
| `m` | 12 | Between parts of a form or page. Inside cards at the top and right. The side of the list on Today |
| `l` | 16 | The side of every other page. Inside cards at the left. Inside sheets and lines |
| `xl` | 24 | Around a whole page that is empty or failed |

| Corner | dp | `Shapes` | For |
|---|---|---|---|
| `label` | 10 | `extraSmall`, `small` | Labels, small menus |
| `field` | 14 | `medium` | Fields and chips |
| `button` | 16 | (own) | All buttons |
| `card` | 20 | `large`, `largeIncreased` | Cards and messages |
| `dialog` | 28 | `extraLarge` and larger | Dialogs, and the top of sheets |

Lines are 1 dp `outlineVariant` around a card, 1.5 dp `outline` around an outlined button, 2 dp `primary` around the chosen chip, 3 dp `primary` around the next meal, and 3 dp `error` around something that must be answered.

### Icons

[Material Symbols](https://github.com/google/material-design-icons), *Rounded*, weight 400, stored one by one as vector drawables. Outlined, but filled for `check_circle`, `error`, `warning` and the chosen part in the bar. `pets` looks the same filled and outlined, so there the colour, the field behind it and the word show that it is chosen.

- Only in the bar, on states and messages, for back and close, for the check in a chosen chip, and as an arrow on rows and fields that open something. Never alone, except back, close and the arrow.
- 24 dp. Beside text 20 sp, so that it grows with the text, and in line with the first line of it. 40 dp for the check mark on a given meal.
- Used: `home`, `pets`, `group`, `arrow_back`, `close`, `chevron_right`, `keyboard_arrow_down`, `check`, `check_circle`, `radio_button_unchecked`, `do_not_disturb_on`, `error`, `warning`, `info`, `cloud_done`, `cloud_off`, `cloud_upload`, `sync`. `bar_chart` comes with #15 (weekly overview).

Rubik comes with the SIL Open Font License 1.1, and the icons with the Apache License 2.0. Both texts, with the makers' names, lie as files in the app and beside the originals in the repo.

### Buttons

| Kind | Looks | When |
|---|---|---|
| Filled | `primary` | The one thing the page is for: *Given* on the next meal, *Save*, *Log weight* |
| Tonal | `secondaryContainer` | Several answers that are equally good, such as in the sheet for toilet. Quick buttons |
| Outlined | Edge in `outline`, text in `primary` | Everything else you can do. *Given* on other meals. *Same meal* and *Fed twice*, which must look equally strong |
| Text | Text in `primary` | Small corrections: *Undo*, *Change*, *Eaten?*, *Other choices*. *Cancel* |
| Removing | `errorContainer` | Only where something is really removed. The *Remove* that opens the question is outlined |

- At most one filled button on a page.
- On a red or yellow field, outlined and text buttons take the field's own text colour, also for the edge. `primary` can't be read there.
- At least 48 dp high, with 20 dp at the sides. *Save* and the main button of a page are 56 dp and as wide as the page. *Given* is at least 100 × 60 dp.
- States: ordinary, off, and saving. *Off* is Material's own. *Saving* is off, with a 24 dp loader before the word, and never narrower than the ordinary button.
- Text buttons on a card start in line with the text above, 20 dp apart, and are still 48 dp to touch.

### The parts

Every part takes all its text and state from outside. **Keeps its height** means that it takes the room of the highest text it can show, worked out from the real names, so that nothing under it moves. A fixed height isn't enough, because text wraps.

| Part | Comes as | Notes |
|---|---|---|
| Page frame | With the bar, or with back. With *Save* in a form | Title in `titleLarge`. *Save* stands in a field of `surfaceContainer`, above the keyboard |
| Whole page | Loading, empty, failed, lost access | In the middle: title, what it means for the dog, one filled button |
| Button | The five kinds above | A larger size with `titleMedium` |
| Icon button | Back, close | 48 dp, with words for TalkBack |
| Card | Ordinary, next, asks something, done | Edges as above. *Done* has the colour of the page, so that it steps back |
| Message | Red, yellow, news. With or without buttons | Red: ordinary card, 3 dp edge, sign and title in `error`. Yellow: `warningContainer`, no edge. News: ordinary card |
| Status line | Up to date, checking, not sent, not up to date, both | **Keeps its height.** The page's own colour, but `errorContainer` when not up to date |
| Message line | None, news, needs an answer | **Keeps its height**, at least 48 dp. `error` on `surfaceContainerLow`, with a line above, only for what choice 4 says is red. News is `onSurface` with `info`. *View* is in `primary` |
| Not saved | One, several, sending again, something that can't be read | `errorContainer`, at the bottom of the screen. It makes the list shorter from below, so the meals stay where they are |
| State label | Given, not logged, skipped | #15 adds one for uncertain |
| List row | With a second line. An arrow, a value or a switch at the end | At least 64 dp. Several rows share one card, with lines between. The switch is for #10 (reminders) |
| Section heading | | `titleSmall` in `onSurfaceVariant` |
| Field | Empty, filled, being typed in, wrong, off. Text, number, code | Outlined. The mistake is said under the field with `error`, never only by colour. The form moves to the first mistake |
| Date and time field | The same | A field with `keyboard_arrow_down` that opens Material's picker. No longer a button |
| Choice chips | Chosen, not chosen, off | At least 48 dp to touch. The chosen one has a check, an edge and `secondaryContainer`. Also switches between dogs. On Today another dog can have a sign in `error` and the words *to answer* |
| List with explanations | Chosen, not chosen, wrong | One choice per row, each with a title and a few words. The whole row can be tapped. For the body check, where the words decide |
| Check box with text | On, off | The whole row can be tapped |
| Dialog | Question, removing, with a field, a form with a message, with a list | `surfaceContainerHigh`. The text scrolls, the buttons don't |
| Bottom sheet | | `surfaceContainerLow`. For toilet, sleep, activity and treats |
| Small menu | | `surfaceContainer`, rows of 48 dp. *Eaten?* |
| Quick button | | Tonal, at least 56 dp. The name in `labelLarge`, and how it stands under it in `bodyMedium` |
| Keeps its height | | One helper, `KeepsHeight`, used by the status line, the message line, the meal card and the choice of dog |

The meal card belongs to Today, and is built from the shared parts. Used in one place only: the growth chart (`primary` for the dots and, at 20 %, for what is expected) and the QR code (always black on white).

**The meal card keeps its height** in every state but *logged twice*. The measures below come from the drawings, with the time, person and foods that were used there. They are a check, not values to write in the code.

| dp | Normal text | Text at 2.0 |
|---|---|---|
| Meal card, two foods | 174 | 303 to 343 |
| Status line | 112 | 265 to 352 |
| Message line | 49 on a phone 411 dp wide, 57 on 360 | 93 to 135 |

Three meals then fit on a phone of 411 × 914 dp. On 360 × 914 dp the last *Given* fits with 5 dp to spare when the phone uses gestures. With Android's three buttons at the bottom, 19 dp of it are behind the bar. More is hidden when somebody in the household has a very long name, because then every card is higher. The bar takes 80 dp, and the top of Today is 56 dp instead of 64 to give some of it back. At 2.0 the two lines can take half the screen, so keep their texts short.

### The dog that wags its tail

Logre has a dog of its own, since the name means to wag. It sits, it is black, and we drew it. `ui/LogresDog.kt` is the only place that draws it.

| Colour | | For |
|---|---|---|
| Coat | `#1F1D28` | The dog |
| Ear and far leg | `#353348` | So that the black isn't only a hole with a nose. The muzzle is `#2D2B3B` |
| Curls | `#555375` | On the ear `#716E96`. The line of the thigh is `#666389`, and the mouth `#A09DC0` |
| Eye | `#C08A54` | The edge of the eye. The pupil is `#120E10`, and the light in it `#FFFAEE` |
| Nose | `#0D0C12` | The light on it is `#8A88A8` |
| Light edge | `#E2D6C2` | Around the whole dog in dark mode, where it would vanish. Warm and not blue, so it can't be taken for a button |
| Middle blueberry | `#7C87D4` | **Only** behind the dog in the app icon. `primary` is too dark for a black dog. In the app, blue means that it can be tapped, so this one is never used there |

They belong to the drawing and are not in the theme. Nothing else uses them.

- **The start picture** is the dog on `surface`, light and dark, and it stands still. If it moved, Android would keep it for up to half a second even when the app is ready sooner, and nobody should wait for a tail.
- **The icon** also has a version in one colour, for phones that give all icons the same colour.
- **Where:** the app icon and the start picture, loading, on Today when every meal is given, and when there is no dog in the app yet. Also on the first page, with *Start* and *Join a household*, on the page for somebody who has just joined, and in the weekly overview (#15) before there is a week to show.
- **Loading a page:** 120 dp, with the word *Loading* under it, so that it is understood when the dog stands still. Only when loading has lasted 0.3 seconds. Most of it is over before that, and to draw the dog made the app start 0.1 seconds slower. While the app starts, it is as large as in the start picture and in the same place. Beside something else on a page it is 40 dp, with the word after it.
- **In a button** it is the whole dog in one colour, `onSurfaceVariant`, not only the tail. It is 24 dp.
- **On a page of its own** it is 148 dp, above the title. When the text is larger than 1.3 times, the text gets the room instead.
- **Somebody who has just joined** sees *You have joined* once, with the dog and a button to Today. Whoever starts a household goes straight to it.
- **The wag** is a clear, happy swing, about three in two seconds. It runs for as long as something loads. Elsewhere it runs for about two seconds when the page opens, and then stops. Movement that isn't loading and lasts more than five seconds [must be possible to stop](https://www.w3.org/WAI/WCAG22/Understanding/pause-stop-hide.html).
- **On Today** only when every meal is given, the phone is up to date and there are no messages. A skipped meal doesn't count. It is 48 dp, at the right end of the space that the status line keeps anyway, so nothing moves. When the text needs that room, the dog isn't shown.
- **Never** beside a warning or a question, or where it could look like an answer to whether the dog has eaten.
- It can't be tapped, and TalkBack doesn't read it. Loading is read as *Loading*. It stands still when animations are turned off.

### Turned down

- **Colours from the wallpaper:** two phones would look like two apps, and a red wallpaper gives buttons that look like warnings.
- **Green for what can be tapped,** as in the first icon: too close to *given*.
- **Black, white and clear blue:** easy to read, but not cosy. **Oat and purple with pink warnings:** warm, but the pink didn't fit, and warnings stood out the least.
- **Petrol on cream, and denim on honey:** petrol is nearer to the green, and yellow messages stand out less on a yellow page. **Blueberry on pale oat:** less warm.
- **Rounder corners:** buttons, labels and chips all become pills. **Less round:** not cosy.
- **The phone's own letters:** no character. **Nunito:** its letters are so tall that the grams must shrink.
