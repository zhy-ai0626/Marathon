# 地图（赛道主题）设计与集成说明

本文档说明项目的地图体系：地图清单、数据结构、障碍物语言、渲染集成、切换逻辑，以及新增一张地图的完整步骤。

## 1. 地图清单

地图在代码里叫 `TrackTheme`，一份地图 = 一个 `ThemeDefinition`（纯视觉配方）。当前共 **11 张**，覆盖八类环境原型与八种障碍物语言：

| # | 枚举 | 名称 | 类型 | 剪影家族 | 天幕层 | 天气 | 边缘装饰 | 障碍套件 | 主色 |
|---|---|---|---|---|---|---|---|---|---|
| 1 | `CLASSIC_UKIYO_E` | 经典浮世绘 | 和风雪山 | `PEAKS` | — | — | — | `JAPANESE` | 青空 + 米色路面 |
| 2 | `NEON_CITY` | 霓虹都市 | 赛博都市 | `SKYLINE` | — | — | — | `URBAN` | 深蓝 + 青色车道线 |
| 3 | `SUBWAY` | 地铁隧道 | 地下隧道 | `TUNNEL` | — | — | `TUNNEL_RIBS` | `TUNNEL` | 近黑 + 黄色车道线 |
| 4 | `SUNSET_SHRINE` | 落日神社 | 黄昏神社 | `PEAKS` | — | — | — | `JAPANESE` | 紫红天 + 暖橙地面 |
| 5 | `CYBER_HIGHWAY` | 极光高架 | 高架桥 | `SKYLINE` | — | — | `PYLONS` | `URBAN` | 深青 + 薄荷绿 |
| 6 | `DUNES_NIGHT` | 沙海星夜 | 沙漠夜景 | `DUNES` | `STARS` | — | — | `DESERT` | 靛蓝天 + 沙棕 |
| 7 | `BAMBOO_DAWN` | 竹林晨雾 | 竹林晨间 | `FOREST` | — | — | — | `JAPANESE` | 墨绿 + 雾白 |
| 8 | `GLACIER_PASS` | 冰川极光 | 冰川雪原 | `GLACIER` | `AURORA` | `SNOW` | — | `SNOW` | 冷蓝 + 冰白 |
| 9 | `LAVA_CAVERN` | 熔岩洞窟 | 火山洞窟 | `CAVERN` | — | `EMBERS` | `CAVERN` | `LAVA` | 暗红 + 熔岩橙 |
| 10 | `CHANGAN_FESTIVAL` | 长安灯会 | 中式灯会夜景 | `WALL` | `STARS` | — | — | `CHINESE` | 绛红天 + 暖石路面 |
| 11 | `ROUTE_66` | 66 号公路 | 美式公路 | `SKYLINE` | — | — | `PYLONS` | `AMERICAN` | 晴空蓝 + 沥青灰 |

剪影家族共 8 个，各自独占一种远景轮廓，11 张地图在远景上互不重复：

- `PEAKS`：浮世绘雪山（原有）。
- `SKYLINE`：城市天际线，带亮窗格与视差（霓虹都市 / 极光高架 / 66 号公路共用家族，但配色与边缘装饰不同）。
- `TUNNEL`：隧道口。
- `DUNES`：两层正弦沙丘曲线，山脊描边，视差 0.55 / 1.0。
- `FOREST`：两层竹林，竹节环 + 叶冠，逐根高度与宽度由确定性哈希决定。
- `GLACIER`：两层冰脊三角，顶点偏移与宽度随机，顶部覆盖雪帽。
- `CAVERN`：不规则洞顶（石钟乳下缘）+ 暖色描边，配合 `CAVERN` 边缘装饰生成沿线石笋。
- `WALL`：中式城墙，垛口 + 马面 + 带翘檐的城楼，视差 0.5 / 1.0。

## 2. 障碍物语言（ObstacleKit）

地图不只要"看起来不同"，还要"玩起来不同"。`ObstacleKit` 给每张地图一套专属的障碍物造型，部分套件额外带一种**标志性运动障碍**：

