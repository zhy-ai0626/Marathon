# Changelog

## 2.1.0 — 2026-12-07

Major expansion featuring **11 rotating track themes with signature moving hazards**, the **Endless V3.5 Dueling N-step DQN agent**, and **pure-Java zero-dependency in-game AI modes**.

### Endless V3 / V3.5 AI & Training Platform

- **`obs_version = 3` (122-dim) & 20 Hz stride**: adds per-lane Top-2 obstacle lookahead, obstacle tail distance (`obstacleTailDistances`), vertical physics (`velocityY`, `slideRemaining`, `floorY`), 15 m fixed-scale + TTC channels, ego-centric relative slots, and `prev_action`, paired with configurable `ticksPerAction = 3` (20 Hz). Eliminates the 1 m ramp/container phantom-wall dead zone in live observation (`isContainerPassable`).
- **Dueling N-step Double DQN + calibrated DQfD warm-start** (`ai/train_endless_v3.py`, `GAMMA = 0.995`, `N_STEP = 6`): trains stably across high-speed Endless curriculum starts and 11-map rotation (`useThemeKits = true`).
- **11-map signature hazard projection & validator hardening**: arrival-window projections for `SwingingObstacle` (`xAfter`), `RollingObstacle` (`BASE_SPEED + ROLL_SPEED`), and `VerticalGateObstacle` (`willBlockAfter`), plus `ChunkValidator.validateEndlessNetClearance(Chunk)` (`>= 2.0 m` net clearance).
- **Physical roof-clearance masking (`mask_roof_sidestep`)**: locks lateral switches while `floorY > 0.05` and `(y - floorY) * 3.3 <= 0.15`, eliminating container roof side-step crashes (`0` container collisions across 350 evaluation episodes).
- **V3.5 11-map holdout performance** (120 s `MEDIUM`, `--use-theme-kits --auto-capsule-revive`):
  - `90000..90099`: **2241.60 m** mean (93% 30 s survival & 800 m arrival, 15/100 full 120 s completions)
  - `91000..91099`: **2128.27 m** mean (88% 30 s, 85% 800 m, 13/100 full, 8% greedy deaths)
  - `92000..92099` (fresh holdout): **2314.85 m** mean (median **2196.11 m**, 91% 30 s & 800 m, 16/100 full, 7% greedy deaths, vs `v3_rule` 1441.43 m)
  - `92000..92049` (**HARD** zero-shot): **1724.42 m** mean (78% 30 s & 800 m, 2/50 full, vs `v3_rule` 1105.33 m)

### Pure-Java In-Game AI Integration

- **Zero-dependency inference (`com.ycom.ai`)**: `DuelingQNet` loads the exported 642 KB float32 weight asset (`src/main/resources/assets/ai/endless_v3_dueling.bin`), verified within `< 1e-5` of PyTorch across all golden test vectors; `EndlessV3Observer` is shared with `TrainingRun` so live play and offline training never diverge.
- **AI 观战 (Watch AI)**: main-menu button launches an Endless run driven live by `AiActionInput` with automatic capsule revives, ESC pause/exit, and strict isolation from player account scores, wallet, daily leaderboard, and persistent replay store.
- **挑战 AI 影子 (Race AI Ghost)**: main-menu button (and `G` on the AI Spectator game-over screen) pre-simulates the AI via `AiGhostSimulator` on the exact same seed and 11-map biome rotation before the human run starts, so players race the AI's translucent ghost head-to-head.

### 主题关卡与专属障碍 (Maps 5 → 11)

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
  switching rules, asset licensing research, how to add a map) and `docs/AI_SHOWCASE.md` (Endless AI evolution & V3.5 benchmarks).
- Tests: 265 JUnit 5 tests + 4 stress tests (`./mvnw -o test -Pstress`) + 42 Python tests (`unittest discover -s ai`), including `DuelingQNetTest`, `EndlessV3ObserverTest`, `AiGhostSimulatorTest`, `TrainingObstacleKitObservationTest`, `TrackThemeTest`, and `ObstacleKitTest`.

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
