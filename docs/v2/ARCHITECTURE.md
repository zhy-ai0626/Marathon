# YCOM 2.0 Architecture

This document describes the runtime architecture as of version 2.0.0. For
the slice-by-slice change history see [PROGRESS.md](PROGRESS.md).

## Threading model

```
JavaFX Application Thread                    ycom-physics (daemon)
─────────────────────────                    ─────────────────────
AnimationTimer (GameLoop.handle)             ScheduledExecutorService
  reads latest PhysicsSnapshot                 scheduleAtFixedRate @ 1/60 s
  renders current state                        InputSystem.update()
  FPS counter / debug overlay                  GameStateManager.update(dt)
        ▲                                      PlayingState.createPhysicsSnapshot()
        │            SnapshotChannel                   │
        └──────────  (sessionId-tagged  ◄──────────────┘
                      single slot)
```

- **Physics** runs on a single daemon thread at a fixed 1/60 s timestep.
  It owns all mutable game state and never touches JavaFX objects.
- **Rendering** runs on the JavaFX thread via `AnimationTimer`. It reads
  immutable `PhysicsSnapshot` records only, so drawing never races the
  simulation.
- **`SnapshotChannel`** is the only handoff point: a single `AtomicReference`
  slot whose entries are tagged with the run's *sessionId*. `PlayingState`
  bumps the sessionId on every `resetGame`, so after a quick restart the
  renderer asks for "the latest snapshot of *my* session" and gets `null`
  instead of a stale frame from the previous run.
- **Catch-up limiting**: `scheduleAtFixedRate` fires backlog ticks
  back-to-back after a stall. A tick starting less than half a period after
  the previous one is counted as backlog; more than 3 consecutive backlog
  ticks are skipped (and counted in the debug overlay), so overload slows
  the game down instead of fast-forwarding the world.
- **Observability**: both loops feed a `FrameMetrics` ring buffer
  (240 samples) that publishes p50/p95/p99 durations and over-budget counts
  once per second through a volatile summary — displayed by the debug
  overlay and logged (rate-limited) by `GameLog` on physics overruns.

## State machine

`GameStateManager` instantiates every `GameState` once and routes
`update`/`render` to the current one; transitions carry optional payloads
(e.g. the finished run's `GameResult`):

```
LOGIN → MENU → { INSTRUCTION | SHOP | LEADERBOARD | SETTINGS | PLAYING }
PLAYING ⇄ PAUSED (ESC / focus loss, resumes via 3-2-1-GO)
PLAYING → GAMEOVER → { MENU | PLAYING (restart) }
```

A single `PlayerProfile` is shared between shop, run and game-over screens.

## A run: PlayingState and GameSession

`PlayingState` is a coordinator; each run is encapsulated in a
**`GameSession`** which wires the per-run systems:

- `GameWorld` — entity container (`GameObject` hierarchy: `Player`,
  `Obstacle`, `Collectible` subclasses…)
- `SpawnSystem` ← `SceneScheduler` ← `ChunkPicker` ← `ChunkLibrary`
  (chunk-based generation, all drawing from one seeded RNG)
- `CollisionSystem`, `ScoreSystem`, `EffectSystem`, `ParticleSystem`,
  `ReviveService`, `MissionService`, `FlowSystem`
- a typed `EventBus` decouples them: e.g. `MissionService` and `FlowSystem`
  only subscribe to events, no gameplay system knows they exist.

Extracted JavaFX-free components keep `PlayingState` testable:

- `DeathSequence` — death/win animation timing (3.5 s, 0.5 s skip grace).
- `RevivePanelLayout` — revive-prompt geometry + input arbitration.
- `ResumeCountdown`, `TutorialController`, `RunDirector` (chapters),
  `DifficultyCurve` (continuous scaling), `GameplayTuning`.

## Determinism, replay, daily challenge

A run's **seed** fully determines generation: `DeterministicRng` streams
are handed to chunk picking, spawning, missions and events. On top of this:

- **Replay** records the seed + per-tick inputs; playback re-simulates the
  run exactly. A **ghost** re-runs your best replay in parallel and is
  rendered semi-transparent.
- **Daily challenge** derives one seed (and theme) per UTC day, identical
  for every player.
- The **stress profile** (`./mvnw test -Pstress`) validates reachability of
  generated tracks across 100,000 seeds.

## Persistence

All data lives in `~/.marathon_runner/` (tests override via the
`ycom.data.dir` system property):

- versioned JSON saves (`schemaVersion` field, forward migration from the
  legacy `accounts.dat`; newer-schema files are never overwritten).
  Passwords are PBKDF2 hashes.
- `settings.json` — versioned settings (volumes, fullscreen, key bindings,
  theme, debug overlay…), sanitized and clamped on load; corrupt files are
  backed up as `settings.json.corrupt` and defaults returned.
- `replays/` — recorded runs.

## Rendering pipeline

`RenderSystem` draws a letterboxed 1920×1080 logical canvas: cached sky
(sky gradient or background plate + baked star field / aurora) → parallax
midground silhouette (peaks, skyline, tunnel, dunes, bamboo, glacier,
cavern or city wall) → themed track → edge dressing (tunnel ribs, highway
pylons or cavern stalagmites) → scenery → soft horizon haze → objects
(Strategy pattern via `RendererRegistry`/`ObjectRenderer`) → ghost →
particles → weather overlay (snow / embers) → HUD. Themes (`TrackTheme`,
eleven maps) are presentation-only: they never affect collision, spawning or
fairness.

Each map also declares an `ObstacleKit`, which selects the procedural look of
its lane blocks and — for four kits — a signature moving hazard (swinging
lantern string, rolling oil drum, rising obelisk, falling icicle). Signature
hazards keep `AvoidMethod.CHANGE_LANE` and are no harder than the static
block they replace, so collision, AI observations, `ChunkValidator` and
replay stats are unchanged. The upgrade choice is a pure hash of `(z, lane)`
(`EntityFactory.signatureSlot`), so replays and ghosts rebuild identical
courses; the kit is re-applied on every endless zone change in both
`PlayingState` and `ReplayPlayer`. `EntityFactory` defaults to `JAPANESE`,
leaving the AI training harness untouched.

See [`docs/MAPS.md`](../MAPS.md) for the map catalog, obstacle kits, data
model, switching rules and the steps to add a map.

## Packaging

`packaging/build-installer.sh` (macOS dmg / Linux app-image) and
`packaging/build-installer.ps1` (Windows msi, requires WiX) stage the
application jar + runtime dependencies via the `installer` Maven profile
and run `jpackage` with entry point `Launcher` (a plain-main wrapper so the
classpath launch works without the JavaFX module system). Output lands in
`dist/` (gitignored).
