[English](README.md) · [简体中文](README.zh-CN.md) · **繁體中文**

<div align="center">

# You Can't Outrun Me!（YCOM）

**純 JavaFX 實現的 3D 透視無盡跑酷遊戲，浮世繪畫風**

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![JavaFX](https://img.shields.io/badge/JavaFX-23-007396)
![Maven](https://img.shields.io/badge/build-Maven-C71A36?logo=apachemaven&logoColor=white)
![Tests](https://img.shields.io/badge/tests-227%20JUnit%205-25A162?logo=junit5&logoColor=white)
![Version](https://img.shields.io/badge/version-2.0.0-blue)

<img src="screenshots/screenshot_gameplay.png" alt="遊戲畫面" width="720">

</div>

---

## 簡介

在不斷生成的三車道賽道上奔跑：換道、跳躍、滑鏟躲避障礙，收集金幣和道具，速度越來越快，堅持得越久分數越高。

整個 3D 效果由自己寫的**透視投影引擎**在 JavaFX Canvas 上繪製，沒有使用 3D 引擎；物理在固定步長的後臺執行緒執行，渲染執行緒在兩幀快照之間插值，保證畫面流暢。

版本更新見 [CHANGELOG.md](CHANGELOG.md)，技術細節見 [docs/v2/ARCHITECTURE.md](docs/v2/ARCHITECTURE.md)。

## 玩法特性

| 類別 | 內容 |
|---|---|
| 核心玩法 | 三車道換道、跳過路障、滑過高集裝箱；紫色橫掃障礙在三條道之間來回移動，需要抓住空隙 |
| 道具 | 磁鐵、能量飲料（衝刺 / 無敵）、分數倍增、復活膠囊 |
| 遊戲模式 | **無盡模式**（預設，不設終點，速度與難度持續攀升，每 800 公尺切換地圖，手繪場景與程式化障礙混排）、**目標賽**（10,000 分獲勝）、**每日挑戰**（每個 UTC 日一個固定種子，所有人跑同一條賽道） |
| 任務與連擊 | 每局隨機 3 個任務，完成獎勵金幣；擦身而過、連續吃金幣、衝刺撞障礙會積累連擊倍率，被撞即清零 |
| 回放與幽靈 | 每局記錄種子和輸入，可回放最佳一局，或和它的半透明「幽靈」同場競速 |
| 成長系統 | 帳號註冊登入；金幣、復活膠囊、最高分、皮膚持久儲存；商店購買膠囊、5 款皮膚、開局加速 |
| 復活 | 死亡後消耗膠囊或金幣（價格遞增）繼續，附帶短暫無敵 |
| 排行榜 | 彙總本機所有帳號的**無盡榜**（最高分 / 最遠距離 / 最長存活）與**目標賽榜**前 10 名，未登入也能檢視 |
| 主題 | 十一套視覺地圖：經典浮世繪、霓虹都市、地鐵隧道、落日神社、極光高架、沙海星夜、竹林晨霧、冰川極光、熔岩洞窟、長安燈會、66 號公路。每張地圖有專屬障礙物語言（其中四張帶標誌性運動障礙：燈串、油桶、方尖碑、冰錐）；主選單色板一鍵切換，無盡模式每 800 公尺自動輪換 |
| 設定 | 新手教程、音量、全屏、介面縮放、按鍵重綁、色盲輔助、開發者除錯面板 |

<details>
<summary><b>主選單截圖</b></summary>

![主選單](screenshots/screenshot_home.png)

</details>

## 快速開始

需要 **JDK 21+**。JavaFX 23 由 Maven 自動下載，專案自帶 Maven Wrapper，無需單獨安裝 Maven。

```bash
git clone https://github.com/zhy-ai0626/Marathon.git
cd Marathon
./mvnw javafx:run          # Windows 用 mvnw.cmd javafx:run
```

### 測試

```bash
./mvnw test                # 227 個 JUnit 5 單元測試
./mvnw test -Pstress       # 10 萬個種子的賽道可達性壓力測試
./mvnw verify              # 測試 + JaCoCo 覆蓋率報告（target/site/jacoco）
```

### 打包安裝程式

```bash
bash packaging/build-installer.sh                                        # macOS .dmg / Linux app-image
powershell -ExecutionPolicy Bypass -File packaging\build-installer.ps1   # Windows .msi（需要 WiX）
```

指令碼用 `jpackage` 把應用和 Java 執行時打成安裝包，輸出到 `dist/`。每個平臺需要在本平臺上構建。

### 存檔位置

玩家資料儲存在 `~/.marathon_runner/`，格式為帶版本號的 JSON，舊版本存檔會自動遷移；密碼以 PBKDF2 加鹽雜湊儲存，1.0 版的明文密碼會在下次登入成功後自動升級。

## 架構

狀態、邏輯、渲染三者嚴格分離：

```text
           ┌─────────────── ycom-physics 執行緒（固定步長） ───────────────┐
輸入 ───▶  │ GameSession ─▶ GameWorld（實體）─▶ Collision / Spawner / Missions │
           └───────────────────────────┬────────────────────────────────┘
                                       │ 不可變 RenderFrame 快照（帶 sessionId）
                                       ▼
           ┌──────────── JavaFX 應用執行緒 ────────────┐
           │ RenderSystem ─▶ RendererRegistry ─▶ 各 ObjectRenderer │  ──▶ Canvas
           └─────────────────────────────────────────┘
```

### 技術要點

- **渲染解耦**：物理執行緒釋出不可變的快照對，渲染執行緒在兩者之間插值，繪製時從不接觸可變的實體狀態
- **事件匯流排**：系統之間通過型別化的 `EventBus` 通訊（吃金幣、被撞、加分），互不直接引用，便於單獨測試
- **任務系統完全解耦**：`MissionService` 只訂閱事件，從 12+ 個模板中每局抽 3 個任務，其他系統不知道任務的存在
- **分塊與程式化關卡生成**：賽道由 40 個手工設計的分塊按權重與時間解鎖拼接，無盡模式額外融入 6 類程式化障礙組合，保證多樣又可達
- **確定性生成**：種子完全決定分塊、道具和事件，因此能做每日挑戰、精確回放和 10 萬種子壓力驗證
- **快照帶會話標記**：快速重開時不會渲染上一局的殘留幀；過載時限制補幀次數，保持響應
- **可觀測性**：兩個迴圈都統計 p50 / p95 / p99 幀耗時和超預算次數，可在除錯面板檢視
- **設計模式**：實體繼承 `GameObject` 抽象類；渲染用策略模式（`RendererRegistry` + `ObjectRenderer`）；介面用狀態機（登入、選單、遊戲中、結算、商店、設定）

<details>
<summary><b>類圖（Mermaid）</b></summary>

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

## 專案結構

```text
Marathon/
├── src/main/java/com/ycom/
│   ├── account/    # 帳號、PBKDF2 密碼雜湊、皮膚、存檔遷移
│   ├── app/        # 程式入口與多執行緒 GameLoop
│   ├── core/       # 配置、時間、難度曲線、每日種子、教程
│   ├── entity/     # 玩家、金幣、障礙、道具
│   ├── event/      # EventBus 與事件型別
│   ├── render/     # 3D 投影、相機、各類渲染器、除錯面板
│   ├── replay/     # 回放錄製、播放與幽靈
│   ├── resource/   # 貼圖與音訊管理
│   ├── settings/   # 設定模型與 JSON 持久化
│   ├── state/      # 介面狀態機
│   ├── system/     # 會話、渲染、碰撞、輸入、生成、任務等系統
│   ├── theme/      # 賽道主題
│   └── world/      # GameWorld 實體容器
├── src/main/resources/assets/   # 音訊與貼圖
├── src/test/java/               # JUnit 5 測試
├── docs/v2/                     # 架構、實施計劃、進度記錄
├── packaging/                   # jpackage 打包指令碼
└── pom.xml
```

## 授權條款

MIT，見 [LICENSE](LICENSE)。
