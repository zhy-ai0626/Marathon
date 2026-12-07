**English** · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md)

<div align="center">

# You Can't Outrun Me! (YCOM)

**An endless 3D-perspective runner built entirely in JavaFX, with a Ukiyo-e look**

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![JavaFX](https://img.shields.io/badge/JavaFX-23-007396)
![Maven](https://img.shields.io/badge/build-Maven-C71A36?logo=apachemaven&logoColor=white)
![Tests](https://img.shields.io/badge/tests-265%20JUnit%205-25A162?logo=junit5&logoColor=white)
![Version](https://img.shields.io/badge/version-2.1.0-blue)

<img src="screenshots/screenshot_gameplay.png" alt="Gameplay" width="720">

</div>

---

## Overview

Run down an endlessly generated three-lane track: switch lanes, jump and slide to dodge obstacles, grab coins and power-ups, and survive as the speed keeps climbing.

All 3D visuals come from a **custom perspective-projection engine** drawn on a JavaFX Canvas — no 3D engine involved. Physics runs on a fixed-timestep background thread, and the render thread interpolates between snapshots for smooth motion.

See [CHANGELOG.md](CHANGELOG.md) for release notes and [docs/v2/ARCHITECTURE.md](docs/v2/ARCHITECTURE.md) for the technical deep dive.

## Gameplay

| Area | Details |
|---|---|
| Core loop | Three lanes; jump barricades, slide under high containers; purple sweepers patrol across all lanes — time your move through the gap |
| Power-ups | Magnet, energy drink (sprint / invincibility), score multiplier, revival capsule |
| Modes | **Endless** (default, no finish line, escalating speed & difficulty, biome rotation every 800 m, procedural + handcrafted layouts), **Target Run** (win at 10,000 points), **Daily Challenge** (one fixed seed per UTC day — everyone runs the same track) |
| Missions & combo | 3 random missions per run pay bonus coins; near-misses, coin streaks and boosted smashes build a flow multiplier that resets on a hit |
| Replay & ghost | Every run records its seed and inputs — watch your best run or race its translucent ghost |
| Built-in AI (`v2.1.0`) | Pure-Java zero-dependency **Endless V3.5 Dueling DQN** (`com.ycom.ai`): click **AI 观战** (Watch AI) on the main menu for live autopilot runs (isolated from your profile/leaderboards) or **挑战 AI 影子** (Race AI Ghost) to race a pre-simulated AI run on the same seed; see [docs/AI_SHOWCASE.md](docs/AI_SHOWCASE.md) |
| Progression | Accounts; coins, capsules, high scores and skins persist; shop sells capsules, 5 skins and head starts |
| Revive | Spend a capsule or coins (escalating cost) to continue with brief invincibility |
| Leaderboard | Dual-tab top 10 across local accounts (**Endless** score / distance / survival time and **Target Run**), visible before login |
| Themes | Eleven visual maps: Classic Ukiyo-e, Neon City, Subway tunnel, Sunset Shrine, Cyber Highway, Dunes Night, Bamboo Dawn, Glacier Aurora, Lava Cavern, Chang'an Lantern Fair and Route 66 — each with its own obstacle language (four add signature moving hazards), switchable from a swatch strip on the main menu, rotating every 800 m in Endless Mode |
| Settings | Replayable tutorial, volume, fullscreen, UI scale, key rebinding, color-blind assist, developer debug overlay |

<details>
<summary><b>Home menu screenshot</b></summary>

![Home Menu](screenshots/screenshot_home.png)

</details>

## Getting Started

Requires **JDK 21+**. JavaFX 23 is pulled in by Maven, and the Maven Wrapper is included — no system Maven needed.

```bash
git clone https://github.com/zhy-ai0626/Marathon.git
cd Marathon
./mvnw javafx:run          # on Windows: mvnw.cmd javafx:run
```

### Tests

```bash
./mvnw test                # 265 JUnit 5 unit tests
./mvnw test -Pstress       # 100,000-seed track reachability stress suite
./mvnw verify              # tests + JaCoCo coverage report (target/site/jacoco)
```

### Native installers

```bash
bash packaging/build-installer.sh                                        # macOS .dmg / Linux app-image
powershell -ExecutionPolicy Bypass -File packaging\build-installer.ps1   # Windows .msi (needs WiX)
```

The scripts use `jpackage` to bundle the app with a Java runtime into `dist/`. Each installer must be built on its own platform.

### Saved data

Player data lives in `~/.marathon_runner/` as versioned JSON with automatic forward migration. Passwords are stored as salted PBKDF2 hashes; plaintext passwords from 1.0 saves are upgraded on the next successful login.

## Architecture

State, logic and rendering are strictly separated:

```text
           ┌──────────── ycom-physics thread (fixed timestep) ────────────┐
input ───▶ │ GameSession ─▶ GameWorld (entities) ─▶ Collision / Spawner / Missions │
           └───────────────────────────┬──────────────────────────────────┘
                                       │ immutable RenderFrame snapshots (tagged with sessionId)
                                       ▼
           ┌─────────── JavaFX Application Thread ───────────┐
           │ RenderSystem ─▶ RendererRegistry ─▶ ObjectRenderers │  ──▶ Canvas
           └─────────────────────────────────────────────────┘
```

### Technical highlights

- **Decoupled render pipeline**: the physics thread publishes immutable snapshot pairs that the render thread interpolates between, so drawing never touches mutable entity state
- **Event bus**: systems talk through a typed `EventBus` (coin pickups, hits, score bonuses) instead of direct references, keeping them independently testable
- **Fully decoupled missions**: `MissionService` only subscribes to events and draws 3 missions from 12+ templates per run; no gameplay system knows missions exist
- **Chunk-based & procedural level generation**: the track is assembled from 40 hand-designed chunks, weighted and gated by difficulty and elapsed time, blended with 6 procedural archetypes in Endless Mode — varied and always reachable
- **Deterministic generation**: the seed fully determines chunks, pickups and events, enabling daily challenges, exact replays and a 100k-seed stress validator
- **Session-tagged snapshots**: quick restarts never render a stale frame; catch-up burst limiting keeps the game responsive under load
- **Observability**: both loops publish p50 / p95 / p99 frame times and over-budget counts to the debug overlay
- **Design patterns**: entities extend an abstract `GameObject`; rendering uses the Strategy pattern (`RendererRegistry` + `ObjectRenderer`); screens form a state machine (login, menu, playing, game over, shop, settings)

<details>
<summary><b>Class diagram (Mermaid)</b></summary>

```mermaid
classDiagram
    class GameObject { <<abstract>> +update(worldDt, context) }
    class AnimatedObject { <<abstract>> +currentFrame(frameCount) }
    class Collectible { <<abstract>> #onPickedUpBy(player, context) }
    GameObject <|-- AnimatedObject
    GameObject <|-- Obstacle
    AnimatedObject <|-- Player
    AnimatedObject <|-- Collectible
    Collectible <|-- Coin
    Collectible <|-- Magnet
    Collectible <|-- EnergyDrink
    Collectible <|-- RevivalCapsule

    class ObjectRenderer { <<interface>> +render(gc, snapshot, projection, camera) }
    ObjectRenderer <|.. ObstacleRenderer
    RenderSystem --> RendererRegistry
    RendererRegistry --> ObjectRenderer

    class GameState { <<interface>> +update(dt) +render() }
    GameState <|.. LoginState
    GameState <|.. MainMenuState
    GameState <|.. PlayingState
    GameState <|.. ShopState
    GameState <|.. GameOverState
    GameStateManager --> GameState
    GameLoop --> GameStateManager
    PlayingState --> GameSession
    GameSession --> GameWorld
    GameSession --> CollisionSystem
    PlayingState --> RenderSystem
```

</details>

## Project Structure

```text
Marathon/
├── src/main/java/com/ycom/
│   ├── account/    # Accounts, PBKDF2 hashing, skins, save migration
│   ├── app/        # Entry point and multi-threaded GameLoop
│   ├── core/       # Config, time, difficulty curve, daily seed, tutorial
│   ├── entity/     # Player, coins, obstacles, power-ups
│   ├── event/      # EventBus and event types
│   ├── render/     # 3D projection, cameras, renderers, debug overlay
│   ├── replay/     # Replay recording, playback and ghosts
│   ├── resource/   # Texture and audio management
│   ├── settings/   # Settings model and JSON persistence
│   ├── state/      # Screen state machine
│   ├── system/     # Session, render, collision, input, spawner, missions
│   ├── theme/      # Track themes
│   └── world/      # GameWorld entity container
├── src/main/resources/assets/   # Audio and textures
├── src/test/java/               # JUnit 5 tests
├── docs/v2/                     # Architecture, implementation plan, progress log
├── packaging/                   # jpackage installer scripts
└── pom.xml
```

## License

MIT, see [LICENSE](LICENSE).
