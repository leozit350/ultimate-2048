# Ultimate 2048

A 2048 game with several rule sets, for Android and the browser. One Kotlin Multiplatform engine runs the rules, the random tiles, undo, saves and the board animation for both apps.

**Play it in the browser: https://leozit350.github.io/ultimate-2048/**

> [!IMPORTANT]
> **AI use disclaimer.** This project was built with extensive use of AI coding tools. Most of the code, tests and documentation in this repository were written by an AI assistant under human direction, and have not had a full line-by-line human review. Read and test the code with that in mind before reusing it.

## Modes

- **2048**: the classic game.
- **Threes**: 1 and 2 make 3; equal tiles of 3 and up merge; tiles step one cell per move.
- **Fibonacci Add**: neighbouring Fibonacci numbers merge into the next one.
- **Negative**: signed tiles. Equal tiles of the same sign merge, and equal opposites cancel into a zero tile.
- **Negative Positive**: signed tiles where any two tiles of the same sign merge by adding (−2 and −4 make −6). Exact opposites (+8 and −8) delete each other and leave the cell empty, so later tiles in the line slide into the space. Opposites of different sizes do not interact. New tiles are ±1 to ±4 with equal odds. A merge scores the new tile's size; a deletion scores the pair's combined size.

## Features

- Boards from 2 to 8 cells wide and high.
- Undo with a chosen depth (none, 1 move, 5 moves or unlimited).
- Seed options:
  - **Set seed**: you type the seed.
  - **Random seed**: a new seed is drawn when the run starts.
  - **Random**: every tile is rolled fresh, so an undo rerolls the next tile.
- With either seeded option, a move's new tiles depend on the seed, the direction and the board the move left. Undoing and replaying the same moves gives the same tiles, and a different move rolls new ones.
- In the web app: optional special cells and spawn rules (blockers, several tiles per move, no tiles after moves).
- Saved runs with Continue, a saved-games list and a star to keep a run.
- One animation engine for every mode. A sliding tile shows its own value, and the merge result appears when the merge grows, so unequal merges never show the result twice.

## Layout

| Path | Contents |
|---|---|
| `shared/` | The engine (`game2048` package): rules, random tiles, undo journal, save format, board animation, screen layout and touch handling. Tests in `shared/src/commonTest` run on the JVM, JS and Wasm. |
| `android/` | The Android app (Jetpack Compose setup screens and a custom view for the board). |
| `web/` | The browser app: `index.html`, `app.js`, `store.js`, `style.css`, and `web/bridge`, the Kotlin/JS bridge to the engine. |
| `tools/serve_web.py` | Local web server for `web/dist` that disables browser caching. |
| `.github/workflows/pages.yml` | Builds the web app and deploys it to GitHub Pages. |

## Building

You need JDK 21 and an Android SDK with platform `android-35` (set `ANDROID_HOME`). Gradle and the Node.js used by the JS tests are downloaded automatically.

Tests:

```
./gradlew :shared:allTests
./gradlew :android:testDebugUnitTest
```

Android debug APK (written to `android/build/outputs/apk/debug/android-debug.apk`):

```
./gradlew :android:assembleDebug
```

Web app (written to `web/dist`):

```
./web/build.sh
node web/test/node-check.mjs
python3 tools/serve_web.py --bind 127.0.0.1 8000
```

The web build needs the Android SDK too, because Gradle configures every module of the project.

## GitHub Pages

The live site is https://leozit350.github.io/ultimate-2048/. `.github/workflows/pages.yml` runs on every push to `main` and can also be started by hand. It builds `web/dist`, runs the web checks and deploys the result. All paths in the web app are relative, so it works under the repository's Pages path.

To turn it on once: in the repository settings, open **Pages** and set **Source** to **GitHub Actions**.

## Fonts

The game screen uses open-source fonts, bundled with their licences:

- ClearSans Bold (Apache License 2.0), `android/src/main/assets/fonts`
- Font Awesome 4.7 (SIL Open Font License 1.1), `android/src/main/assets/fonts`
- Roboto Regular (Apache License 2.0), web only, `web/fonts`

## License

MIT, see `LICENSE`. The bundled fonts keep their own licences.
