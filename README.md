# Crease Scorer

Offline Android scorer for T20, ODI and Test cricket. Kotlin, Compose and Room. Needs Android 8.0 or later.

## Build

- **Android Studio:** open this folder, let it sync, press Run.
- **Command line:** `./gradlew :engine:test :app:assembleDebug`
- **GitHub:** push to a repository. `.github/workflows/build.yml` tests the rules and attaches an APK to each run.

### Signing

CI signs with a permanent key from two repository secrets, `SIGNING_KEYSTORE_BASE64` and `SIGNING_PASSWORD`. The key is
a PKCS12 file with the alias `crease`. Keep a backup: builds signed with a different key cannot update an installed app.

## Structure

| Path | Purpose |
|---|---|
| `engine/` | Rules as a pure reducer, `Engine.apply(state, event)`. No Android dependencies. |
| `app/.../data/` | Room database, repository and first-launch seeding |
| `app/.../ui/` | Compose screens and view models |
| `scripts/` | Squad source text and the generator for `assets/seed.json` |

A match is stored as its setup plus an ordered event log. Scores are never stored as facts: they come from replaying
the log, and undo removes the last event. `matches.status` is only a cached line for the home list.

## Updating squads

Edit `scripts/seed_source.txt`, then run `python3 scripts/make_seed.py`. The seed loads on first launch only, so
installed copies keep their data. Squads can also be edited in the app.

## Rule notes

- Format differences live in `Rules.kt`, based on ICC men's playing conditions from October 2026.
- Shortened ODI powerplays use rounded fifths. Check them against the match referee's sheet.
- Time-wasting offences are counted per innings. Fielding offences restart after 80 overs in Tests.
- DLS figures are entered by hand. League-only rules, such as Impact Player and Power Surge, are not included.

## Changing stored data

Event and rule classes are saved as JSON. Give any new field a default value, and keep existing class names, so old
matches still load. Table changes need a Room migration.
