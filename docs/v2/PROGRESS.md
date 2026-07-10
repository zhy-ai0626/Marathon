# YCOM V2.0 Progress Log

## Slice 0 — Toolchain (DONE, 2026-07-10)

- Branch `feat/ycom-v2` created off `main` @ `c0b2256`
- `pom.xml`: version `2.0.0`, `maven.compiler.release=21` (replaces source/target 24)
- Full `javac --release 21` compile: clean, no Java 22+ syntax present
- Maven Wrapper added (`mvnw`, `.mvn/wrapper`, Maven 3.9.11)
- Verified: `./mvnw test` → 46/46 pass, BUILD SUCCESS
- `docs/v2/IMPLEMENTATION_PLAN.md` written with audit results and slice order

## Slice 1 — Settings system (DONE, 2026-07-10)

- New package `com.ycom.settings`: `GameSettings` (immutable, sanitized clamps),
  `KeyBindings` (2 slots/action, duplicate rejection), `GameAction` enum,
  `SettingsRepository` (settings.json, schemaVersion=1, atomic write, corrupt →
  `.corrupt` backup, newer schema → read-only defaults), `SettingsService`
  (single owner, update() sanitizes + applies + persists)
- New `com.ycom.util.Json`: dependency-free JSON parser/writer
- `AudioManager.applyVolumes(master,bgm,sfx)`: live volume fields replace Config
  constants; defaults (0.5/1.0/1.0) reproduce legacy 0.40/0.30/0.18 exactly
- `GameApp.applyFullscreen(boolean)` (FX-thread-safe, stage field)
- `GameLoop`: `SettingsService.init()` at startup
- `SettingsState` UI (StateId.SETTINGS, registered in GameStateManager, SETTINGS
  button on main menu): volume/scale steppers, toggles (FPS/fullscreen/shake/
  colorblind), key rebinding with press-capture + conflict message, restart
  tutorial, back
- `InputSystem.pollFirstJustPressed()` for rebind capture
- Verified: `./mvnw test` → 54/54 pass (46 baseline + 8 SettingsRepositoryTest)
- Not yet consumed elsewhere (later slices): uiScale rendering, screenShake,
  colorBlindAssist, tutorialCompleted, keyBindings in gameplay (Slice 2)

## Slice 2 — Input buffer + rebindable keys (DONE, 2026-07-10)

- New `com.ycom.settings.InputBuffer`: tick-based press buffer, BUFFER_TICKS=8
  (~133 ms at 60 Hz, inside the 100–150 ms window), deterministic (no wall clock)
- `InputSystem`: per-action buffers for JUMP/SLIDE ticked in `update()`;
  new API `isActionPressed` / `isActionJustPressed` / `consumeBufferedAction`
  (buffered for JUMP/SLIDE, rising-edge fallback otherwise); `reset()` clears buffers
- `Player.updateInput()`: lane moves via `isActionJustPressed(MOVE_LEFT/RIGHT)`,
  jump/slide via `consumeBufferedAction(JUMP/SLIDE)` gated on grounded —
  same-tick jump+slide semantics preserved; buffer stays intact while airborne
- `PlayingState:95`: pause via `isActionJustPressed(PAUSE)` (rebindable)
- `PausedState:30`: resume via SPACE or rebindable PAUSE action (ESCAPE remains
  the default secondary PAUSE binding, so behavior is identical until rebound)
- Rebindable scope: 5 GameActions only; menu/back (Q/ESC), revive (Y/C/N/ESC)
  and login typing keys stay hardcoded by design
- New `InputBufferTest` (6 tests): window consume, expiry, once-per-press,
  re-press re-arm, clear, no-press
- Verified: `./mvnw test` → 60/60 pass, BUILD SUCCESS

## Slice 3 — Countdown, safe resume, death-skip, quick restart (DONE, 2026-07-10)

- New `com.ycom.core.ResumeCountdown`: pure dt-driven 3-2-1-GO timer
  (3×0.8 s steps + 0.5 s GO = 2.9 s), `displayText()`, `stepProgress()` for
  the pop animation, JavaFX-free
