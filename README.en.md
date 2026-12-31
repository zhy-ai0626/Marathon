<div align="center">

[简体中文](README.md) · **English**

# You Can't Outrun Me! (YCOM)

**A three-lane 3D runner: switch lanes, jump, slide, and see how far you get**

[![Play in the browser](https://img.shields.io/badge/Play-in%20browser-C6F432?style=for-the-badge&logo=googlechrome&logoColor=black)](https://zhy-ai0626.github.io/Marathon/)
[![Download for Windows](https://img.shields.io/badge/Download-Windows-0078D4?style=for-the-badge)](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-windows-x64.zip)
[![Download for Mac](https://img.shields.io/badge/Download-Mac-222222?style=for-the-badge&logo=apple&logoColor=white)](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-macos-arm64.dmg)

<a href="https://zhy-ai0626.github.io/Marathon/"><img src="screenshots/play.jpg" alt="Gameplay on the Glacier Aurora map" width="760"></a>

</div>

## Play

| Version | How | Notes |
|---|---|---|
| **Web** | [Open and play](https://zhy-ai0626.github.io/Marathon/) | Computers and phones, no install, no login |
| **Windows** | [Download the zip](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-windows-x64.zip) | Windows 10 / 11, 64-bit. Unzip the whole folder, then double-click `YCOM.exe` |
| **Mac** | [Download the dmg](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-macos-arm64.dmg) | Apple silicon (M series) only. Open it and drag YCOM to your Applications folder |

Both downloads come with their own Java. The game itself is in Chinese.

<details>
<summary><b>If your system blocks the first launch</b></summary>

The packages are not code-signed, so the system warns you once. Make sure the file came from this repository.

- **Windows**: on "Windows protected your PC", choose **More info** → **Run anyway**.
- **Mac**: double-click once, close the warning, then choose **Open Anyway** in **System Settings → Privacy & Security**.

</details>

### Controls

| Action | Keyboard | Phone (web) |
|---|---|---|
| Change lane | ← → or A D | Swipe left / right |
| Jump | ↑ or W | Swipe up |
| Slide | ↓ or S | Swipe down |
| Pause | P or Esc | On-screen pause button |

Pressing slide in the air drops you fast into a slide, and you can jump off the side of a container roof.

## Gameplay

- **Endless**: no finish line; speed and difficulty keep rising, with a new map every 800 m.
- **Daily Challenge**: one fixed course a day, the same for everyone.
- **Power-ups**: magnet, energy drink, score doubler, revival capsule, skateboard and more. The skateboard takes one crash for you.
- **Flow multiplier**: near misses and coin streaks raise it, and it fades unless you keep going.
- **Quiz revive**: answer one exam question correctly after a crash to keep running, as often as you like. High scores count only the part before the first quiz revive. 220 questions (in Chinese) are built in, and you can import your own.
- **Replays and shadows**: watch your best run again, or race your own shadow.

### Web or download?

| Feature | Web | Download |
|---|:---:|:---:|
| Endless, Daily Challenge, nine maps, quiz revive | ✓ | ✓ |
| Touch controls | ✓ | |
| Send friends a link to race your shadow | ✓ | |
| Target Run (win at 10,000 points) | | ✓ |
| Shop and 7 characters | | ✓ |
| Watch the AI run, or race its shadow | | ✓ |

Scores and saves stay on your own device and are not shared between the two versions.

## Nine maps

Each map has its own obstacles, coins and roadside scenery.

<table>
  <tr>
    <td align="center"><img src="screenshots/maps/classic.jpg" alt="Classic Ukiyo-e" width="270"><br>Classic Ukiyo-e</td>
    <td align="center"><img src="screenshots/maps/neon.jpg" alt="Neon City" width="270"><br>Neon City</td>
    <td align="center"><img src="screenshots/maps/subway.jpg" alt="Subway" width="270"><br>Subway</td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/maps/dunes.jpg" alt="Dunes Night" width="270"><br>Dunes Night</td>
    <td align="center"><img src="screenshots/maps/glacier.jpg" alt="Glacier Aurora" width="270"><br>Glacier Aurora</td>
    <td align="center"><img src="screenshots/maps/changan.jpg" alt="Chang'an Lantern Fair" width="270"><br>Chang'an Lantern Fair</td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/maps/route66.jpg" alt="Route 66" width="270"><br>Route 66</td>
    <td align="center"><img src="screenshots/maps/campus.jpg" alt="Nanqiang Campus" width="270"><br>Nanqiang Campus</td>
    <td align="center"><img src="screenshots/maps/exam.jpg" alt="Exam Night" width="270"><br>Exam Night</td>
  </tr>
</table>

Nanqiang Campus is a student-drawn tribute and is not affiliated with Xiamen University.

## For developers

The 3D view comes from a **custom perspective-projection engine** drawn on a JavaFX Canvas, with no 3D engine. Physics runs on a fixed-timestep background thread, and the render thread interpolates between frames. The built-in AI is a Dueling DQN in pure Java; its training code is in [ai/](ai/README.md).

> The source in this repository is version 2.1.0. The web version and the downloads (2.2.0) are newer; their source has not been synced here yet.

You need **JDK 21+**. Maven and JavaFX are downloaded for you:

```bash
git clone https://github.com/zhy-ai0626/Marathon.git
cd Marathon
./mvnw javafx:run          # on Windows: mvnw.cmd javafx:run
```

```bash
./mvnw test                # unit tests
./mvnw test -Pstress       # 100,000-seed track reachability stress test
```

More: [Changelog](CHANGELOG.md) · [Architecture](docs/v2/ARCHITECTURE.md) · [Map design](docs/MAPS.md) (Chinese) · [AI](docs/AI_SHOWCASE.md)

<details>
<summary><b>Architecture and technical highlights</b></summary>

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

**Technical highlights**

- **Decoupled render pipeline**: the physics thread publishes immutable snapshot pairs that the render thread interpolates between, so drawing never touches mutable entity state
- **Event bus**: systems talk through a typed `EventBus` (coin pickups, hits, score bonuses) instead of direct references, keeping them independently testable
- **Fully decoupled missions**: `MissionService` only subscribes to events and draws 3 missions from 12+ templates per run; no gameplay system knows missions exist
- **Chunk-based & procedural level generation**: the track is assembled from 40 hand-designed chunks, weighted and gated by difficulty and elapsed time, blended with 6 procedural archetypes in Endless Mode — varied and always reachable
- **Deterministic generation**: the seed fully determines chunks, pickups and events, enabling daily challenges, exact replays and a 100k-seed stress validator
- **Session-tagged snapshots**: quick restarts never render a stale frame; catch-up burst limiting keeps the game responsive under load
- **Observability**: both loops publish p50 / p95 / p99 frame times and over-budget counts to the debug overlay
- **Design patterns**: entities extend an abstract `GameObject`; rendering uses the Strategy pattern (`RendererRegistry` + `ObjectRenderer`); screens form a state machine (menu, playing, game over, shop, settings)

</details>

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

<details>
<summary><b>Project structure</b></summary>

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

</details>

## License

The code is under the [MIT License](LICENSE). The sources of some pictures and sounds have not all been checked yet, so please do not reuse them elsewhere.
