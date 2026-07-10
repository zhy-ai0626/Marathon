# You Can't Outrun Me! (YCOM)

An endless 3D perspective runner game built entirely in JavaFX. Experience high-speed dodging, collecting, and survival in a dynamically generated 3D world with a unique Ukiyo-e aesthetic!

**Version 2.0.0** — see [CHANGELOG.md](CHANGELOG.md) for what's new and
[docs/v2/ARCHITECTURE.md](docs/v2/ARCHITECTURE.md) for the technical deep dive.

## Gameplay Overview

**"You Can't Outrun Me!"** is a fast-paced infinite runner where players must navigate a continuously generating 3-lane track.

- **Dodge & Survive**: Use keyboard controls to switch lanes, jump over barricades, and slide under high containers.
- **Sweeping Obstacles**: Purple sweeper blocks patrol sideways across all three lanes — time your lane change through the moving gap (or smash through them while boosted).
- **Dynamic Speed**: The game speed progressively increases, testing your reflexes to the absolute limit.
- **Run Missions**: Every run picks 3 random missions (collect coins, run distance, reach a score, grab power-ups, smash obstacles while boosted). Live progress is shown on the HUD and completed missions pay bonus coins at the end of the run.
- **Leaderboard**: A top-10 high-score board built from all local accounts, with your own row highlighted — visible even before logging in.
- **Power-Ups**: Collect magnets, energy drinks (sprint/invincibility), score multipliers, and revival capsules to maximize your high score.
- **Accounts & Progression**: Register/login with PBKDF2-hashed passwords; coins, capsules, high scores, skins and head starts persist across sessions.
- **Shop**: Spend earned coins on revival capsules, five character skins, and Head Start boosts (a speed burst at the start of the next run).
- **Revive System**: After dying, spend a revival capsule or coins (escalating cost ladder) to continue the run with brief invincibility.
- **Optimized Rendering**: A custom-built 3D projection engine runs on the JavaFX Canvas, with physics on a fixed-timestep background thread and interpolated render snapshots for smooth motion.
- **Game Modes**: ENDLESS (chapter-based pacing, no forced win), TARGET RUN (classic 10,000-point win) and DAILY CHALLENGE (one fixed seed per UTC day — everyone races the same track and theme).
- **Flow Combo**: Near-misses, coin streaks and boosted smashes build a flow meter with a score multiplier; getting hit resets it.
- **Replay & Ghost**: Every run records its seed and inputs — watch your best run back, or race against its translucent ghost.
- **Themes**: Three visual worlds — Classic Ukiyo-e, Neon City (Tokyo night) and Subway (procedural tunnel); presentation-only, fairness untouched.
- **Tutorial & Settings**: A guided first-run tutorial (replayable), plus persisted settings for volumes, fullscreen, UI scale, key rebinding, color-blind assist and a developer debug overlay (FPS percentiles, tick metrics, seed/session info).

### Screenshots

**Home Menu**
![Home Menu](screenshots/screenshot_home.png)

**Gameplay Action**
![Gameplay](screenshots/screenshot_gameplay.png)

---

## Project Directory Structure

The project follows a standard Maven directory layout. The codebase is modularized based on a hybrid OOP and ECS (Entity-Component-System) architectural pattern to ensure high performance and maintainability.