- `PlayingState`: countdown branch in `update()` freezes the simulation
  (`isPhysicsUpdating()` false during countdown, so the snapshot stays put);
  `beginResumeCountdown()` (resumes BGM), `requestAutoPause()` (volatile flag,
  set on FX thread, consumed on physics thread); `drawResumeCountdown()`
  overlay (dim + popping number, GO! in green); revive (capsule/coin) now
  resumes through the countdown; PAUSE during countdown re-pauses cleanly
- Death animation skippable: any key or click after 0.5 s jumps to GAMEOVER;
  "PRESS ANY KEY TO SKIP" hint drawn after the delay
- `PausedState.resumePlaying()`: SPACE / PAUSE action / RESUME click all arm
  the countdown before switching back to PLAYING
- `GameOverState`: RUN AGAIN (R) button + R/ENTER quick restart → same
  difficulty via `PlayingState.resetGame()` (well under 5 s); BACK TO MENU
  moved to y=750 (white), SPACE/Q still quit to menu
- `GameApp`: `stage.focusedProperty` listener auto-pauses a live run on
  window focus loss (safe resume via countdown)
- New `ResumeCountdownTest` (6 tests)
- Verified: `./mvnw test` → 66/66 pass, BUILD SUCCESS

## Slice 4 — First-run tutorial (DONE, 2026-07-10)

- New `com.ycom.core.TutorialController`: pure action-gated step machine
  (MOVE_LEFT → MOVE_RIGHT → JUMP → SLIDE), each step waits for the actual
  bound action, 0.6 s "GREAT!" ack between steps, re-startable
- `PlayingState`: `resetGame()` arms the tutorial when
  `settings.tutorialCompleted` is false; tutorial branch freezes the run
  (session not updated; snapshot keeps publishing so the frozen world renders);
  PAUSE still works during the tutorial; on finish →
  `SettingsService.update(withTutorialCompleted(true))` + 3-2-1-GO countdown
- `drawTutorial()` overlay: dim + TUTORIAL title, "PRESS <bound keys>"
  (live from KeyBindings, so rebinds show correctly), "TO <label>",
  STEP x OF 4 progress, green GREAT! ack
- Restart path already wired: Settings → RESTART TUTORIAL sets the flag false;
  next run re-enters the tutorial
- New `TutorialControllerTest` (6 tests): inactive start, first step,
  wrong-action rejection, ack + no double-advance, full sequence, restart
- Verified: `./mvnw test` → 72/72 pass, BUILD SUCCESS

## Slice 5 — DifficultyCurve + RunDirector chapters + HUD phase (DONE, 2026-07-10)

- New `com.ycom.core.DifficultyCurve`: continuous `timeScale()` (linear
  interpolation of the legacy step function, clamped to MAX_TIME_SCALE) and
  `dangerBudget()` (base 0.35/0.50/0.65 per difficulty + 0.45 growth over
  120 s); pure functions of (difficulty, elapsed) — deterministic
- `TimeManager.update()`: discrete step calc replaced by
  `DifficultyCurve.timeScale(difficulty, elapsedTime)` — speed now ramps
  smoothly instead of jumping every interval
- New `com.ycom.system.RunDirector`: chapters WARM-UP (12 s, ×0.55) then
  repeating RHYTHM (20 s, ×0.85) → PURSUIT (15 s, ×1.00) → SPRINT (8 s,
  ×1.20) cycle; `chapterAt(elapsed)` pure/deterministic
- `ChunkPicker.pick()`: danger heuristic (`danger(c)` = hazard-entity count
  × 0.18, capped 1.0 — JUMP/SLIDE/LANE_BLOCK/MOVING/CONTAINER specs) filtered
  against `dangerBudget × chapter.dangerMultiplier`; existing empty-avail
  fallback (pool.get(0)) covers over-filtering; powerup chunks unaffected
