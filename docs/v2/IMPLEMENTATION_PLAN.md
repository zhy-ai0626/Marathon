# YCOM V2.0 Implementation Plan

## Repository Audit (2026-07-10)

- Branch at start: `main` @ `c0b2256`; working branch: `feat/ycom-v2`
- Uncommitted at start: `.gitignore` (user edit, preserved untouched)
- Toolchain: no system `mvn`; IntelliJ-bundled Maven 3.9.11 + JDK 26 used; Maven Wrapper added
- Baseline `mvn test`: **46/46 pass, BUILD SUCCESS** (7 test classes)
- `pom.xml` was `1.0-SNAPSHOT`, source/target 24 → now `2.0.0`, `maven.compiler.release=21`
  (full `javac --release 21` compile verified clean before the change)

### Architecture found

- `Launcher → GameApp → GameLoop`: physics on `ycom-physics` scheduled executor at fixed 1/60 s;
  render via `AnimationTimer`; letterboxed 1920×1080 logical canvas
- `GameStateManager` FSM: LOGIN, MENU, INSTRUCTION, SHOP, LEADERBOARD, PLAYING, GAMEOVER, PAUSED
- `GameSession` wires per run: `GameWorld`, `SpawnSystem`, `ScoreSystem`, `EffectSystem`,
  `CollisionSystem`, `ParticleSystem`, `ReviveService`, `MissionService`, `EventBus`
- Level generation: `SceneScheduler` → `ChunkPicker` → `ChunkLibrary` (~30 chunks) → `SpawnSystem`
- Persistence: `~/.marathon_runner/accounts.dat`, 8 `;`-separated fields, PBKDF2 hashes,
  `ycom.data.dir` system-property override supported

### Key gaps driving V2.0 work

| Gap | Location |
|---|---|
| Global mutable snapshot handoff, no sessionId | `GameLoop.snapshotRef` (static `AtomicReference`) |
| Unseeded RNG in generation | `SpawnSystem:22`, `ChunkPicker:13`, `SceneScheduler:31`, `MissionService:35`, `ParticleSystem` (`Math.random()`) |
| Monolithic constants | `Config` (293 lines incl. `Difficulty` enum with 13 params) |
| Stepped difficulty | `TimeManager` +0.1 time-scale every 8 s |
| Forced win at 10,000 | `Config.GAME_WIN_SCORE`, checked in `PlayingState` |
| Hardcoded keys, no buffer | `InputSystem`, `PlayingState` |
| Hardcoded visuals | `RenderSystem.drawBackgroundLayer`, `UIUtils` |
| No settings / tutorial / replay / themes / JSON saves | — |

## Slice order (V2.0.0 complete — see `PROGRESS.md` & `CHANGELOG.md`)

| # | Slice | Prompt phase | Status |
|---|---|---|---|
| 0 | Toolchain: branch, JDK 21 release, 2.0.0, Maven Wrapper, docs skeleton | — | done |
| 1 | Settings model → JSON repository → settings UI → tests | A4 | done |
| 2 | Input buffer + rebindable keys | A3 | done |
| 3 | 3-2-1-GO countdown, safe resume, death-skip, quick restart | A2 | done |
| 4 | First-run tutorial | A1 | done |
| 5 | DifficultyCurve + tuning split + RunDirector chapters + HUD phase | B1, B3 | done |
| 6 | Chunk metadata + reachability validator + stress profile | B2 | done |
| 7 | Flow combo system + branch gates / event segments | B4, B5 | done |
| 8 | ENDLESS / TARGET_RUN modes + ≥12 missions | B6 | done |
| 9 | Versioned JSON save migration | C | done |
| 10 | Deterministic seeded RNG + daily seed challenge | D2 | done |
| 11 | Replay recording + ghost playback | D1 | done |
| 12 | Theme system (CLASSIC_UKIYO_E / NEON_CITY / SUBWAY) | D3 | done |
| 13 | Architecture & perf: snapshot channel, sessionId, PlayingState split, metrics, logging | E | done |
| 14 | jpackage installer + docs + CHANGELOG + final verify | D4 | done |

Determinism (slice 10) is scheduled before replay (slice 11) because ghost playback
requires seed-stable generation; both come after save migration so replay metadata can
reference the JSON profile.

## Guardrails

- Never break the 46 baseline tests; every slice ends with `./mvnw test`
- Physics thread never touches JavaFX UI; render reads immutable snapshots only
- All persisted data stays in `~/.marathon_runner/` (or `ycom.data.dir` for tests)
- Guest mode data never pollutes real accounts
- No `git reset --hard`, no force push, no auto-push