```text
YCOM/
├── src/
│   ├── main/
│   │   ├── java/
│   │   │   └── com/ycom/
│   │   │       ├── account/     # Accounts, PBKDF2 password hashing, skins, player profile
│   │   │       ├── app/         # Application entry point and multi-threaded GameLoop
│   │   │       ├── core/        # Game configurations and Time management
│   │   │       ├── entity/      # Core game objects (Player, Coin, Obstacle, pickups)
│   │   │       ├── event/       # EventBus for decoupled cross-system communication
│   │   │       ├── render/      # 3D projection math, Cameras, custom ObjectRenderers, DebugOverlay
│   │   │       ├── replay/      # Replay recording/playback and ghost traces
│   │   │       ├── resource/    # AssetManager & AudioManager for textures and SFX
│   │   │       ├── settings/    # GameSettings model, JSON repository, SettingsService
│   │   │       ├── state/       # Game state machine (Login, Menu, Playing, GameOver, Shop, Settings)
│   │   │       ├── system/      # Logic Systems (Session, Render, Collision, Input, Spawner, Missions)
│   │   │       ├── theme/       # TrackTheme visual definitions
│   │   │       ├── util/        # GameLog lightweight logging
│   │   │       └── world/       # GameWorld state container holding active entities
│   │   └── resources/
│   │       └── assets/          # Static assets (packaged into the final executable Jar)
│   │           ├── audio/       # BGM and SFX (.wav, .mp3)
│   │           └── textures/    # UI and 3D object textures (.png, .jpg)
│   │               └── runners/ # Sprite sheets for character running animations
│   └── test/
│       └── java/                # JUnit 5 unit tests (185 tests + 3 stress tests)
├── docs/v2/                     # Architecture, implementation plan, progress log
├── packaging/                   # jpackage installer scripts (macOS/Linux + Windows)
├── pom.xml                      # Maven build configuration and dependencies
├── CHANGELOG.md                 # Release notes
└── README.md                    # Project documentation
```

---

## Build, Run & Test

Requires JDK 21+ (JavaFX 23 is pulled in as a Maven dependency). The Maven
Wrapper is included — no system Maven needed.

```bash
./mvnw javafx:run      # launch the game
./mvnw test            # run the JUnit 5 unit test suite (185 tests)
./mvnw test -Pstress   # 100,000-seed track reachability stress suite
./mvnw verify          # tests + JaCoCo coverage report (target/site/jacoco)
```

### Native installers (jpackage)

```bash
bash packaging/build-installer.sh                                  # macOS .dmg / Linux app-image
powershell -ExecutionPolicy Bypass -File packaging\build-installer.ps1   # Windows .msi (needs WiX)
```

Both scripts stage the application jar and its runtime dependencies via the
`installer` Maven profile and bundle a Java runtime with `jpackage`; the
installer lands in `dist/` (gitignored). Each installer must be built on its
own platform — jpackage cannot cross-build.

### Saved data

All player data lives in `~/.marathon_runner/` as versioned JSON
(`schemaVersion` field, automatic forward migration, newer-schema files are
never overwritten): account profiles, `settings.json`, and recorded replays.
Passwords are stored as PBKDF2 hashes. Legacy 1.0 `accounts.dat` files
(8 semicolon-separated fields per line —
`username;passwordHash;coins;capsules;highScore;ownedSkins;selectedSkin;headStarts`)
are migrated automatically, and old plaintext passwords are upgraded on the
next successful login.

---

## Architecture & Class Inheritance

The game architecture strictly separates **State**, **Logic**, and **Rendering**.

- The physical world updates on a fixed-timestep background thread (`ycom-physics`).
- The 3D graphics projection and rendering are parallelized and drawn on the `JavaFX Application Thread`.
- Entities extend a common abstract `GameObject`.
- Rendering uses the Visitor/Strategy pattern via `RendererRegistry` and `ObjectRenderer`.