- `PhysicsSnapshot` + `chapterLabel` component; sole construction site
  `GameSession.snapshot()` passes `RunDirector.chapterAt(elapsed).label`
- `HudRenderer`: new "PHASE: <label>" row under CAPSULES (panel 280/230)
- GameplayTuning split: not needed as a separate class — DifficultyCurve
  already isolates the run-pacing math from Config's static constants
- New `DifficultyCurveTest` (7) + `RunDirectorTest` (5)
- Verified: `./mvnw test` → 84/84 pass, BUILD SUCCESS

## Slice 6 — Chunk reachability validator + stress profile (DONE, 2026-07-10)

- New `com.ycom.system.ChunkValidator`: geometry checks (hazards strictly in
  [0,length], collectibles ±3 overhang for coin arcs, lanes in [-1,1],
  positive length/weight) + conservative lane-walk reachability — clusters
  hazards within 1.0 z, LANE_BLOCK impassable, action obstacles survivable
  in-lane, 2.0 z-units required per lane change, every entry lane must
  survive every cluster; `validate(Chunk)` + `validateAll()`; never runs in
  the game loop
- `ChunkPicker`: new seeded constructor `(difficulty, pool, Random)` —
  existing ctor delegates with `new Random()`, behavior unchanged
- New `ChunkValidatorTest` (8): all 30 library chunks valid, all-lane wall
  rejected, no-running-room rejected, enough-room accepted, action walls
  accepted, hazard out of bounds, lane out of range, arc overhang tolerance
- New `ChunkGenerationStressTest` (@Tag("stress"), 3 tests): seed sweep
  (valid picks at 6 sample times × all difficulties), seeded determinism,
  SceneScheduler 500-chunk long-run stream validity
- `pom.xml`: surefire `groups`/`excludedGroups`/`ycom.stress.seeds` wired to
  properties; default excludes `stress`; `-Pstress` profile runs the sweep
  with 100 000 seeds (verified: 3/3 pass, <1 s)
- Verified: `./mvnw test` → 92/92 pass; `./mvnw test -Pstress` → 3/3 pass,
  both BUILD SUCCESS

## Slice 7 — Flow combo + near-miss events + branch gates (DONE, 2026-07-10)

- New `com.ycom.event.NearMissEvent(obstacleId, avoidMethod)` record
- New `com.ycom.system.NearMissDetector`: after collision resolution, a
  JUMP/SLIDE obstacle passing fully behind the player in the player's own
  lane (|dx| < LANE_WIDTH/2) publishes NearMissEvent exactly once per
  obstacle id (counted set pruned against live obstacles)
- New `com.ycom.system.FlowSystem`: meter 0..1 — near-miss +0.34, coin
  +0.04, decay 0.06/s, any PlayerHitEvent dumps to 0; tiers at
  0.25/0.60/0.95 map to score multipliers ×1.25/×1.5/×2.0
- `ScoreSystem`: new `setFlowMultiplier` — distance score now scales by
  player multiplier × flow multiplier (bonus/coin points unaffected)
- `GameSession`: wires detector + flow after `collisionSystem.update()`;
  `PhysicsSnapshot` + `flowMeter`/`flowMultiplier` components
- `HudRenderer`: new "FLOW: 1.50x  68%" row under PHASE (panel 320/270)
- `ChunkLibrary` branch gates (B5): `BRANCH_GATES_TRIPLE` (ALL_DIFF, 20 z,
  unlock 10 s — slide lane / jump-arc lane / free coin lane, pick your
  gate) and `RISK_REWARD_GATE` (MED_HARD, 16 z, unlock 25 s — center
  LANE_BLOCK, jump lane pays 4 coins, safe lane pays 1); both registered
  in ALL and covered by the validator + stress sweep
- New `FlowSystemTest` (7) + `NearMissDetectorTest` (4)
- Verified: `./mvnw test` → 103/103 pass; `-Pstress` → 3/3 pass (new
  chunks validated across 100 000 seeds)

## Slice 8 — Game modes + expanded mission pool (DONE, 2026-07-10)

