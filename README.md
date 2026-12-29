# Logre

A private Android app for a household and its dogs: a shared daily meal plan that follows the growing puppy, logs and reminders.

- [Plan](docs/plan.md)
- [Data model](docs/data-model.md)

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
| `domain/` | Plain Kotlin: meals, dates and later the calculator and reminders |
| `app/` | Android app, Firestore and screens. `CLAUDE.md` says what each package holds |
| `firebase/` | Security rules and their tests |
| `originals/` | The whole font, how it is cut for the app, and the licences that the app carries |