```mermaid
classDiagram
    %% Core Entities Hierarchy
    class GameObject {
        <<abstract>>
        -long id
        -double x, y, z
        -double width, height, depth
        +update(worldDt, context)
        +isActive()
    }
    
    class AnimatedObject {
        <<abstract>>
        -double animationTime
        -double framesPerSecond
        +currentFrame(frameCount)
    }

    class Player {
        -PlayerState state
        -int lane
        -double targetX
        +update(worldDt, context)
        +revive()
    }
    
    class Obstacle {
        -AvoidMethod method
    }
    
    class Collectible {
        <<abstract>>
        #onPickedUpBy(player, context)
    }
    
    class Coin
    class Magnet
    class EnergyDrink
    class RevivalCapsule
    
    GameObject <|-- AnimatedObject
    GameObject <|-- Obstacle
    AnimatedObject <|-- Player
    AnimatedObject <|-- Collectible
    Collectible <|-- Coin
    Collectible <|-- Magnet
    Collectible <|-- EnergyDrink
    Collectible <|-- RevivalCapsule

    %% World & Systems
    class GameWorld {
        -List~GameObject~ objects
        -Player player
        +update(worldDt, fixedDt, input)
        +renderFrame() RenderFrame
    }

    class GameSession {
        +update(dt, input)
        +snapshot() PhysicsSnapshot
    }
    class CollisionSystem {
        +update()
    }
    class RenderSystem {
        +render(snapshot, particles)
        -drawObjects()
    }

    %% Render Architecture (Strategy Pattern)
    class ObjectRenderer {
        <<interface>>
        +render(gc, snapshot, projection, camera)
    }
    class ObstacleRenderer {
        -drawTrainObstacleBody()
        -drawRamp()
    }
    class RendererRegistry {
        +getRenderer(ObjectKind)
    }
    
    ObjectRenderer <|.. ObstacleRenderer
    RenderSystem --> RendererRegistry : Queries
    RendererRegistry --> ObjectRenderer : Returns mapped renderer

    %% Game State Machine
    class GameState {
        <<interface>>
        +update(dt)
        +render()
    }
    class GameStateManager {
        +setState(stateId, payload)
    }
    class LoginState
    class MainMenuState
    class PlayingState
    class ShopState
    class GameOverState

    GameState <|.. LoginState
    GameState <|.. MainMenuState
    GameState <|.. PlayingState
    GameState <|.. ShopState
    GameState <|.. GameOverState
    GameStateManager --> GameState : Manages

    %% Multi-threaded Application Loop
    class GameLoop {
        -ScheduledExecutorService physicsExecutor
        -AnimationTimer renderTimer
    }
    
    GameLoop --> GameStateManager
    PlayingState --> GameSession
    GameSession --> GameWorld
    GameSession --> CollisionSystem
    PlayingState --> RenderSystem
```

### Key Technical Highlights

- **Decoupled Render Pipeline**: The physics thread publishes immutable `RenderFrame` snapshot pairs that the render thread interpolates between, so drawing never touches mutable entity state.
- **Event-Driven Systems**: Gameplay systems communicate through a typed `EventBus` (coin pickups, hits, score bonuses) instead of direct references, keeping systems independently testable.
- **Session Encapsulation**: One `GameSession` object wires the world, spawning, collisions, score and effects for a single run — states above it only start, snapshot, and settle runs.
- **Secure Accounts**: Passwords are salted and hashed with PBKDF2; the store loads legacy files tolerantly and upgrades old plaintext records on login.
- **Chunk-Based Level Generation**: The endless track is assembled from a weighted library of 30 hand-designed chunks (obstacle patterns, coin arcs, pickup drops, sweeping obstacles) gated by difficulty and elapsed time, so runs stay varied but fair.
- **Mission System**: A `MissionService` subscribes to gameplay events on the EventBus and draws 3 missions from a 12+ template pool per run — no gameplay system knows missions exist, keeping the feature fully decoupled and unit-testable.
- **Deterministic Generation**: A run's seed fully determines chunks, pickups and events, enabling daily challenges, exact replay re-simulation and a 100k-seed reachability stress validator.
- **Session-Tagged Snapshots**: The physics→render handoff (`SnapshotChannel`) tags every snapshot with the run's sessionId, so quick restarts can never render a stale frame; catch-up burst limiting keeps the game responsive under sustained overload.
- **Loop Observability**: Both loops publish p50/p95/p99 frame-time percentiles and over-budget counts to a toggleable debug overlay; `GameLog` records run seeds and rate-limited overrun warnings without per-frame spam.
- **Unit-Tested Core**: The projection math, score/coin economy, effect lifecycle, revive rules, mission logic, difficulty curve, chunk validation, determinism, replay codec, settings persistence, password hashing and account migration are covered by a headless JUnit 5 suite (185 tests) with JaCoCo coverage reporting.