- New `com.ycom.core.GameMode` enum: `TARGET_RUN` (classic win at
  GAME_WIN_SCORE) and `ENDLESS` (never wins, high-score chase);
  `winReached(int)` + `next()` for the menu toggle
- `GameSession`: new mode-aware constructor (old signature delegates with
  TARGET_RUN); `isWinReached()` now `mode.winReached(score)`;
  `PhysicsSnapshot` + `modeLabel` component
- `PlayingState`: remembers the current mode across quick restarts
  (`resetGame(difficulty, mode)` overload)
- `MainMenuState`: "MODE: TARGET RUN / MODE: ENDLESS" toggle button above
  the difficulty label; chosen mode passed into the run
- `HudRenderer`: new "MODE: <label>" row under FLOW (panel 360/310)
- New `com.ycom.system.mission.MissionHistory`: remembers template picks
  of the last 5 runs; `recencyRank` orders "never used, then least
  recently used" so picking degrades gracefully when the pool is smaller
  than the window
- `MissionService`: pool expanded 5 → 13 templates (coins 25/60, distance
  1500/3000, score 3000/6000, 3 power-ups, 2 magnets, 2 speed boosts,
  near-miss 5/12 via the new NearMissEvent, smash 2/5); picking shuffles
  then stable-sorts by history rank; default ctor shares one history
  across runs, seeded test ctor stays memory-less (behavior-compatible)
- New `GameModeTest` (3); `MissionServiceTest` +4 (pool ≥12, near-miss
  mission, 4 runs × 3 all-distinct while pool lasts, LRU fallback after
  exhaustion)
- Verified: `./mvnw test` → 110/110 pass; `-Pstress` → 3/3 pass

## Slice 9 — Versioned JSON save migration (DONE, 2026-07-10)

- New `com.ycom.account.SaveMigration`: versioned JSON persistence for
  accounts (`accounts.json`, schemaVersion 1: `username`, `passwordHash`,
  `coins`, `capsules`, `highScore`, `ownedSkins[]`, `selectedSkin`,
  `headStarts`) plus the one-time migration from the legacy
  semicolon-delimited `accounts.dat`
- Migration: runs only when `accounts.json` is absent and `accounts.dat`
  exists (idempotent — a newer JSON store is never overwritten by a stale
  legacy file); parses legacy lines with the old tolerance (4/5/8 fields,
  malformed lines skipped); credentials pass through verbatim (PBKDF2
  hashes kept, plaintext passwords still upgraded on next login as
  before); the consumed `accounts.dat` is renamed to
  `accounts.dat.migrated` as a byte-identical backup
- Saves are atomic (temp file + fsync + ATOMIC_MOVE, same idiom as
  `SettingsRepository`) and copy the previous JSON to
  `accounts.json.bak` first; an unparseable store is moved aside to
  `accounts.json.corrupt` instead of crashing; a newer `schemaVersion`
  logs a warning and loads known fields only
- `AccountStore`: `load()` now migrate-then-read-JSON, `save()` delegates
  to `SaveMigration`; public API, validation rules, `last_user.txt` and
  the `ycom.data.dir` override are unchanged
- `AccountStoreTest`: hash assertions repointed from `accounts.dat` lines
  to `accounts.json`; legacy-format and plaintext-upgrade tests now
  exercise the real migration path end-to-end
- New `SaveMigrationTest` (9): 8-field/5-field/4-field legacy lines,
  plaintext + hashed credentials verbatim, idempotency + stale-file
  protection, malformed-line skipping, backup-on-save + no temp residue,
  corrupt-store quarantine, full round trip (skins/wallet/head starts)
- Verified: `./mvnw test` → 119/119 pass

## Slice 10 — Deterministic RNG + UTC daily seed challenge (DONE, 2026-07-10)

- New `com.ycom.core.DailySeed`: seed = first 64 bits (big-endian) of
  SHA-256 over `"YCOM|daily|" + ISO date + "|rules-v2"`; `RULES_VERSION`
  constant so rule changes bump the course on purpose; `todayUtc()` /
  `today()` — everyone in the world shares the same course per UTC date
