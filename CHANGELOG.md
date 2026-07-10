# Changelog

## 2.0.0 — 2026-07-10

Major upgrade of YCOM ("You Can't Outrun Me!") from 1.0. All features below
are covered by the JUnit 5 suite (185 tests + 3 stress tests).

### Gameplay

- **Game modes**: ENDLESS (no forced win, chapter-based pacing), TARGET RUN
  (classic 10,000-point win) and DAILY CHALLENGE (one fixed seed per UTC
  day, same track and theme for every player).
- **Continuous difficulty curve** replaces the old stepped +0.1/8s speed-up;
  named chapters (with HUD banner) drive pacing, obstacle mix and events.
- **Flow combo system**: near-misses, coin streaks and boosted smashes build
  a flow meter with a score multiplier; taking a hit resets it.
- **Branch gates & event segments**: fork chunks let you pick a risk/reward
  lane; timed event segments (coin rush, sweeper waves) spice up long runs.
- **Expanded missions**: pool grown to 12+ templates, 3 drawn per run with
  live HUD progress and coin payouts.
- **First-run tutorial**: guided lane-change/jump/slide/pickup practice on
  first launch, replayable from settings.
- **3-2-1-GO countdown** on run start and resume; losing window focus
  auto-pauses safely; death animation is skippable; quick restart (R).

### Persistence & fairness

- **Versioned JSON saves** with automatic migration from the legacy
  `accounts.dat` (PBKDF2 password hashes kept; plaintext legacy records
  upgraded on login).
- **Deterministic seeded RNG** end-to-end: a run's seed fully determines
  chunks, pickups and events — the foundation for daily challenges, replays
  and the stress validator.
- **Replay & ghost**: every run records inputs + seed; watch your best run
  back or race its ghost.
- **Chunk reachability validator** + 100k-seed stress profile
  (`./mvnw test -Pstress`) prove every generated track is survivable.

### Presentation

- **Themes**: CLASSIC_UKIYO_E, NEON_CITY (Tokyo night, cyan lanes), SUBWAY
  (procedural tunnel); daily mode derives its theme from the daily seed.
- **Settings screen**: volumes, fullscreen, FPS counter, UI scale, screen
  shake, color-blind assist, key rebinding, tutorial replay, debug overlay
  — persisted as versioned JSON.
- **Debug overlay**: version, FPS, render/physics p50/p95/p99 frame times,
  over-budget counts, backlog skips, session id, seed, object/particle
  counts, chapter and mode.

### Architecture

- Physics→render handoff via a sessionId-tagged `SnapshotChannel` (stale
  frames from a previous run are rejected after quick restarts).
- Physics catch-up burst limiting: sustained overload slows the game down
  instead of fast-forwarding it.
- `Config` is fully immutable; `PlayingState` split into testable
  JavaFX-free components (`DeathSequence`, `RevivePanelLayout`, …).
- Lightweight logging (`GameLog`): startup/run-start lines, physics-tick
  failures, rate-limited overrun warnings.
- `jpackage` installers: `packaging/build-installer.sh` (macOS dmg / Linux
  app-image) and `packaging/build-installer.ps1` (Windows msi).

## 1.0 — 2026-07-08

- Initial release: JavaFX Canvas 3D-perspective endless runner with
  accounts, shop, skins, power-ups, revive system, missions, leaderboard
  and chunk-based level generation.
