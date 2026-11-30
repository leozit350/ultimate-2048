# Ultimate 2048

A 2048 game with several rule sets, for Android and the browser. One Kotlin Multiplatform engine runs the rules, the random tiles, undo, saves and the board animation for both apps.

**Play it in the browser: https://leozit350.github.io/ultimate-2048/**

**Android: download the latest APK from [Releases](https://github.com/leozit350/ultimate-2048/releases/latest).**

> [!IMPORTANT]
> **AI use disclaimer.** This project was built with extensive use of AI coding tools. Most of the code, tests and documentation in this repository were written by an AI assistant under human direction, and have not had a full line-by-line human review. Read and test the code with that in mind before reusing it.

## Modes

- **2048**: the classic game.
- **Threes**: 1 and 2 make 3; equal tiles of 3 and up merge; tiles step one cell per move.
- **Fibonacci Add**: neighbouring Fibonacci numbers merge into the next one.
- **Negative**: signed tiles. Equal tiles of the same sign merge, and equal opposites cancel into a zero tile.
- **Negative Positive**: signed tiles where any two tiles of the same sign merge by adding (−2 and −4 make −6). Exact opposites (+8 and −8) delete each other and leave the cell empty, so later tiles in the line slide into the space. Opposites of different sizes do not interact. New tiles are ±1 to ±4 with equal odds. A merge scores the new tile's size; a deletion scores the pair's combined size.
- **Elements** (being playtested): every tile is a power of two with an element, Fire, Water or Grass. Equal tiles of one element merge. Fire beats Grass, Grass beats Water and Water beats Fire: a tile that slides into a tile it beats, of equal or lower value, turns that tile into its own element (the tile keeps its value, and nothing is removed). A converted or merged tile is locked for the rest of the move. New tiles are 2 (90%) or 4, with a random element. Merges score as in 2048; conversions score nothing. The game ends when the board is full and no merge can ever happen again, that is, when no two neighbouring tiles share a value; conversions alone do not keep it going. Special cells and spawn rules are off in this mode.

- **Clash** (being playtested): Elements without conversions. Equal tiles of one element merge. Equal tiles of different elements merge only when the tile sliding in beats the tile it hits, and the result takes the winner's element (Fire 8 sliding into Grass 8 makes Fire 16); the other way round, the tiles just stop. Bot playtests put it at about the same difficulty as Elements.
- **Party** (being playtested): classic 2048 with special tiles mixed in. About one new tile in 14 is special:
  - **Wild** doubles any tile up to 256 (it does not merge with bigger tiles).
  - **Bomb** clears the walls and the tiles of 64 or less directly beside the tile it hits. Bigger tiles survive, and a bomb scores nothing.
  - **Wall** never moves and crumbles after 10 moves. Its label counts down.
  - **2→4** turns a 2 into a 4.
  - **Split** breaks a tile into two halves, if there is room beside it.

  Party picks its own special tiles, so the special cell and spawn options do not apply.
- **Light** (being playtested): tiles are coloured light, shown in their own colour with their level in the middle. New tiles are red, green or blue. Two different primaries make yellow, cyan or magenta, and two different of those make white. A primary never merges with a secondary, and only white levels up: two equal whites make the next level. Make white 8 to win. New tiles favour the colours the board is short of.
- **Prism** (being playtested): Light where every colour levels up. Two equal tiles of any colour make the next level of that colour, and colours mix only at the same level (red 2 and green 2 make yellow 2). Make white 5 to win.

## Features

- The setup screen shows the main modes (2048, Threes, Fibonacci Add and Negative) as buttons; the others are under **More**, a menu with a one-line description of each.

- Boards from 2 to 8 cells wide and high.
- Undo with a chosen depth (none, 1 move, 5 moves or unlimited).
- Seed options:
  - **Set seed**: you type the seed.
  - **Random seed**: a new seed is drawn when the run starts.
  - **Random**: every tile is rolled fresh, so an undo rerolls the next tile.
- With either seeded option, a move's new tiles depend on the seed, the direction and the board the move left. Undoing and replaying the same moves gives the same tiles, and a different move rolls new ones.
- In the web app: optional special cells and spawn rules (blockers, several tiles per move, no tiles after moves). A fixed blocker never moves, so a swipe that only pushes against blockers is not a move, and the game ends when no swipe changes the board.
- Saved runs with Continue, a saved-games list and a star to keep a run.
- One animation engine for every mode. A sliding tile shows its own value, and the merge result appears when the merge grows, so unequal merges never show the result twice.

## Party balance

Party's numbers (how often each special tile appears, how long a wall lasts, the wildcard and bomb limits) were tuned with a bot that played thousands of seeded games. A strong bot reaches 2048 in about 65% of Party games against 49% in classic 2048, and a weak bot in about 18% against 13%, so Party is a little more forgiving than classic. Early versions showed why the limits are needed: uncapped wildcards made tiles over a million, bombs that clear everything around them made games that never end, and walls that never crumble ended most games in about 100 moves. These are bot results; human playtesting may still change them.

## Light and Prism balance

Light and Prism were tuned with the same bot. With red, green and blue spawning at random, Light games lasted about 180 moves, because the board fills with colours that cannot pair up. Favouring the colours the board lacks (and the primaries that make the rarest secondary) brings Light to about 540 moves; spawning secondaries or whites made it worse. Prism stays at about 150 moves whatever the spawns, because equal colours merge on their own and every level then needs its own partners. The win levels are set so a strong bot wins about a third of Light games (white 8) and half of Prism games (white 5).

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

## Android builds and versions

`.github/workflows/android.yml` runs on every push to `main` (and can be started by hand). It runs the tests, builds a release APK and publishes it as a GitHub release.

- Every build has the version `1.0.N`, where `N` is the number of commits on `main`. `N` is also the Android `versionCode`, so each build installs as an update over the previous one.
- The APK file is named after its version (`ultimate-2048-1.0.N.apk`), the release is tagged `v1.0.N`, and the setup screen shows the version at the bottom.
- Local builds are `0.0.0-dev` unless you pass `-PappVersionCode=<n> -PappVersionName=<name>`.

Releases are signed with the project's key, which comes from four repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | The keystore file, Base64-encoded |
| `ANDROID_KEYSTORE_PASSWORD` | The keystore password |
| `ANDROID_KEY_ALIAS` | The key alias |
| `ANDROID_KEY_PASSWORD` | The key password |

Without them the workflow still builds and keeps the APK as a workflow artifact, but signs it with a throwaway debug key and publishes no release. Keep a backup of the keystore: an Android app can only be updated by APKs signed with the same key.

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