- New `com.ycom.core.RunRng`: master seed → named independent `Random`
  streams (`masterSeed ^ FNV-1a64(name)`); streams `gameplay`, `spawn`,
  `particles`, `missions` — adding a consumer never perturbs the others
- Full seeding chain (legacy ctors delegate with `new Random()`, behavior
  unchanged): `GameSession` 7-arg seeded ctor → `GameWorld.setRandom()`
  (`RandomItem` rolls now `world.random()`, ThreadLocalRandom removed),
  `SpawnSystem(world, diff, rand)` → `SceneScheduler(diff, rand)` → both
  `ChunkPicker`s, `ParticleSystem(rand)` (7 `Math.random()` calls replaced),
  `MissionService.seededShared()` — no wall-clock/`Math.random()` left in
  gameplay generation
- New `com.ycom.core.GameMode.DAILY` ("DAILY CHALLENGE"): never wins;
  menu mode button cycles TARGET_RUN → ENDLESS → DAILY
- New `com.ycom.core.DailyChallengeStore`: independent local daily board
  (`daily_challenge.json`, schemaVersion 1, `ycom.data.dir` override, atomic
  write + `.corrupt` quarantine — same idioms as SaveMigration); one PB
  entry per UTC date: date, seed, score, distance, missions, reviveUsed,
  username; seed serialized as a *string* (Json parses numbers as doubles,
  which would corrupt 64-bit seeds)
- `PlayingState`: DAILY runs start from `DailySeed.today()`; settlement
  routes the score to the daily board only — `profile.settleRun(0, ...)`
  still pays coins/capsules but the normal high score is untouched;
  `RunSettlement.newHighScore` now means "new daily PB" for daily runs
- `GameSession`: `seed()`, `distanceMeters()`, `missionsCompletedCount()`,
  `reviveUsed()` accessors for the daily entry
- `MainMenuState`: daily card (shown when mode = DAILY) with UTC date,
  "RESETS IN HH MM" to next UTC midnight, today's PB (score + distance),
  and "high score unaffected" note
- New `DailySeedTest` (4: hard-coded SHA-256 vector `2026-07-10 →
  0xCEE35349ADF26EC1` pins cross-JVM/restart stability, same-date
  stability, 60 consecutive dates distinct, midnight-race tolerance),
  `DeterministicRunTest` (4: same seed → identical 300-chunk sequence,
  different seeds diverge, RunRng streams stable + independent),
  `DailyChallengeStoreTest` (5: PB-only per date, per-date independence +
  ordering, full-precision seed survives restart, corrupt quarantine,
  empty board), `GameModeTest` +1 (daily never wins, 3-mode cycle)
- Verified: `./mvnw test` → 133/133 pass; `-Pstress` → 3/3 pass

## Slice 11 — Replay recording + ghost playback (DONE, 2026-07-10)

- New `com.ycom.system.ActionInput` interface (`isActionJustPressed`,
  `consumeBufferedAction`, `hasBufferedAction`) — the simulation's input
  seam; `InputSystem implements ActionInput`, and `GameWorld`/`GameSession`/
  `EntityUpdateContext` now consume the interface, so a recorded script can
  drive the exact same simulation the keyboard does
- New replay serialization layer: `ReplayHeader` (formatVersion 1, game
  version 2.0.0, seed, mode, difficulty, theme, skin, tick rate, start
  time, duration, daily date + rules version, head start, starting
  balances, final score/distance), `Replay` (header + tick-indexed input
  events — inputs, never positions), `ReplayCodec` (JSON with the seed as
  a *string* to dodge the double-precision parser, SHA-256 checksum;
  corrupt/tampered/old-version files return null with one readable
  `[YCOM] Ignoring replay:` log line), `ReplayStore`
  (`~/.marathon_runner/replays/`, `ycom.data.dir` override, atomic
  tmp+move writes, pruned to the best 10 per mode, `bestFor` +
  `bestDaily(date, rulesVersion, difficulty)` lookups)
