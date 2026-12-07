[English](README.md) · **简体中文** · [繁體中文](README.zh-TW.md)

<div align="center">

# You Can't Outrun Me!（YCOM）

**纯 JavaFX 实现的 3D 透视无尽跑酷游戏，浮世绘画风**

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![JavaFX](https://img.shields.io/badge/JavaFX-23-007396)
![Maven](https://img.shields.io/badge/build-Maven-C71A36?logo=apachemaven&logoColor=white)
![Tests](https://img.shields.io/badge/tests-265%20JUnit%205-25A162?logo=junit5&logoColor=white)
![Version](https://img.shields.io/badge/version-2.1.0-blue)

<img src="screenshots/screenshot_gameplay.png" alt="游戏画面" width="720">

</div>

---

## 简介

在不断生成的三车道赛道上奔跑：换道、跳跃、滑铲躲避障碍，收集金币和道具，速度越来越快，坚持得越久分数越高。

整个 3D 效果由自己写的**透视投影引擎**在 JavaFX Canvas 上绘制，没有使用 3D 引擎；物理在固定步长的后台线程运行，渲染线程在两帧快照之间插值，保证画面流畅。

版本更新见 [CHANGELOG.md](CHANGELOG.md)，技术细节见 [docs/v2/ARCHITECTURE.md](docs/v2/ARCHITECTURE.md)。

## 玩法特性

| 类别 | 内容 |
|---|---|
| 核心玩法 | 三车道换道、跳过路障、滑过高集装箱；紫色横扫障碍在三条道之间来回移动，需要抓住空隙 |
| 道具 | 磁铁、能量饮料（冲刺 / 无敌）、分数倍增、复活胶囊 |
| 游戏模式 | **无尽模式**（默认，不设终点，速度与难度持续攀升，每 800 米切换地图，手绘场景与程序化障碍混排）、**目标赛**（10,000 分获胜）、**每日挑战**（每个 UTC 日一个固定种子，所有人跑同一条赛道） |
| 任务与连击 | 每局随机 3 个任务，完成奖励金币；擦身而过、连续吃金币、冲刺撞障碍会积累连击倍率，被撞即清零 |
| 回放与幽灵 | 每局记录种子和输入，可回放最佳一局，或和它的半透明“幽灵”同场竞速 |
| 内置 AI 对战 (`v2.1.0`) | 纯 Java 零外部依赖的 **Endless V3.5 Dueling DQN**（`com.ycom.ai`）：主菜单点击 **「AI 观战」** 实时观看 AI 托管奔跑（严格隔离个人战绩与排行榜），或点击 **「挑战 AI 影子」** 在同一种子与 AI 影子同场竞速；详细指标见 [docs/AI_SHOWCASE.md](docs/AI_SHOWCASE.md) |
| 成长系统 | 账号注册登录；金币、复活胶囊、最高分、皮肤持久保存；商店购买胶囊、5 款皮肤、开局加速 |
| 复活 | 死亡后消耗胶囊或金币（价格递增）继续，附带短暂无敌 |
| 排行榜 | 汇总本机所有账号的**无尽榜**（最高分 / 最远距离 / 最长存活）与**目标赛榜**前 10 名，未登录也能查看 |
| 主题 | 十一套视觉地图：经典浮世绘、霓虹都市、地铁隧道、落日神社、极光高架、沙海星夜、竹林晨雾、冰川极光、熔岩洞窟、长安灯会、66 号公路。每张地图有专属障碍物语言（其中四张带标志性运动障碍：灯串、油桶、方尖碑、冰锥）；主菜单色板一键切换，无尽模式每 800 米自动轮换 |
| 设置 | 新手教程、音量、全屏、界面缩放、按键重绑、色盲辅助、开发者调试面板 |

<details>
<summary><b>主菜单截图</b></summary>

![主菜单](screenshots/screenshot_home.png)

</details>

## 快速开始

需要 **JDK 21+**。JavaFX 23 由 Maven 自动下载，项目自带 Maven Wrapper，无需单独安装 Maven。

```bash
git clone https://github.com/zhy-ai0626/Marathon.git
cd Marathon
./mvnw javafx:run          # Windows 用 mvnw.cmd javafx:run
```

### 测试

```bash
./mvnw test                # 265 个 JUnit 5 单元测试
./mvnw test -Pstress       # 10 万个种子的赛道可达性压力测试
./mvnw verify              # 测试 + JaCoCo 覆盖率报告（target/site/jacoco）
```

### 打包安装程序

```bash
bash packaging/build-installer.sh                                        # macOS .dmg / Linux app-image
powershell -ExecutionPolicy Bypass -File packaging\build-installer.ps1   # Windows .msi（需要 WiX）
```

脚本用 `jpackage` 把应用和 Java 运行时打成安装包，输出到 `dist/`。每个平台需要在本平台上构建。

### 存档位置

玩家数据保存在 `~/.marathon_runner/`，格式为带版本号的 JSON，旧版本存档会自动迁移；密码以 PBKDF2 加盐哈希保存，1.0 版的明文密码会在下次登录成功后自动升级。

## 架构

状态、逻辑、渲染三者严格分离：

```text
           ┌─────────────── ycom-physics 线程（固定步长） ───────────────┐
输入 ───▶  │ GameSession ─▶ GameWorld（实体）─▶ Collision / Spawner / Missions │
           └───────────────────────────┬────────────────────────────────┘
                                       │ 不可变 RenderFrame 快照（带 sessionId）
                                       ▼
           ┌──────────── JavaFX 应用线程 ────────────┐
           │ RenderSystem ─▶ RendererRegistry ─▶ 各 ObjectRenderer │  ──▶ Canvas
           └─────────────────────────────────────────┘
```

### 技术要点

- **渲染解耦**：物理线程发布不可变的快照对，渲染线程在两者之间插值，绘制时从不接触可变的实体状态
- **事件总线**：系统之间通过类型化的 `EventBus` 通信（吃金币、被撞、加分），互不直接引用，便于单独测试
- **任务系统完全解耦**：`MissionService` 只订阅事件，从 12+ 个模板中每局抽 3 个任务，其他系统不知道任务的存在
- **分块与程序化关卡生成**：赛道由 40 个手工设计的分块按权重与时间解锁拼接，无尽模式额外融入 6 类程序化障碍组合，保证多样又可达
- **确定性生成**：种子完全决定分块、道具和事件，因此能做每日挑战、精确回放和 10 万种子压力验证
- **快照带会话标记**：快速重开时不会渲染上一局的残留帧；过载时限制补帧次数，保持响应
- **可观测性**：两个循环都统计 p50 / p95 / p99 帧耗时和超预算次数，可在调试面板查看
- **设计模式**：实体继承 `GameObject` 抽象类；渲染用策略模式（`RendererRegistry` + `ObjectRenderer`）；界面用状态机（登录、菜单、游戏中、结算、商店、设置）

<details>
<summary><b>类图（Mermaid）</b></summary>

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

## 项目结构

```text
Marathon/
├── src/main/java/com/ycom/
│   ├── account/    # 账号、PBKDF2 密码哈希、皮肤、存档迁移
│   ├── app/        # 程序入口与多线程 GameLoop
│   ├── core/       # 配置、时间、难度曲线、每日种子、教程
│   ├── entity/     # 玩家、金币、障碍、道具
│   ├── event/      # EventBus 与事件类型
│   ├── render/     # 3D 投影、相机、各类渲染器、调试面板
│   ├── replay/     # 回放录制、播放与幽灵
│   ├── resource/   # 贴图与音频管理
│   ├── settings/   # 设置模型与 JSON 持久化
│   ├── state/      # 界面状态机
│   ├── system/     # 会话、渲染、碰撞、输入、生成、任务等系统
│   ├── theme/      # 赛道主题
│   └── world/      # GameWorld 实体容器
├── src/main/resources/assets/   # 音频与贴图
├── src/test/java/               # JUnit 5 测试
├── docs/v2/                     # 架构、实施计划、进度记录
├── packaging/                   # jpackage 打包脚本
└── pom.xml
```

## 许可证

MIT，见 [LICENSE](LICENSE)。
