# How Logre should be to use

How the app works for the person holding the phone: what each screen is for, how you move, and what it does when something goes wrong. `docs/data-model.md` decides what is stored and calculated, and wins where they differ. The looks (colours, text styles, spacing, icons, components) come in their own section at the end, from #57 (how it should look).

**Decided by Martin on 2026-12-29:** yes to all six choices below and to the rule for *Next*, "for now, we may revisit later once the app is installed and tested". Nobody has used the app on a real phone yet, so the first weeks of real use may change them. Until then, don't reopen one without new facts.

The choices were made from pictures, which are not in the repo. What mattered in them is written here. The app doesn't work like this until the issues are done.

## What comes first

1. Has the dog eaten, how much, and who gave it
2. Which meal is next, and logging it with one tap, half asleep and with one hand
3. That the phone may not know everything, when it isn't up to date

Nothing may hide these, or make a wrong tap easier.

## 1. Moving around: a bar at the bottom

Three parts now: **Today**, **the dog** (its name, or *Dogs* when there are several) and **Household**. **Overview** comes second in the bar with #15 (weekly overview). Five is the most it can hold, so other new things go inside a part.

- The bar is hidden while a form is open. The bar for what wasn't saved stands right above it.
- A tap in the bar only changes the page. It never logs anything.
- The words in it grow to 1.3 times at most. At 2.0, *Husstand* is cut off.