- Example on-disk shape: `{"formatVersion":1,"seed":"-3538230860059218239",
  "mode":"ENDLESS","events":[{"t":12,"a":"JUMP"}],"checksum":"<sha256 hex>"}`
- New `ReplayRecorder`: samples the live `ActionInput` immediately before
  every physics tick; records MOVE_LEFT/MOVE_RIGHT rising edges and
  JUMP/SLIDE buffer entries (presses buffered across countdown/pause
  boundaries are kept); `markRevive` stamps capsule/coin revives at their
  post-death tick
- New `ScriptedInput implements ActionInput`: feeds recorded events back
  tick by tick through the same `InputBuffer` type the live input uses
- New `ReplayPlayer.simulate(replay)`: re-runs a fully isolated seeded
  `GameSession` (new 8-arg ctor with `isolatedMissionHistory` — a
  memory-less `MissionService` so ghost sims never touch the shared
  anti-repeat history; SFX muted via new `AudioManager.setSfxMuted`)
  into a `GhostTrace` of per-tick poses, capped at 36 000 ticks; runs
  *before* the live session is created because `TimeManager` is static
- Ghost rendering: `GhostTrace.Sample` travels as the 18th
  `PhysicsSnapshot` component; `RenderSystem.drawGhost` draws the correct
  pose sheet at 0.45 alpha, skipping samples behind the camera — the ghost
  is a pure render overlay indexed by `session.ticks()` (no collision, no
  coins, no missions, no score)
- `PlayingState`: records every run and saves the replay at settlement
  (`saveReplay()` → `ReplayStore.shared()`); DAILY runs auto-load today's
  best ghost when date + rulesVersion + difficulty match; ghost races
  restart on the *replay's* seed (`resetGameAgainstGhost`)
- `GameOverState`: new "RACE GHOST (G)" button (shown only when a replay
  of the finished run exists) restarts the same seed against your own
  ghost
- New `ReplayCodecTest` (5: full-header round trip, tampered events
  rejected, unsupported format rejected, garbage JSON safe, checksum
  stability), `ReplayStoreTest` (5: save/list, best-10 prune per mode,
  bestFor, bestDaily matching, corrupt file ignored), `ReplayRecorderTest`
  (5: rising-edge ticks, buffer-entry dedupe, unbuffered press, revive
  marks, complete header), `ReplayPlayerTest` (3: bit-identical
  re-simulation determinism, duration cap, non-positive duration),
  `GhostIsolationTest` (3: live–sim–live leaves live outcomes unchanged,
  isolated sessions reroll identical missions for one seed, shared
  sessions keep cross-run mission memory)
- Verified: `./mvnw test` → 154/154 pass; `-Pstress` → 3/3 pass

## Slice 12 — Theme system: CLASSIC_UKIYO_E / NEON_CITY / SUBWAY (DONE, 2026-07-10)

- New package `com.ycom.theme`:
  - `ThemeDefinition` — immutable record of one theme's visual recipe
    (background asset key, sky gradient, silhouette colors, ground, fog
    color+strength, road texture flag + procedural track surface/lane
    colors, scenery/tunnel-ribs/chevrons flags, obstacle tint, HUD accent,
    optional BGM file, `Silhouette` enum PEAKS/SKYLINE/TUNNEL). Optional
    members are nullable and every consumer falls back to the classic
    look/sound — a missing asset can never blank the screen or crash.
  - `TrackTheme` enum — CLASSIC_UKIYO_E (existing art, unchanged),
    NEON_CITY (Tokyo night photo `东京夜景.jpg` + dark blue palette, cyan
    lane lines, blue fog, skyline parallax with lit windows), SUBWAY
    (fully procedural tunnel: ceiling+pillars backdrop, perspective ribs,
    yellow lane lines and forward chevrons as direction cues). API:
    `label()`, `definition()`, `fromId(String)` (null/unknown → classic),
    `next()` cycle, `dailyTheme(long seed)` (deterministic, floorMod).
