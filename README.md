# Time Manager — Android App

Native Android port of the desktop Time Manager (Python + PySide6) → Kotlin + Jetpack Compose.

## What it does (parity with desktop)

- Create **app / game / website** rules with daily + session limits, warnings, actions (`BLOCK`/`CLOSE`/`WAIT_FOR_SESSION_END`/`WARN_ONLY`) and modes (`NORMAL`/`STRICT`).
- **Schedules:** days (weekdays/weekends/custom) + time windows, including overnight `22:00–02:00`, timezone/DST aware, reboot-resilient. Several windows a day are supported.
- **Ready-made schedules:** import a weekly timetable from a JSON or CSV file (Schedules ▸ *Import schedule*) instead of retyping it per rule — same file format as the desktop app.
- **Study Mode:** `Active Studying` / `Passive Reading` / `Away` / `Not Studying` mapped onto the desktop enforcement state machine + idle detection.
- **Enforcement:** best-effort overlay + home navigation under normal permissions; optional Device-Owner hard suspend. Every enforcement logs `EXECUTED|SKIPPED|DEFERRED` with detail.
- **Tracking:** monotonic durations + local-day attribution with midnight splits; suspend/persist exactly as desktop tracker.
- **PDF Library:** internal reader via `PdfRenderer`, SAF import, no external app needed.
- **i18n:** English + العربية (RTL), instant switch, `supportsRtl`.
- Storage: Room DB v3 (mirrors desktop `schema.sql`), DataStore settings, encrypted floor file, validated backups via SAF. *Import* actually restores the backup's rules and daily usage (each rule is validated before anything is written).

## Ready-made schedules (import)

Schedules ▸ **Import schedule** reads a JSON or CSV timetable and applies it to
the rules it names.

```csv
rule,day,start,end
Instagram,MON,08:00,12:00
Instagram,MON,16:00,18:00
YouTube,WED,18:00,22:00
```

```json
{"version": 1,
 "rules": {"Instagram": {"days": ["MON", "WED"], "windows": [["08:00", "12:00"]]},
           "YouTube":   {"days": "EVERYDAY", "windows": []}}}
```

- Days: `MON`..`SUN`, `WEEKDAYS`, `WEEKENDS`, `EVERYDAY`, a comma list, or the
  Arabic day names. Times are 24h `HH:MM`; both empty means the whole day, and
  a window may cross midnight.
- `rule` may be `*` for every rule. Names match the rule name, then its
  package, domain or target; names that match nothing are listed and skipped.
- The whole file is parsed and validated before anything is written, so a typo
  names the row instead of half-applying a timetable.

See `docs/ANDROID_AUDIT_AND_MIGRATION_PLAN.md` (Phase A audit) and `FEATURE_PARITY.md` (repo root).

## Study plan (the exam period)

The desktop app imports a dated study plan (`instinct-study-plan/1`). The same
file imports here, unchanged:

**Study ▸ import** reads the plan, refuses the whole file if one entry is
unreadable (naming the entry), and adds the sittings it carries. Importing the
same file again adds nothing: every entry is keyed by a digest of its own
fields.

- **Today's sittings** are listed in time order, with what is due now, what was
  missed and what is done.
- **Start** opens the sitting: a countdown for its planned length, a pause, and
  an "open the book" button. The clock is read from the stored start of the
  current segment, so closing the app, sleeping the phone or a killed process
  does not lose or invent time.
- **The book** is the subject's PDF from the library. Pick it once per subject;
  the plan's own file name is linked automatically when a PDF of that name is
  already in the library. The reader opens at the page he last reached, else at
  the page the sitting's name carries ("صفحة 29 لصفحة 56").
- **What was done** is recorded per sitting: planned and studied seconds, the
  outcome (done, partly, skipped) and an optional note, listed under "Recent
  sittings".

Not in this build yet: closing disallowed apps during a sitting, the browser
allow-list, break screens, Pomodoro and the post-session questions.

## Requirements

- Android Studio Hedgehog+ / Gradle 8.10.2 / JDK 17
- Android SDK via `android-actions/setup-android@v4` on CI — no local `sdkmanager` install needed (the workflow passes `packages: 'platform-tools platforms;android-34 build-tools;34.0.0'`). For local builds, install via Android Studio SDK Manager or `sdkmanager`.
- Device: Android 8.0 (API 26) → 14+ (target 34)

## Build

```bash
# From the repository root (project is at the root; there is no android/ folder):
./gradlew assembleDebug   # APK at app/build/outputs/apk/debug/app-debug.apk
./gradlew test            # JVM unit tests (schedule/state-machine/tracker/policy)
./gradlew connectedAndroidTest  # instrumented (DB migrations, SAF on device)
```

No signing config committed — debug keystore is auto-generated. Release signing is documented in `BUILD.md`.

## CI

GitHub Actions (`.github/workflows/android.yml`):

1. `actions/checkout@v4`
2. `setup-java@v4` (Temurin 17, Gradle cache)
3. `android-actions/setup-android@v4` with `packages: 'platform-tools platforms;android-34 build-tools;34.0.0'` (provisions SDK and accepts licenses — **no manual `sdkmanager` step**; the deprecated `tools` package is not requested)
4. `gradle/actions/wrapper-validation@v3` + `chmod +x ./gradlew`
5. `./gradlew assembleDebug` → uploads `app-debug.apk` as artifact
6. `./gradlew testDebugUnitTest` → uploads test results

> **Fix for previous failure:** `setup-android@v3` defaulted to `sdkmanager tools ...`, but Google no longer serves the legacy `tools` package, so `sdkmanager` failed with `Failed to find package 'tools'` (exit 1). Fixed by upgrading to `setup-android@v4` and listing the required packages explicitly. The Gradle project is at the repository root, so the workflow runs `./gradlew` there (no `android/` working-directory).

## Run

1. Install APK: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
2. Open **Time Manager** → complete **Permissions** onboarding (Usage Access → Notifications → Overlay → Battery exemption).
3. Create a rule → verify dashboard progress + warning notifications.
4. For strongest enforcement, see `PERMISSIONS.md` (Device Owner via ADB).

## Project layout

```
. (repo root)
├── app/
│   ├── src/main/java/com/timemanager/android/
│   │   ├── domain/      # Pure Kotlin: Rule/Schedule/TimeUtils/StateMachine/Policy/Tracker/Pause/StudyMode
│   │   ├── data/        # Room entities/DAOs, Repository, DataStore
│   │   ├── monitor/     # UsageMonitor, ActivityResolver, RuleEngine, EnforcementExecutor
│   │   ├── service/     # TimeManagerService (FG), BlockOverlayService
│   │   ├── receiver/    # BootReceiver
│   │   ├── util/        # AlarmScheduler, AppLock
│   │   └── ui/          # Compose: Dashboard, RuleEditor, Schedules, PDF, Settings, Permissions, Stats
│   ├── src/test/        # JVM unit tests
│   └── src/androidTest/ # Instrumented tests
└── docs in repo: BUILD.md, PERMISSIONS.md, FEATURE_PARITY.md
```

## Testing on device

Use `connectedAndroidTest` on a real device to validate:
- `UsageStatsManager` foreground detection vs real app switching
- Overlay enforcement vs various launchers
- Reboot reschedule (`BOOT_COMPLETED`) and timezone change
- PDF reopen after permission revoke

Unit tests already pin schedule/overnight/state-machine/accounting logic (see `TESTING.md`).
