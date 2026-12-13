# Project rules for AI agents

## Versioning & backwards compatibility

喵时 is **past launch for local data**. Treat on-device user content as durable.

### Data / Room (hard rules)

- Production baseline schema is **Room version 7**. Do not lower it.
- Never call `fallbackToDestructiveMigration` for versions ≥ 7. The only
  allowed destructive fallback is `fallbackToDestructiveMigrationFrom(…, 1..6)`
  for pre-launch demo installs.
- Every schema bump must:
  1. Raise `@Database(version = …)` by one
  2. Add an explicit `Migration(from, to)` in `TimeLogMigrations`
  3. Commit the new JSON under `app/schemas/`
  4. Add/extend a migration unit test that runs the upgrade on a real fixture
- Prefer additive changes (new tables/columns with defaults) over renames or
  drops. If a rename/drop is required, migrate data in SQL inside the Migration.
- Before starting a change that bumps the Room schema version, say so up front
  (one line) so the user can batch such changes.
- JSON export/import is the backup safety net (add/keep it); migrations are the
  primary path so users do not need to touch a file on every update.

### Code / UI

- Public API names may still be refactored when nothing user-visible breaks.
- Feature surfaces may evolve, but do not wipe or ignore existing Track /
  Session / Task list data to make a UI change easier.

Rewriting from scratch is still allowed for UI, not for silently discarding
stored sessions.

## Default delivery flow

After any code change that affects compiled output, the default expected
hand-off is:

1. `./gradlew :app:testDebugUnitTest :app:assembleDebug` (unit tests must pass)
2. `adb install -r app/build/outputs/apk/debug/app-debug.apk`
3. `adb shell am start -n com.mokietales.miaoshi/com.mokie.timelogdemo.MainActivity`
4. Verify the process is alive and no fresh crash logs.

applicationId is `com.mokietales.miaoshi` (do not change without an explicit user
request + migration plan). Kotlin packages remain `com.mokie.timelogdemo.*`.

The shortcut command from the user is "装一下手机" / "install to phone" — treat
that as the full sequence above. Do not ask for confirmation between steps.

## Tooling & paths

- JDK: `/Users/mokietales/dev/jdk17/Contents/Home`
- Android SDK: `/Users/mokietales/dev/android-sdk`
- Project lives at `/Users/mokietales/TimeLolg` (owned by `mokietales`, not
  the original `mokie` account). Do not touch `/Users/mokie/...` paths.

## Naming (post 2026-05-20 redesign)

| Concept | Name | 中文 |
|---|---|---|
| Bucket time accumulates into | **Track** | 跑道 / 主题 |
| One continuous logged time span | **Session** | 记录 |
| Apportionment row | **SessionTrackAllocation** | — |
| Playlist of tracks to work through | **Task list** | 清单 |
| Product name | **喵时** / **MiaoTime** | — |

A Session can apportion its time across multiple Tracks. The DAO enforces
`SUM(allocation.durationMs) == session.durationMs` strictly (no
"unattributed" time).