| 套件 | 用于 | 普通路障造型 | 标志性障碍 | 机制 |
|---|---|---|---|---|
| `JAPANESE` | 经典浮世绘 / 落日神社 / 竹林晨雾 | 原有精灵图 | — | 静态占道 |
| `URBAN` | 霓虹都市 / 极光高架 | 原有精灵图 | — | 静态占道 |
| `TUNNEL` | 地铁隧道 | 原有精灵图 | — | 静态占道 |
| `CHINESE` | 长安灯会 | 石灯笼（基座 + 灯室 + 翘檐 + 宝顶） | 灯串（`SWINGING`） | 横向摆动，扫幅 1.4 车道 |
| `AMERICAN` | 66 号公路 | 橙白斜纹施工护栏 | 油桶（`ROLLING`） | 从前方 12 米滚来，滚速 4 m/s |
| `DESERT` | 沙海星夜 | 风蚀砂岩（平底双峰） | 方尖碑（`RISING`） | 周期 3.6 秒，半周期占道 |
| `SNOW` | 冰川极光 | 冰棱碎块（锯齿顶） | 冰锥（`FALLING`） | 周期 2.8 秒，半周期占道 |
| `LAVA` | 熔岩洞窟 | 玄武岩块 + 发光裂缝 | — | 静态占道 |

### 三条不变量

1. **标志性障碍永远不比它替换的静态路障更难。**
   - 摆动的灯串在每周期里有一段完全离开本车道，玩家可以选择"等它摆开"或"换道"，两条路都通。
   - 方尖碑 / 冰锥有 `BLOCKING_DUTY = 0.5`，即半周期让开车道；且初始相位设在 `period * 0.62`，第一次遭遇时一定处于**让开**状态，不会出现盲撞。
   - 滚动的油桶比静态路障提前 12 米生成，接近距离不短于静态路障，且从玩家身后 14 米起自动回收。

2. **标志性障碍在仿真里仍是 `AvoidMethod.CHANGE_LANE`。**
   `Variant` 只描述表现与运动，不改变 `AvoidMethod`。因此 AI 观察向量、回放统计、`ChunkValidator` 的"每行至少留一条可通行车道"判定全部零改动。

3. **升级到标志性障碍的选择是 `(z, lane)` 的纯函数。**
   `EntityFactory.signatureSlot(z, lane)` 用 `doubleToLongBits(z)` 与 `lane` 做 SplitMix 式混合，`floorMod(h, 3) == 0` 时升级。不依赖 RNG、不依赖调用顺序，所以同一份回放、同一个幽灵轨迹在任何机器上重建出完全相同的关卡。

### 套件如何传到实体工厂

```
TrackTheme.definition().obstacleKit()
   ├─ PlayingState（开局 + 每次切区）→ GameSession.setObstacleKit()
   │      → SpawnSystem.setObstacleKit() → EntityFactory.setKit()
   └─ ReplayPlayer（开局 + 每次切区）→ GameSession.setObstacleKit()
```

`EntityFactory` 的默认套件是 `JAPANESE`，因此不显式设置时（AI 训练脚手架、纯物理测试）行为与扩展前完全一致。

## 3. 素材调研与取舍

联网调研结论：

| 来源 | 内容 | 许可 | 结论 |
|---|---|---|---|
| Subway Surfers（World Tour） | 每 3 周（节假日 4 周）更换一次城市主题，城市主题 + 节日主题轮换 | 商业素材，不可用 | 作为**节奏参考**：轮换周期与"同一玩法、不同皮肤"的设计 |
| Kenney — Background Elements / Remastered | 110 个分层背景元素，含森林、沙漠、城市、太空等层 | CC0 1.0 | 许可友好，但为像素/矢量扁平风，与本项目"浮世绘照片剪影 + 程序化几何"风格冲突 |
| OpenGameArt — CC0 Backgrounds 合集 | 各类 2D 背景（森林、洞穴、太空等） | CC0 | 同上，分辨率与透视不匹配三车道 3D 投影 |

因此本项目**不引入第三方位图**，改为：

1. 远景、天幕、天气、障碍物全部**程序化绘制**，与现有 `PEAKS`/`SKYLINE`/`TUNNEL` 的实现方式一致；
2. 路边景物复用已有贴图键（`bldg_bamboo`、`bldg_pine`、`bldg_bell`、`bldg_lantern` 等），不新增二进制资源；
3. 保留 `ThemeDefinition.backgroundAsset` 槽位：若后续要接入 CC0 背景图，把图片放进 `src/main/resources/assets/textures/`，在 `AssetManager.init()` 里加一行 `loadImage(key, file)`，再在主题里写 `background("key")` 即可，无需改渲染代码。