**Why:** it is always in the same place, near the thumb, and shows what the app has. Google advises a bar for [three to five parts of equal importance](https://developer.android.com/develop/ui/compose/components/navigation-bar), and says that [the top is a reach](https://developer.android.com/design/ui/mobile/guides/layout-and-content/layout-and-nav-patterns).

**Turned down:** tabs along the top (the last ones are off the screen, and it is far to reach). A menu behind a button (one more tap, and you don't see what is in it. On websites, hidden menus made things [almost half as easy to discover](https://www.nngroup.com/articles/hamburger-menus/)).

### The map

| Part | Holds |
|---|---|
| **Today** | The meals, the form for one meal, how much was eaten, *Why this much?*, messages, earlier meals. Later toilet (#8), treats (#11) and sleep and activity (#12) |
| **Overview** | With #15 (weekly overview): the week, and everything that was logged |
| **The dog** | *Log weight* at the top. Weight and growth, food and meals, about the dog, add another. Later food change and body check (#11), and health (#13) |
| **Household** | People, invitations, change phone or household. Later reminders and their status (#10) |

Welcome, with *Start* and *Join a household*, comes before all this and has no bar.

## 2. Today: same places, the next meal stands out

From the top:

1. The dog and the date. The dog switcher, when there are several
2. *Last fed 12:10 by you*, and under it whether the phone is up to date (choice 6)
3. The line about messages (choice 4)
4. The meals, always in the order of the plan
5. Quick buttons (choice 5), then the messages

**A meal card** has the name and time, the grams, and one line that says how it stands. *Given* is large and on the right. The text buttons are at the bottom left.

| The meal | Says | Buttons |
|---|---|---|
| Next | *Next* by its name, and as below | *Given*, filled. *Other choices* |
| Its time hasn't come | *Not given yet* | *Given*, outlined. *Other choices* |
| Its time has come | *Not logged*, in a marked field | The same |
| Logged by you | *Given 12:10 by you*, and a check mark | *Undo*, *Change*, *Eaten?* |
| Logged by somebody else | *Given 07:05 by Bo*, and a check mark | *I fed it too*, *Change*, *Eaten?* |

- **Every card is equally high in all these states**, also in Norwegian and with large text. Then a log from another phone moves nothing. With large text, *Given* gets a line of its own under the text.
- **Undo is far from where *Given* was**, so a slow second tap doesn't undo the meal and lead to a second one.
- Undoing somebody else's meal takes two taps, through *Change*.
- *Not logged* is all the app knows. It never says that the dog should be fed, because somebody may have done it without logging.
- Three meals fit on a phone of 411 × 914 dp without scrolling, at normal text size.
- **An exception:** a meal logged twice may need a higher card. The tap guard covers it.

**Last fed** is the latest meal that counts as given, and who gave it (`doneBy`), not who logged it. Skipped and undone ones don't count, and treats don't either. For a meal answered *same meal*, it is the entry that counts. From yesterday it says so, and before that it gives the date.

**Why:** you get the answer without reading the cards, and no button changes its meaning. **Turned down:** as it was (all meals look alike, and *Given* for dinner is off the screen once two meals are logged). One large card for the next meal (when somebody else logs dinner, the card becomes another meal under your finger, against #39, still meals).

### Which meal is *Next*

1. It is the unlogged meal closest in time, before or after now.
2. If two are equally close, it is the one further down the list.
3. A meal is never next when a meal further down that day is logged.
4. Only meals of today, by the household's clock, can be next. Until 04:00, none is while a meal from yesterday isn't logged.
5. If none is left, none is marked.

Skipped, logged by several and unreadable count as logged. Undone doesn't. The rule is per dog. It only decides what stands out: every unlogged meal keeps its *Given* in the same place.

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
- Leaving a form where something was changed asks first: *Discard what you have entered?*
- Ask *are you sure?* only when something can't be undone, such as removing a person.
- *Save* is at the bottom of the form, always visible, and above the keyboard.

**Why:** people [stop reading questions about routine things](https://www.nngroup.com/articles/confirmation-dialog/), and a message that disappears [doesn't give everybody enough time](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html). **Turned down:** undo in a message that goes away, and asking before every log.

## 4. Warnings and questions: a line at the top, details under the meals

- The line is always there and always equally high. It says what it is about, how many there are, and whether one needs an answer. *View* goes to it.
- Questions come before news. A question is answered where it stands, also the one about a weight.
- *Was the dog fed twice?* stands on the meal itself.
- Red only when a question can affect the food, something wasn't saved, or the phone isn't up to date. The words always say it too.

**Why:** #39 (still meals) and #34 (notices when a weight changes the food) solved this on purpose. This keeps their place. **Turned down:** a page of their own (far from the meal, and easy to put off). Above the meals (moves them when a message comes).

## 5. Quick buttons: under the meals

Toilet, sleep and treats each get a button that also says how it stands: *Toilet, 2 h 10 min ago*. A tap on toilet opens a sheet from the bottom, where one more tap says what happened. Each comes with its own issue: #8 (toilet), #11 (treats), #12 (sleep and activity).

**Turned down:** a floating button (it can cover *Given*, and says nothing about the last time). Fixed above the bar (takes room from the meals all the time, and only one is left with large text).

## 6. Not up to date: a clear field with the time

- The line under *Last fed* always says how it stands: *Up to date*, or *Not up to date since 14:02. Others may have fed the dog.* Then the whole field is marked, and the line above says *Last known: fed 12:10 by you*.
- When the app has just opened, the server hasn't answered yet. It then says that it is checking, and the time of last contact. It isn't marked until a few seconds have passed, or it would flash at every start.
- It also says when a log on this phone hasn't been sent.
- The space is always kept, so nothing moves. *Given* still takes one tap.

**Why:** a meal can look as if nobody gave it, and that must be seen before the food is in the bowl. **Turned down:** small grey text, as it was. Asking before every log offline (it comes too late, and people stop reading it).

## The same everywhere

- **Loading, empty, failed:** what happened, what it means for the dog, and one button for what to do. The same parts on every page.
- **One word for one thing.** *Change* (*Endre*) replaces *Correct*, *Edit*, *Rett* and *Rediger*. *Undo* (*Angre*) takes back what somebody did. *Delete* and *Remove* stay for foods and weights, and for people.
- Everything works in both languages, with text at 2.0, on a phone 360 dp wide, with TalkBack, and with one hand. Buttons are [at least 48 dp](https://developer.android.com/develop/ui/compose/accessibility/api-defaults).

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
- *Not synced yet*, and the bar for what wasn't saved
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

Seconds are not measured. That needs a person and a real phone.

## How it should look

Comes from #57 (how it should look).
