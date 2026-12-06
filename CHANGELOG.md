# Changelog

## Unreleased — 主题关卡与专属障碍

- **Maps 5 → 11**: added `DUNES_NIGHT` (沙海星夜), `BAMBOO_DAWN` (竹林晨雾),
  `GLACIER_PASS` (冰川极光), `LAVA_CAVERN` (熔岩洞窟), `CHANGAN_FESTIVAL`
  (长安灯会) and `ROUTE_66` (66 号公路), each with its own silhouette family
  (`DUNES` / `FOREST` / `GLACIER` / `CAVERN` / `WALL`), palette and track
  dressing. Endless mode now rotates through all eleven maps, one per 800 m
  zone.
- **`ObstacleKit`**: every map now has its own obstacle language, and four of
  them add a signature moving hazard — swinging lantern strings (长安灯会),
  rolling oil drums (66 号公路), rising obelisks (沙海星夜) and falling
  icicles (冰川极光). Signature hazards keep `AvoidMethod.CHANGE_LANE`, are
  strictly no harder than the static block they replace, and are chosen by a
  pure `(z, lane)` hash so replays and ghosts rebuild the same course.
  `EntityFactory` defaults to `JAPANESE`, so AI training harnesses are
  unaffected.
- **New obstacle art** for all themed kits (stone lantern, construction
  barricade, sandstone outcrop, ice shard, basalt block with glowing fissure),
  drawn procedurally with no new bitmap assets.
- **`ThemeDefinition` extended** with `EdgeDressing`, `SkyLayer`, `Weather`,
  `sceneryKeys` and `obstacleKit`, plus a fluent builder. The `RenderSystem`
  no longer special-cases individual theme constants (`CYBER_HIGHWAY` pylons
  and `SUNSET_SHRINE` scenery keys are now data).
- **New presentation layers**: baked star field with crescent moon, aurora
  ribbons, falling snow and rising embers; projected stalagmites for the
  cavern; a crenellated Chinese city wall with gate towers; dunes, bamboo
  groves and ice ridges as parallax silhouettes.
- **Main-menu map swatches**: eleven palette squares let players pick any map
  in one click; Daily Challenge keeps the day's map locked and dims the
  strip. The existing cycle button still works.
- **Horizon haze** is now a soft gradient instead of a hard-edged band.
- Docs: new `docs/MAPS.md` (catalog, obstacle kits, data model, integration,
  switching rules, asset licensing research, how to add a map).
- Tests: 244 → 254 (`TrackThemeTest` 14, new `ObstacleKitTest` 8).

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