这样做的好处：零许可风险、零包体增长、风格统一、不触碰 8192×8192 图集容量。

## 4. 数据结构

`ThemeDefinition` 是不可变 record，共 22 个字段，全部只影响表现：

| 字段 | 作用 |
|---|---|
| `backgroundAsset` | 静态背景图键；`null` 时回退到天空渐变 |
| `skyTop` / `skyHorizon` | 天空渐变两端颜色 |
| `nearPeak` / `farPeak` | 剪影近/远层颜色（也被洞窟岩壁、城墙垛口复用） |
| `ground` | 地面填充色 |
| `fog` / `fogStrength` | 地平线雾色与强度（0–1） |
| `useRoadTexture` | 是否用 `road_texture` 贴图路面，否则走程序化路面 |
| `trackSurface` / `laneLine` | 程序化路面底色与车道线颜色 |
| `drawScenery` | 是否绘制路边景物（由 `sceneryKeys` 是否为空推导） |
| `edge` | 沿线边缘装饰：`NONE` / `TUNNEL_RIBS` / `PYLONS` / `CAVERN` |
| `laneChevrons` | 车道方向箭头 |
| `obstacleTint` | 障碍物叠加色（可空） |
| `hudAccent` | HUD 强调色，也是主菜单色板的颜色 |
| `bgmFile` | 主题 BGM；文件缺失时自动回退默认曲目 |
| `silhouette` | 远景剪影家族（8 种） |
| `skyLayer` | 烘焙进背景缓存的天幕层：`NONE` / `STARS` / `AURORA` |
| `weather` | 逐帧天气覆盖层：`NONE` / `SNOW` / `EMBERS` |
| `sceneryKeys` | 路边景物贴图键列表（不可变副本） |
| `obstacleKit` | 该地图的障碍物语言与标志性障碍家族 |

设计要点：

- 五个枚举（`Silhouette` / `EdgeDressing` / `SkyLayer` / `Weather` / `ObstacleKit`）都做 `null → 默认值` 归一化，`sceneryKeys` 用 `List.copyOf` 拷贝，主题对象无法被调用方修改。
- 关键颜色在紧凑构造器里 `requireNonNull`，`fogStrength` 越界直接抛 `IllegalArgumentException`，避免半残主题进入渲染。
- 提供 `ThemeDefinition.builder()`：22 个位置参数极易写错，Builder 让每张地图的声明可读、可 diff。
- `TrackTheme` 内嵌 `Scenery` 持有类，解决"枚举常量静态初始化时不能引用尚未初始化的枚举实例字段"的坑（`UKIYO` / `SHRINE` / `BAMBOO` / `GLACIER` / `LANTERN`）。

## 5. 渲染集成

`RenderSystem` 的绘制顺序（与原有管线一致，仅插入新层）：

```
背景缓存（天空/背景图 + 天幕层，一次性烘焙）
  → 视差中景（silhouette 剪影）
  → 主题路面
  → 边缘装饰（edge：隧道肋 / 高架立柱 / 洞窟石笋）
  → 路边景物（sceneryKeys）
  → 地平线雾（软边渐变）
  → 世界物体（投影排序；ObstacleRenderer 按 obstacleKit 分派造型）
  → 幽灵
  → 粒子
  → 天气覆盖层（weather）
  → HUD
```

障碍物绘制分派（`ObstacleRenderer.render`）：

```
CONTAINER_WITH_RAMP → 集装箱 + 斜坡
标志性 variant      → drawSignature（灯串 / 油桶 / 方尖碑 / 冰锥）
非 JAPANESE/URBAN/TUNNEL → drawThemedBlock（按套件分派到 CHINESE/AMERICAN/DESERT/SNOW/LAVA）
其余                → 原有精灵图
```

性能约定：

- 静态内容（星野、极光、背景图）只在切主题时重建一次 `backgroundCache`，运行期零成本。
- 动态内容（沙丘/竹林/冰脊/洞窟/城墙、石笋、雪/余烬）全部用 `hash01(int)` 确定性哈希，逐帧绘制但无随机抖动，单帧新增几十到一百多个图元，远低于原有路面分段与景物绘制量。
- 天气覆盖层固定在 72（雪）/ 56（余烬）个粒子，不随时间增长。
- 主题化障碍物是纯 `GraphicsContext` 图元（多边形 / 矩形 / 椭圆），不加载任何新贴图。