- Settings: `GameSettings.selectedTheme` (new ctor param + `withSelectedTheme`,
  `sanitized()` normalizes via `TrackTheme.fromId(...).name()`);
  `SettingsRepository` persists `selectedTheme` (schema stays 1, missing key
  defaults to classic).
- Rendering (`RenderSystem`): new `(canvas, skin, theme)` ctor (old ctors
  delegate with classic). Frame order now: cached sky (theme asset or
  vertical sky gradient) → per-frame parallax midground (`dx = -cam.x*6`,
  silhouette switch) + themed ground + horizon line → track (classic keeps
  the textured road; textureless themes get a filled perspective road
  polygon with edge/lane lines in theme colors) → tunnel ribs (SUBWAY) →
  scenery (classic only) → horizon fog band (gradient, theme color/strength)
  → objects with optional obstacle tint overlay → ghost → particles → HUD.
  HUD accent color comes from the theme (`HudRenderer(Color accent)`).
- Audio: `AudioManager.setThemeBgm(file)` — optional per-theme BGM with
  silent fallback to `BackgroundMusic.wav` when the file is missing; no-op
  when the target track is already loaded, so same-theme restarts never
  restart the music.
- Menu: theme cycle button (top-right, mirrors the MODE button); in DAILY
  mode it displays the fixed "TODAY'S THEME: …" derived from the daily
  seed instead of the personal selection.
- `PlayingState.resetGame` resolves the run theme (DAILY →
  `TrackTheme.dailyTheme(DailySeed.today())`, otherwise the saved
  selection), swaps BGM, builds the themed `RenderSystem`, and the replay
  header now records the actual theme instead of hardcoded
  `"CLASSIC_UKIYO_E"`. Themes are presentation-only: no collision,
  spawning, or fairness change (the run seed and simulation never read
  theme state). All three themes are available from the start.
- Assets: registered `bg_neon_city` → existing `东京夜景.jpg` (previously
  unused); no new binary files needed.
- Tests: `TrackThemeTest` (6: fromId fallback + round-trip, next() cycle,
  deterministic dailyTheme incl. negative seeds, every definition complete,
  classic keeps legacy look) and 2 new `SettingsRepositoryTest` cases
  (selectedTheme JSON round-trip; invalid/missing theme sanitizes to
  classic)
- Verified: `./mvnw -q compile` green; `./mvnw test` → 162/162 pass;
  `-Pstress` → 3/3 pass

## Slice 13 — Architecture/perf cleanup: snapshot channel, PlayingState split, debug overlay, logging (DONE, 2026-07-10)

- Snapshot handoff (`com.ycom.core.SnapshotChannel`): replaces the old
  static `snapshotRef` with an instance channel wired GameLoop →
  GameStateManager → PlayingState. Every snapshot is tagged with the run's
  sessionId (AtomicLong bumped in `resetGame`), so after a quick restart or
  state switch `latest(mySessionId)` returns null instead of a stale frame
  from the previous run; `PlayingState.render` early-returns on null.
- Loop observability (`com.ycom.core.FrameMetrics`): 240-sample ring buffer
  per loop with p50/p95/p99 percentiles, over-budget counting (render budget
  = 2 physics periods ≈ below 30 FPS; physics budget = 1 period) and a
  once-per-second `summarize()` publishing a volatile `Summary` for
  cross-thread reads. The previously unused clamped `elapsed` in
  `GameLoop.handle` now feeds the render metrics.
- Catch-up limiting: a physics tick starting < half a period after the
  previous one is a backlog (executor catch-up) tick; more than 3 in a row
  are skipped and counted (`backlogTicksSkipped`), so a long stall slows the
  game down instead of fast-forwarding the world.
- `Config` is now fully immutable: mutable `SHOW_FPS` removed (GameLoop
  reads `SettingsService.get().showFps` per frame; `SettingsService.apply`
  no longer writes Config) and `GAME_VERSION = "2.0.0"` added.
