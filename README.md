<div align="center">

**简体中文** · [English](README.en.md)

# 你跑不过我！（YCOM）

**三车道 3D 跑酷：换道、跳跃、滑铲，看你能跑多远**

[![网页版直接开玩](https://img.shields.io/badge/网页版-直接开玩-C6F432?style=for-the-badge&logo=googlechrome&logoColor=black)](https://zhy-ai0626.github.io/Marathon/)
[![下载 Windows 版](https://img.shields.io/badge/下载-Windows%20版-0078D4?style=for-the-badge)](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-windows-x64.zip)
[![下载 Mac 版](https://img.shields.io/badge/下载-Mac%20版-222222?style=for-the-badge&logo=apple&logoColor=white)](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-macos-arm64.dmg)

<a href="https://zhy-ai0626.github.io/Marathon/"><img src="screenshots/play.jpg" alt="游戏画面：冰川极光地图" width="760"></a>

</div>

## 开始玩

| 版本 | 怎么玩 | 说明 |
|---|---|---|
| **网页版** | [打开就能玩](https://zhy-ai0626.github.io/Marathon/) | 电脑和手机都行，不用安装，不用登录 |
| **Windows 版** | [下载 zip](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-windows-x64.zip) | Windows 10 / 11 64 位。先整个解压，再双击 `YCOM.exe` |
| **Mac 版** | [下载 dmg](https://github.com/zhy-ai0626/Marathon/releases/latest/download/YCOM-macos-arm64.dmg) | 只支持 Apple 芯片（M 系列）。打开后把 YCOM 拖到「应用程序」文件夹 |

两个下载版都自带 Java，不用另外安装。

<details>
<summary><b>第一次打开被系统拦住怎么办</b></summary>

安装包没有购买代码签名，系统会提醒一次。请先确认文件是从本仓库下载的。

- **Windows**：出现「Windows 已保护你的电脑」时，点「更多信息」→「仍要运行」。
- **Mac**：先双击一次，关掉提示，再到「系统设置 → 隐私与安全性」点「仍要打开」。

</details>

### 操作

| 动作 | 键盘 | 手机（网页版） |
|---|---|---|
| 左右换道 | ← → 或 A D | 左右滑 |
| 跳跃 | ↑ 或 W | 上滑 |
| 滑铲 | ↓ 或 S | 下滑 |
| 暂停 | P 或 Esc | 屏幕上的暂停按钮 |

在空中按滑铲会快速落地并接上滑铲；站在车厢顶上可以直接从侧面跳下。

## 玩法

- **无尽模式**：没有终点，速度和难度一直往上走，每 800 米换一张地图。
- **每日挑战**：每天一条固定赛道，所有人跑的都一样。
- **道具**：磁铁、能量饮料、分数翻倍、复活胶囊、滑板等。滑板能替你挡一次撞击。
- **连贯倍率**：擦身躲开障碍、连续吃金币会涨倍率，要一直保持才不会掉。
- **答题复活**：撞倒后答对一道考研题就能接着跑，不限次数。最高分只算第一次答题复活之前的成绩。内置 220 道题，也能导入自己的题库。
- **回放和影子**：可以重看最佳一局，或者和自己的影子赛跑。

### 网页版和下载版的区别

| 功能 | 网页版 | 下载版 |
|---|:---:|:---:|
| 无尽模式、每日挑战、九张地图、答题复活 | ✓ | ✓ |
| 手机触屏 | ✓ | |
| 把自己的影子做成链接发给朋友 | ✓ | |
| 目标赛（10,000 分获胜） | | ✓ |
| 商店和 7 个角色 | | ✓ |
| 看 AI 跑、和 AI 影子比赛 | | ✓ |

成绩和存档只保存在你自己的设备上，两个版本不互通。

## 九张地图

每张地图有自己的障碍、金币和路边景物。

<table>
  <tr>
    <td align="center"><img src="screenshots/maps/classic.jpg" alt="经典浮世绘" width="270"><br>经典浮世绘</td>
    <td align="center"><img src="screenshots/maps/neon.jpg" alt="霓虹都市" width="270"><br>霓虹都市</td>
    <td align="center"><img src="screenshots/maps/subway.jpg" alt="地铁隧道" width="270"><br>地铁隧道</td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/maps/dunes.jpg" alt="沙海星夜" width="270"><br>沙海星夜</td>
    <td align="center"><img src="screenshots/maps/glacier.jpg" alt="冰川极光" width="270"><br>冰川极光</td>
    <td align="center"><img src="screenshots/maps/changan.jpg" alt="长安灯会" width="270"><br>长安灯会</td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/maps/route66.jpg" alt="66 号公路" width="270"><br>66 号公路</td>
    <td align="center"><img src="screenshots/maps/campus.jpg" alt="南强校园" width="270"><br>南强校园</td>
    <td align="center"><img src="screenshots/maps/exam.jpg" alt="考研之夜" width="270"><br>考研之夜</td>
  </tr>
</table>

「南强校园」是学生自绘的致敬作品，与厦门大学官方无关。

## 给开发者

3D 画面由自己写的**透视投影引擎**画在 JavaFX Canvas 上，没有用 3D 引擎。物理在固定步长的后台线程里跑，渲染线程在两帧之间插值。内置 AI 是纯 Java 实现的 Dueling DQN，训练代码在 [ai/](ai/README.md)。

> 这个仓库里的源码目前是 2.1.0，网页版和下载版（2.2.0）更新，新增内容的源码还没有同步过来。

需要 **JDK 21+**，Maven 和 JavaFX 会自动下载：

```bash
git clone https://github.com/zhy-ai0626/Marathon.git
cd Marathon
./mvnw javafx:run          # Windows 用 mvnw.cmd javafx:run
```

```bash
./mvnw test                # 单元测试
./mvnw test -Pstress       # 10 万个种子的赛道可达性压力测试
```

更多文档：[更新记录](CHANGELOG.md) · [架构](docs/v2/ARCHITECTURE.md) · [地图设计](docs/MAPS.md) · [AI 说明](docs/AI_SHOWCASE.md)

<details>
<summary><b>架构和技术要点</b></summary>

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

**技术要点**

- **渲染解耦**：物理线程发布不可变的快照对，渲染线程在两者之间插值，绘制时从不接触可变的实体状态
- **事件总线**：系统之间通过类型化的 `EventBus` 通信（吃金币、被撞、加分），互不直接引用，便于单独测试
- **任务系统完全解耦**：`MissionService` 只订阅事件，从 12+ 个模板中每局抽 3 个任务，其他系统不知道任务的存在
- **分块与程序化关卡生成**：赛道由 40 个手工设计的分块按权重与时间解锁拼接，无尽模式额外融入 6 类程序化障碍组合，保证多样又可达
- **确定性生成**：种子完全决定分块、道具和事件，因此能做每日挑战、精确回放和 10 万种子压力验证
- **快照带会话标记**：快速重开时不会渲染上一局的残留帧；过载时限制补帧次数，保持响应
- **可观测性**：两个循环都统计 p50 / p95 / p99 帧耗时和超预算次数，可在调试面板查看
- **设计模式**：实体继承 `GameObject` 抽象类；渲染用策略模式（`RendererRegistry` + `ObjectRenderer`）；界面用状态机（菜单、游戏中、结算、商店、设置）

</details>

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
<summary><b>项目结构</b></summary>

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

</details>

## 许可证

代码使用 [MIT 许可证](LICENSE)。部分图片和声音的来源还没有核对完，请不要直接拿去用在别处。
