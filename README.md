# Logre

An Android app for a household and its dog. Everyone in the household sees the same meals, amounts and logs on their own phone.

**Built, but not in daily use yet.** [#7 (install on both phones)](https://github.com/marovs/logre/issues/7) says what is left. Until then, nobody should feed a dog by its numbers.

<p>
  <img src="app/src/test/pictures/today-page-en-dark-normal.png" width="250" alt="Today: three meals with grams of each food. Breakfast is given, and lunch is next">
  <img src="app/src/test/pictures/weights-page-en-dark-normal.png" width="250" alt="Weight and growth: the dog's weights on top of the growth that is expected">
  <img src="app/src/test/pictures/food-page-en-dark-normal.png" width="250" alt="Food and meals: the day's amounts, two foods and their shares of the energy">
</p>

The pictures are drawn by the tests. The dog, the people and the food in them are made up.

## What it does

- **Meals.** *Today* shows how many grams of each food every meal is, which meal is next, and when the dog was last fed. One tap logs a meal. When two people have logged the same one, the app asks whether the dog was fed twice.
- **Amounts.** Each phone works them out from the food and the dog: weight and expected adult weight for a puppy, target weight and activity for an adult. They follow a puppy as it grows. You can set them higher, lower or fixed, and compare them with the bag. The estimate follows FEDIAF's guidelines and is a starting point. How the dog grows, eats and looks counts for more.
- **Weight.** Shown together with the growth that is expected. An unusual weight isn't used before somebody has answered, and a lower one never gives a puppy less food by itself.
- **Food.** Dry and wet food can be mixed, one food can take over for another during some days, and part of the day's food can be set aside for treats.
- **Other logs.** Toilet trips, treats and body checks.
- **Sharing.** A phone joins the household with an invite code. There are no accounts. A household can have several dogs.
- **Without a connection.** Logs are kept on the phone and sent later. The app says when it may be behind the other phones, and when something wasn't saved.

It is in Norwegian Bokmål and English, and isn't in any app store.

Reminders come later, with the rest of [#1 (v1 epic)](https://github.com/marovs/logre/issues/1). Ideas for after that are in [#16 (after-v1 epic)](https://github.com/marovs/logre/issues/16).

## Read more

- [Plan](docs/plan.md): what was decided, and why
- [Data model](docs/data-model.md): what is stored, and how the food is worked out
- [How it should be to use](docs/design.md)
- [CLAUDE.md](CLAUDE.md): how the code fits together, and how changes are made and checked

## You need

- JDK 25, first in `PATH`
- Node 22 or newer
- Android SDK with platform 37.1 and build tools 36.0.0, found through `ANDROID_HOME` or `local.properties`. Its `platform-tools` in `PATH`, for `adb`
- An emulator or phone with Android 13 or newer

Run `npm ci` once in `firebase/`.

## Run the app

Debug builds use local Firebase emulators, never a real project. They are an app of their own, beside the real one.

```sh
cd firebase && npm run emulators
```

In another terminal:

```sh
adb reverse tcp:8787 tcp:8787
adb reverse tcp:9787 tcp:9787
./gradlew :app:installDebug
```

The emulators forget everything when they stop, but the app remembers its household. After restarting them, clear the debug app's data.

## Install on real phones

Two things live outside the repo, in `~/logre-release`, and must never be committed or sent to anyone: `google-services.json` from Firebase, and the signing key `logre-key.p12`. `release/build.sh` puts each finished version in `built/` there. Set `LOGRE_RELEASE_DIR` to use another folder. The script needs Linux, Python 3 and Android's build tools 37.0.0.

**The rules always go out before the app.** The server refuses what its rules don't know, so a new app with old rules can't save. `release/build.sh` stops when the rules in the project aren't the same as here.

**If the key or its password is lost, no installed app can ever be updated.** Keep a copy of both in a password manager.

### The first time

Follow the list in [#7 (install on both phones)](https://github.com/marovs/logre/issues/7), from making the Firebase project to checking the amounts on paper before the first meal. The region of the database, the app's ID and the signing key can never be changed later.

### A new version

1. Raise `logre.version` in `gradle.properties` by one, in the PR that is to be released. It is both the version code and the name. The script refuses a version that is already built, and Android refuses a lower one. If the version works out other amounts than before, [another number must be raised too](docs/data-model.md#when-an-app-is-too-old).
2. Get the newest `main`, without changes of your own. Send the rules, with the project ID from Firebase. Sign in with `npx firebase login` in `firebase/` first.

   ```sh
   npm run --prefix firebase rules:deploy -- <project-id>
   ```

   Never use Firebase's own `deploy`. In a project without a database it makes one in the USA, for good. This command stops instead, and only sends the rules that are in `main` on GitHub now. `rules:check` in its place compares without changing anything. New rules can take some minutes to work.

3. Build. It asks for the key's password, and says what is missing if something is.

   ```sh
   release/build.sh
   ```

4. On each phone, turn on *USB debugging* under *Developer options*. A Samsung phone may also refuse until *Auto Blocker* is off, under *Security and privacy*. Turn both back when you are done.
5. Connect one phone at a time, and run the `adb install -r` line that the script printed. It should say `Success`.

The household, the dog, the logs and what hasn't been sent yet stay on the phone.

### If an update is bad

- **Never uninstall Logre, and never clear its data.** That loses the phone's place in the household, and everything it hasn't sent. The phone must then be invited again. If no other phone is in the household, nobody can open it again.
- An older version can't be put back over a newer one. Android refuses it.
- Go forwards instead: take the bad change back in a PR (`git revert`), and release that as a new version. The phone keeps everything.
- Leave the rules as they are, unless they are what is wrong. Phones may have logs on their way that older rules would refuse.
- Until the new version is on the phones, write meals down on paper and log them afterwards.

### If the app says that something is wrong

Uninstalling helps with none of these.

- ***Update Logre on this phone:*** another phone has a version that works out other amounts, so this one shows none. Install the same version here. Look at the other phone before you feed the dog.
- ***Logre's settings on this phone are damaged:*** tap *Use the copy* if it is there. If not, make an invite under *Household* on another phone, tap *Set up Logre again*, and join with it. What was logged isn't affected.
- ***Something may not be saved, and can't be read:*** ask the others whether they are missing something, and log it again if they are. Then tap *View* and *Remove from the list*.

### A new phone

Nothing is copied to it, neither through Google's backup nor through a transfer from the old phone. It needs an invite. *New phone?* under *Household* says how.

## Test

| What | Command |
|---|---|
| Domain logic, screen states and screens without a phone | `./gradlew :domain:test :app:testDebugUnitTest` |
| Style and Android Lint | `./gradlew ktlintCheck :app:lintDebug` |
| Security rules | `npm test` in `firebase/` |
| Tests of the security tests | `npm run sabotage` in `firebase/` |
| App on a device or emulator | `npm run test:android` in `firebase/`. It uninstalls the debug app |

The last three start the Firebase emulators themselves, so stop `npm run emulators` first. `./gradlew ktlintFormat` fixes most style errors. `CLAUDE.md` has the commands for a single test, and says what CI does.

### Pictures

The unit tests draw the shared parts and the main screens, and compare them with the pictures in `app/src/test/pictures`. When something looks different, the test fails, and `app/build/reports/pictures` shows the old, the difference and the new side by side. In CI, download `build-reports` from the run.

If the new look is right, store it and commit the pictures with the change:

```sh
./gradlew :app:recordRoborazziDebug --tests 'logre.app*PicturesTest'
```

A new part, or a new state of one, goes in `PartSheets.kt` under `app/src/debug`. The pictures of the parts, the previews in Android Studio and this gallery all draw from there:

```sh
./gradlew :app:testDebugUnitTest --tests 'logre.app.ui.GalleryTest' -Plogre.gallery="$HOME/.local/share/logre/gallery"
```

Then open `index.html` in that folder.

## Layout

| Folder | Contents |
|---|---|
| `domain/` | Plain Kotlin: everything that decides something, such as dates, meals and the calculator |
| `app/` | The Android app: screens, and what stores and reads. `CLAUDE.md` says what each package holds |
| `firebase/` | Security rules, their tests, the emulators, and the commands that send the rules and compare them |
| `release/` | Builds, checks and signs the app for real phones |
| `originals/` | The whole font, how it is cut for the app, and the licences that the app carries |