- PlayingState split (E1) into JavaFX-free components:
  - `DeathSequence` — death/win animation timing (3.5 s duration, 0.5 s
    skip grace, clamped progress), replacing the dyingAnimation/deathTimer/
    isWin field cluster.
  - `RevivePanelLayout` — revive-prompt geometry (centered 760×820 panel,
    three stacked 660×108 buttons, 18 px gaps) plus `decide(...)` input
    arbitration (Y-with-availability → C → N/ESC → click top-to-bottom),
    replacing the private ButtonRect/geometry methods.
- Debug overlay (E3): `DebugOverlay` panel showing version, FPS,
  render/physics p50/p95/p99 + over-budget counts, backlog skips, session
  id, seed, object/particle counts, chapter and mode; toggleable via new
  settings row 8 「调试信息面板」 (`GameSettings.debugOverlay`, persisted;
  settings rows tightened 72→64 px so nothing overlaps the tutorial button).
- Logging (E4, `com.ycom.util.GameLog`): startup version line, run-start
  line (version/session/seed/mode/difficulty/theme), physics-tick failure
  with stack trace, and ≥5 s rate-limited tick-overrun warnings. No
  per-frame spam; exceptions are no longer swallowed by the physics loop.
- Tests (23 new): `FrameMetricsTest` (4: exact percentiles, ring wrap,
  strict over-budget, published-after-summarize), `SnapshotChannelTest`
  (5: match, stale-session rejection, null ignored, clear, empty),
  `DeathSequenceTest` (6: defaults, win flag, skip grace, finish threshold,
  clamped progress, cancel), `RevivePanelLayoutTest` (8: centering,
  stacking/containment, hit box, key priority/availability, click order,
  none) and 1 extended `SettingsRepositoryTest` pair (debugOverlay default
  false + JSON round-trip).
- Verified: `./mvnw -q compile` green; `./mvnw test` → 185/185 pass;
  `-Pstress` → 3/3 pass

## Slice 14 — jpackage installer + docs + final verify (DONE, 2026-07-10)

- Installer (D4): new `installer` Maven profile stages
  `target/installer-input/` (main jar with `Main-Class: Launcher` +
  `Class-Path: libs/...` manifest via maven-jar-plugin 3.4.1; runtime deps
  copied to `libs/` via maven-dependency-plugin 3.7.1). New scripts run
  jpackage on the staged input:
  - `packaging/build-installer.sh` — macOS `dmg` (default) / Linux
    `app-image`, optional type argument.
  - `packaging/build-installer.ps1` — Windows `msi` (default; requires
    WiX), `-Type` parameter.
  Both: app name YCOM, version 2.0.0, vendor "YCOM Team",
  `--java-options --enable-native-access=ALL-UNNAMED`, output to `dist/`
  (already gitignored via `/dist/`). jpackage cannot cross-build, so only
  the current platform is verified: **macOS build produced
  `dist/YCOM-2.0.0.dmg` (120 MB, exit 0)**.
- Docs (F): README.md updated for 2.0.0 (version banner linking
  CHANGELOG/ARCHITECTURE, six new feature bullets, directory tree with
  replay/settings/theme/util + packaging/docs, `./mvnw` + stress + installer
  commands, JSON-save persistence section, four new technical highlights);
  new `CHANGELOG.md` (2.0.0 release notes grouped gameplay/persistence/
  presentation/architecture + 1.0 baseline); new `docs/v2/ARCHITECTURE.md`
  (threading diagram, state machine, GameSession wiring, determinism/
  replay/daily, persistence, render pipeline, packaging).
- Final verify: `./mvnw -q compile` green; `./mvnw test` → **185/185**;
  `./mvnw test -Pstress` → **3/3**; installer built on macOS.

## Next

- V2.0 complete — all 15 slices done. Remaining manual step: review and
  commit (suggested commit messages in the final report; no auto-push).

## Risks

- GateGuard hooks require per-file fact statements (slows file creation, no functional risk)
- No system Maven: use `./mvnw` (wrapper) or IntelliJ-bundled Maven 3.9.11