## 6. 切换逻辑

| 场景 | 规则 | 代码位置 |
|---|---|---|
| 主菜单 · 色板 | 11 个色板 = 11 张地图，点击直接选中并写入设置；每日挑战模式下色板变暗锁定 | `MainMenuState.drawThemeSwatches` / `swatchAt` |
| 主菜单 · 主题按钮 | 点击按声明顺序循环到下一张（保留旧交互） | `MainMenuState.update` → `TrackTheme.next()` |
| 持久化 | `GameSettings.selectedTheme` 存枚举名，未知值回退经典 | `SettingsRepository` / `TrackTheme.fromId` |
| 每日挑战 | 忽略玩家选择，由当日种子决定：`seed % 11` | `TrackTheme.dailyTheme` |
| 无尽模式 | 每 800 米一个区域，从起始主题开始，其余按种子洗牌后依次轮换，一轮走完 11 张再重复 | `TrackTheme.endlessZoneTheme` + `PlayingState.render` |
| 切区表现 | 0.65 秒色幕 + "区域 N · 地图名"横幅 + BGM 切换 | `RenderSystem.transitionToTheme` |
| 切区障碍 | 切区同时切换 `ObstacleKit`，新区域立刻使用新障碍语言 | `PlayingState.render` → `GameSession.setObstacleKit` |
| 回放查看器 | 用回放种子重算同样的区域序列，并在同一 `z` 处重新套用套件 | `ReplayPlayer` |

因为 `endlessZoneTheme` 会遍历 `values()`，新增地图会自动进入无尽轮换与每日映射，**不需要改动切换代码**。

## 7. 新增一张地图的步骤

1. 在 `TrackTheme` 里追加一个枚举常量（放在末尾，避免打乱已有声明顺序与 `next()` 语义）。
2. 用 `ThemeDefinition.builder()` 声明调色板与图层；能复用已有 `Silhouette` / `EdgeDressing` / `SkyLayer` / `Weather` / `ObstacleKit` 就不要新增。
3. 需要新轮廓时，在 `ThemeDefinition.Silhouette` 增加枚举值，并在 `RenderSystem.drawMidground` 的 `switch` 中补一个分支；需要新沿线装饰同理走 `EdgeDressing`。
4. 需要新的障碍物语言时，在 `ObstacleKit` 增加枚举值（并决定是否复用某个 `Signature`），在 `ObstacleRenderer.drawThemedBlock` 的 `switch` 里补一个 `drawXxx` 方法。
5. 若需要新贴图：图片放 `src/main/resources/assets/textures/`，在 `AssetManager.init()` 注册；注意单图宽度不要超过 8192 图集上限。
6. 跑 `./mvnw -Dtest='TrackThemeTest,ObstacleKitTest' test`：会自动校验标签唯一、地图数量下限、8 个剪影家族齐备、`drawScenery` 与 `sceneryKeys` 一致、每套件映射到地图、每种 `Signature` 恰好被一个套件使用、无尽轮换可遍历全部地图，以及每个套件确实生成自己的标志性障碍且仍为 `CHANGE_LANE`。

## 8. 与现有功能的一致性

- 地图是**纯表现层**：`GameWorld`、`ChunkLibrary`、`CollisionSystem`、`ScoreSystem`、`ReplayCodec` 都不读取 `TrackTheme`，因此新增地图不会改变赛道生成、判定、计分与回放兼容性。
- 障碍物套件同样是**表现层扩展**：`Obstacle.Variant` 只影响绘制与运动，`AvoidMethod` 保持 `CHANGE_LANE`，碰撞判定、AI 观察、`ChunkValidator` 与回放统计均不受影响。
- 原有 5 张地图的 18 个视觉字段取值逐一保持不变（`tunnelRibs` 布尔量等价迁移为 `edge = TUNNEL_RIBS`），唯一有意的观感调整是把雾带从"上硬边"改为"地平线软边渐变"。
- AI 训练与评估（`ai/`）只依赖 Java 侧物理与观察接口，与地图无关；`EntityFactory` 默认套件为 `JAPANESE`，未显式设置时行为与扩展前一致。
- 测试覆盖：`TrackThemeTest` 14 项 + `ObstacleKitTest` 8 项，全量 `./mvnw -o test` 共 254 项通过。
