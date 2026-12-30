# Logre

A private Android app for a household and its dogs: a shared daily meal plan that follows the growing puppy, logs and reminders.

- [Plan](docs/plan.md)
- [Data model](docs/data-model.md)
- [How it should be to use](docs/design.md)

## You need

- JDK 25
- Node 22 or newer
- Android SDK with platform 37.1 and build tools 37.0.0, found through `ANDROID_HOME` or `local.properties`
- An emulator or phone with Android 13 or newer

Run `npm ci` once in `firebase/`.

## Run the app

Debug builds use local Firebase emulators, never a real project.

```sh
cd firebase && npm run emulators
```

In another terminal:

```sh
adb reverse tcp:8787 tcp:8787
adb reverse tcp:9787 tcp:9787
./gradlew :app:installDebug
```

The emulators forget everything when they stop, but the app remembers its household. After restarting them, clear the app's data.

## Install on real phones

Two things live outside the repo, in `~/logre-release`, and must never be committed or sent to anyone: `google-services.json` from Firebase, and the signing key `logre-key.p12`. `release/build.sh` puts each finished version in `built/` there. Set `LOGRE_RELEASE_DIR` to use another folder. Work from the newest `main`, with JDK 25 first in `PATH`.

**The rules always go out before the app.** The server refuses what its rules don't know, so a new app with old rules can't save. `release/build.sh` stops when the rules in the project aren't the same as here.

### The first time

1. Send the rules, with the project ID from Firebase. Sign in with `npx firebase login` first.

   ```sh
   cd firebase && npm run rules:deploy -- <project-id>
   ```

   It only sends the rules that are in `main` on GitHub now. It also stops if the project has no database, because Firebase's own command would then make one in the USA, for good. `npm run rules:check -- <project-id>` compares without changing anything. New rules can take some minutes to work.

2. Build. It asks for the key's password, and says what is missing if something is.

   ```sh
   release/build.sh
   ```

3. On each phone, turn on *USB debugging* under *Developer options*. A Samsung phone may also refuse until *Auto Blocker* is off, under *Security and privacy*. Turn both back when you are done.
4. Connect one phone at a time, and run the `adb install -r` line that the script printed. It should say `Success`.
5. Start a household on one phone. On the other, choose *Join a household* with an invite from *Household*.

### Update both phones

1. Raise `logre.version` in `gradle.properties` by one, in the PR that is to be released. It is both the version code and the name. The script refuses a version that is already built, and Android refuses a lower one.
2. Get the newest `main`. Send the rules, build, and install on both phones as above.

The household, the dog, the logs and what hasn't been sent yet stay on the phone.

### If an update is bad

- **Never uninstall Logre, and never clear its data.** That loses the phone's place in the household, and everything it hasn't sent. The phone must then be invited again.
- An older version can't be put back over a newer one. Android refuses it.
- Go forwards instead: take the bad change back in a PR (`git revert`), raise `logre.version`, and build and install as an update. The phone keeps everything.
- Leave the rules as they are, unless they are what is wrong. Phones may have logs on their way that older rules would refuse.
- Until the new version is on the phones, write meals down on paper and log them afterwards.

If the key or its password is lost, no installed app can ever be updated. Nothing is copied to a new phone, neither through Google's backup nor through a transfer from the old phone. A new phone is invited from *Household* on another member's phone.

## Test

| What | Command |
|---|---|
| Domain logic, screen states and screens without a phone | `./gradlew :domain:test :app:testDebugUnitTest` |
| Style and Android Lint | `./gradlew ktlintCheck :app:lintDebug` |
| Security rules | `npm test` in `firebase/` |
| Tests of the security tests | `npm run sabotage` in `firebase/` |
| App on a device or emulator | `npm run test:android` in `firebase/` |

`npm run test:android` runs every test. CI splits them over three machines. To run one of those parts, such as the second of three: `ANDROID_SHARD=2/3 npm run test:android`.

`./gradlew ktlintFormat` fixes most style errors.

### Pictures of the parts

The unit tests draw every part in `app/src/main/kotlin/logre/app/ui`, and the screens in their main states, and compare them with the pictures in `app/src/test/pictures`. When something looks different, the test fails, and `app/build/reports/pictures` shows the old, the new and the difference side by side. In CI, download `build-reports` from the run.

If the new look is right, store it and commit the pictures with the change:

```sh
./gradlew :app:recordRoborazziDebug --tests 'logre.app*PicturesTest'
```

A new part, or a new state of one, goes in `PartSheets.kt` under `app/src/debug`. The pictures, the previews in Android Studio and this gallery all draw from there:

```sh
./gradlew :app:testDebugUnitTest --tests 'logre.app.ui.GalleryTest' -Plogre.gallery="$HOME/.local/share/logre/gallery"
```

Then open `index.html` in that folder.

## Layout

| Folder | Contents |
|---|---|
| `domain/` | Plain Kotlin: meals, dates, the calculator, and later reminders |
| `app/` | Android app, Firestore and screens. `CLAUDE.md` says what each package holds |
| `firebase/` | Security rules, their tests, and the commands that send them and compare them |
| `release/` | Builds, checks and signs the app for real phones |
| `originals/` | The whole font, how it is cut for the app, and the licences that the app carries |
