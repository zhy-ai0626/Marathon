# 三车道跑酷 AI

在项目根目录用 JDK 21+ 和 Python 3.10+ 运行。Python 基线只依赖标准库，第一次运行时 Maven 会准备 JavaFX 依赖。

```bash
python3 ai/runner.py --episodes 100 --seed-start 10000
python3 ai/runner.py --view target/runner-ai/10000-rule.replay.json
python3 ai/runner.py --view target/runner-ai/10000-random.replay.json
```

每个种子分别跑随机策略和规则策略。逐局结果写入 `target/runner-ai/results.csv`，两份回放取自同一个种子。窗口里按空格暂停或继续，按 R 重播，按 Esc 关闭。

## DQN 训练与评估

在项目根目录安装训练依赖，然后训练、评估和查看回放。

```bash
python3 -m pip install -r ai/requirements.txt
python3 ai/dqn.py --steps 160000 --seed 42 --output target/runner-ai-dqn
python3 ai/runner.py --model target/runner-ai-dqn/model.pt
python3 ai/runner.py --view target/runner-ai-dqn/evaluation/30000-dqn.replay.json
```

训练从种子 0–9999 采样赛道，每次用 20000–20049 验证并选择模型。默认最终测试使用 30000–30099，随机、规则与 DQN 逐条配对。种子 42 控制训练时的随机选择。

`training.csv` 记录验证表现，`model.pt` 保存验证表现最好的模型。最终对比写入 `evaluation/results.csv` 和 `evaluation/summary.csv`，并为第一个测试种子分别导出三种策略的回放。

## 连续换道与动作效率

`LANE_WEAVE` 把路障排成 2–4 排一组，组内间距缩短到 13–17 米，相邻路障排的通行车道会切换。两次训练从同一训练种子池采样，训练随机种子、步数和验证赛道相同。效率版在探索、选动作和计算 DQN 目标值时屏蔽朝赛道外侧的动作，每次生效的换道额外扣 0.03 奖励。评估继续使用真实生存距离。

```bash
python3 ai/dqn.py --course LANE_WEAVE --steps 240000 --seed 42 --output target/runner-ai-weave/reference
python3 ai/dqn.py --course LANE_WEAVE --steps 240000 --seed 42 --lane-change-cost 0.03 --mask-edge-actions --output target/runner-ai-weave/efficient
python3 ai/runner.py --course LANE_WEAVE --model target/runner-ai-weave/efficient/model.pt --reference-model target/runner-ai-weave/reference/model.pt
python3 ai/runner.py --view target/runner-ai-weave/evaluation/52000-dqn.replay.json
```

连续换道赛道的训练种子为 41000–50999，验证为 51000–51049，最终测试为 52000–52099。评估会记录目标车道实际改变的次数、被车道边界忽略的朝外动作次数，以及两项指标的每百米频率。回放文件名中的 `dqn_reference` 是使用原奖励训练的模型，`dqn` 是效率版。

## 换道、跳跃与滑铲

`MIXED_ACTIONS` 在同一条 30 秒赛道上混合封道、低障碍和连续高障碍。连续高障碍由两排相距 8 米的障碍组成，滑铲需要覆盖两排。每个决策仍推进最多 6 个物理步，共用原游戏的动作缓冲、速度和碰撞判定。

混合赛道在前三个动作之外增加 `3` 跳跃和 `4` 滑铲。观察增加角色的垂直位置 `y`、滑铲状态 `sliding` 和各车道最近的障碍类型 `obstacleTypes`。评估中的跳跃、滑铲次数统计策略发出的指令。

训练赛道种子为 61000–70999，验证为 71000–71049，最终测试为 72000–72099。本次使用训练随机种子 42 和 84，各训练 48 万步。两份最佳模型的验证距离相同，最终测试选用发出的跳跃、滑铲和生效换道合计较少的种子 84 模型。

```bash
python3 ai/dqn.py --course MIXED_ACTIONS --steps 480000 --seed 84 --mask-edge-actions --output target/runner-ai-mixed/seed84
python3 ai/runner.py --course MIXED_ACTIONS --model target/runner-ai-mixed/seed84/model.pt --reference-model target/runner-ai-weave/efficient/model.pt
python3 ai/runner.py --view target/runner-ai-mixed/evaluation/72000-dqn.replay.json
```

在混合赛道的这组对比中，`dqn_reference` 是直接移植的三动作模型。

## 训练接口

`dqn.py` 与基线共用 `runner.py` 的 `Runner.reset(seed)` 和 `Runner.step(action)`。每个 `Runner` 拥有自己的 Java 进程，同一进程顺序运行不同回合。

- 默认的 `LANE_BLOCKS` 是 30 秒静态路障赛道。用 `reset(seed, "SINGLE_GATE")` 可以运行 3 秒的中央路障验收场景。
- 观察包括实际横坐标 `x`、目标车道 `lane`、当前前进速度 `speed`，以及按左、中、右排列的 `obstacleDistances`。速度单位为米每秒，距离单位为米，最远观察范围为 60 米。
- 所有模式支持 `0` 保持、`1` 左移、`2` 右移。一次决策最多推进 6 个物理步，指令在第一个物理步触发。撞车是 `terminated`，跑满时限是 `truncated`。
- 奖励等于本次决策前进距离除以 10，撞车再减 1。回合结束后，`Runner.replay()` 可导出同一个种子下按物理步记录的动作。

固定赛道验收和回放一致性测试可用 `./mvnw -Dtest=TrainingRunTest test` 运行。
DQN 的训练目标和模型加载可用 `python3 -m unittest discover -s ai` 验证。
