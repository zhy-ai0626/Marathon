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

## 五动作 DQN 的跳跃与滑铲效率

对照源码提交为 `717bd47`。对照模型使用种子 84、48 万次训练决策和边界动作屏蔽，保留的是第 32 万步检查点。对照模型、训练日志和原评估的本地备份在 `ai/artifacts/vertical-efficiency/reference/`，`manifest.json` 记录校验值。

本实验沿用同一架构、种子 84、48 万次训练决策和训练赛道种子 61000–70999。每发出一次跳跃或滑铲指令，Python 从当步训练奖励扣掉 `--vertical-action-cost`。Java 继续使用原有物理、动作缓冲和奖励。对照与候选模型先在 71000–71049 验证。两类指令相对对照各减少至少 30%，且至少跑满 49/50 的候选优先，候选间比较两类指令中较小的降幅。系数锁定后，用新种子 73000–73099 对原模型、优化版和规则策略做配对测试。

```bash
for cost in 0.03 0.08 0.16; do
  python3 ai/dqn.py --course MIXED_ACTIONS --steps 480000 --seed 84 --mask-edge-actions \
    --vertical-action-cost "$cost" --output "ai/artifacts/vertical-efficiency/cost-$cost"
done
```

本次验证选中成本 `0.08` 的第 44 万步模型，三组候选的结果写入 `ai/artifacts/vertical-efficiency/validation-selection.csv`。在项目根目录可复跑当轮对照或查看配对录像。

```bash
python3 ai/runner.py --course MIXED_ACTIONS --seed-start 73000 --episodes 100 \
  --model ai/artifacts/vertical-efficiency/cost-0.08/model.pt \
  --reference-model ai/artifacts/vertical-efficiency/reference/seed84/model.pt \
  --output ai/artifacts/vertical-efficiency/evaluation
python3 ai/runner.py --view ai/artifacts/vertical-efficiency/evaluation/73000-dqn_reference.replay.json
python3 ai/runner.py --view ai/artifacts/vertical-efficiency/evaluation/73000-dqn.replay.json
```

评估 CSV 同时记录发出的指令、实际起跳、滑铲开始、滑铲续时，以及未被物理系统消费的指令。未消费数也包括回合结束时还留在缓冲里的指令。滑铲续时会真实重置滑铲计时器。
混合赛道回放的窗口标题显示累计指令和实际动作次数。

当轮的 100 条赛道上，两版 DQN 都跑满 30 秒。每局跳跃指令从 14.36 降到 8.24，滑铲指令从 18.48 降到 7.47。滑铲续时从 6.10 降到 0，生效换道从 21.49 增到 71.73。逐局与汇总结果保存在 `ai/artifacts/vertical-efficiency/evaluation/`。种子 73000–73099 后来参与过模型选型，不作为独立检验。

## 三类动作的联合成本

保持纵向动作成本 `0.08` 和边界动作屏蔽，只给确实改变目标车道的换道扣奖励。三个候选都使用训练随机种子 84、48 万决策步和相同的训练赛道池。每个检查点用 71000–71049 验证。优先跑满所有验证赛道，然后按生效换道、跳跃指令和滑铲指令的上限 21.49、9.064、8.217 筛选模型，达标时选总动作数最少的。总动作数是生效换道加跳跃指令和滑铲指令。

```bash
for cost in 0.06 0.12 0.24; do
  python3 ai/dqn.py --course MIXED_ACTIONS --steps 480000 --seed 84 --mask-edge-actions \
    --vertical-action-cost 0.08 --lane-change-cost "$cost" --validation-action-limits 21.49 9.064 8.217 \
    --output "ai/artifacts/joint-action-efficiency/cost-$cost"
done
```

验证集选定模型后，当轮用 74000–74099 测试，并在上一轮的 73000–73099 做对照复测。四个固定比较对象为规则、原 DQN、纵向优化 DQN 和新 DQN。评估器用 `--reference-model`、`--current-model` 和 `--model` 分别加载三份模型。两批种子后来参与过模型选型，不作为独立检验。

三个候选各有跑满验证集的检查点，全部动作达标的检查点为零。跨系数优先选择满足动作上限项数最多的跑满模型，因而锁定 `0.24` 的第 48 万步模型。该模型的验证均值为每局生效换道 11.98 次、跳跃 7.78 次、滑铲 12.40 次。选型结果在 `ai/artifacts/joint-action-efficiency/validation-selection.csv`。

```bash
for first_seed in 74000 73000; do
  python3 ai/runner.py --course MIXED_ACTIONS --seed-start "$first_seed" --episodes 100 \
    --reference-model ai/artifacts/vertical-efficiency/reference/seed84/model.pt \
    --current-model ai/artifacts/vertical-efficiency/cost-0.08/model.pt \
    --model ai/artifacts/joint-action-efficiency/cost-0.24/model.pt \
    --output "ai/artifacts/joint-action-efficiency/test-$first_seed"
done
```

当轮 74000–74099 跑满 100/100，生效换道 12.18 次、跳跃指令 7.87 次、滑铲指令 12.52 次，合计 32.57 次。滑铲高于 8.217 次的上限，因此未通过当轮全部验收。73000–73099 也跑满 100/100，三类动作分别为 12.30、7.85 和 12.27 次。

## 动作效率的最终一轮

固定生效换道成本 `0.24` 和跳跃指令成本 `0.08`，保持边界动作屏蔽。三个滑铲成本候选使用同一训练随机种子 84、48 万步和相同的训练赛道。以下是当时的训练命令。本次修正评估流程复用已锁定的检查点。

```bash
for cost in 0.12 0.16 0.24; do
  python3 ai/dqn.py --course MIXED_ACTIONS --steps 480000 --seed 84 --mask-edge-actions \
    --lane-change-cost 0.24 --vertical-action-cost 0.08 --slide-action-cost "$cost" \
    --validation-action-limits 21.49 9.06 8.22 --output "ai/artifacts/final-action-efficiency/slide-$cost"
done
```

**73000–73099 和 74000–74099 参与过选型，不作为独立检验。** 两批原始结果保留在 `ai/artifacts/final-action-efficiency/test-73000/` 和 `test-74000/`，历史候选表保留在 `candidate-summary.csv`。

### 验证集选型

用 `python3 ai/select_final.py` 在 71000–71049 上评估四份锁定检查点，原 DQN 在同一验证集上的动作合计 54.40 次作为对照。优先选择跑满 50/50、同时满足三个动作上限 21.49、9.06、8.22 且总动作数低于对照的模型。全项达标的候选按动作总数排序。若均未达标，依次比较跑满数、相对上限的最大超幅和动作总数。所有排名指标都来自验证集。

| 候选 | 检查点 | 跑满 | 生效换道 | 跳跃指令 | 滑铲指令 | 合计 | 最大超幅 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 上一轮，滑铲成本 0.08 | 480000 | 50/50 | 11.98 | 7.78 | 12.40 | 32.16 | 50.85% |
| 滑铲成本 0.12 | 470000 | 50/50 | 8.80 | 10.62 | 9.24 | 28.66 | 17.22% |
| 滑铲成本 0.16 | 230000 | 50/50 | 15.08 | 8.68 | 10.42 | 34.18 | 26.76% |
| **滑铲成本 0.24** | **480000** | **50/50** | **16.42** | **10.22** | **8.44** | **35.08** | **12.80%** |

四个候选都还有动作超限。滑铲成本 `0.24` 的第 48 万步检查点最大超幅最小，定为最终模型，权重与修正前一致。`ai/artifacts/final-action-efficiency/final/selection.json` 保存验证指标和模型校验值，逐局验证结果见 `validation-results.csv`。

### 独立主测试

模型选定后，仅在新种子 75000–75099 上执行一次三策略评估。

| 策略 | 跑满 30 秒 | 生效换道 | 跳跃指令 | 滑铲指令 | 合计 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 规则 | 100/100 | 6.50 | 7.49 | 7.41 | 21.40 |
| 原 DQN | 100/100 | 21.99 | 14.77 | 19.11 | 55.87 |
| **最终 DQN** | **100/100** | **15.71** | **9.95** | **8.23** | **33.89** |

最终模型满足跑满率、换道和总动作数要求。跳跃和滑铲均值分别超出上限 0.89 和 0.01 次。逐局与汇总结果保存在 `ai/artifacts/final-action-efficiency/test-75000/`。

```bash
python3 ai/runner.py --view ai/artifacts/final-action-efficiency/test-75000/75000-rule.replay.json
python3 ai/runner.py --view ai/artifacts/final-action-efficiency/test-75000/75000-dqn_reference.replay.json
python3 ai/runner.py --view ai/artifacts/final-action-efficiency/test-75000/75000-dqn.replay.json
```

## 泛化与稳健性评估

固定原 DQN 和上一节最终 DQN 的权重、模型输入和动作决策。使用种子 76000–76099 比较两份模型和规则策略在 `MIXED_ACTIONS` 的 120 秒表现。跨赛道测试用种子 77000–77099 的 `LANE_BLOCKS` 和 78000–78099 的 `LANE_WEAVE`，每局 30 秒，比较同一最终 DQN 与规则策略。

`--duration-seconds` 设置局长，真实赛道默认 30 秒。跨赛道用 `--five-actions` 为两种策略启用五动作接口和带障碍类型的观察，赛道生成和物理保持不变。每分钟动作数用同一策略所有回合的动作总数除以实际存活分钟数，提前撞车的回合按实际模拟步数计时。动作总数仍为生效换道加跳跃、滑铲指令。

| 赛道与局长 | 策略 | 跑满 | 平均距离（米） | 动作每分钟 |
| --- | --- | ---: | ---: | ---: |
| MIXED_ACTIONS · 120 秒 | 规则 | 100/100 | 3750.12 | 57.06 |
| MIXED_ACTIONS · 120 秒 | 原 DQN | 97/100 | 3648.85 | 182.88 |
| MIXED_ACTIONS · 120 秒 | 最终 DQN | 20/100 | 2533.34 | 79.86 |
| LANE_BLOCKS · 30 秒 | 规则 | 100/100 | 712.56 | 26.60 |
| LANE_BLOCKS · 30 秒 | 最终 DQN | 33/100 | 404.63 | 135.59 |
| LANE_WEAVE · 30 秒 | 规则 | 100/100 | 712.56 | 66.32 |
| LANE_WEAVE · 30 秒 | 最终 DQN | 100/100 | 712.56 | 204.42 |

逐局记录、碰撞类型和总表存放在 `ai/artifacts/generalization/`。最终 DQN 的 80 次长局失败都撞到滑铲障碍，67 次 `LANE_BLOCKS` 失败都撞到封道障碍。

- `76000` 在 66.60 秒、1881.13 米时撞到高横杆。碰撞时角色处于站立状态。
- `77000` 在 1.10 秒、22.15 米时撞到中央封道障碍。碰撞时角色仍在中央车道范围内。

```bash
python3 ai/runner.py --view ai/artifacts/generalization/mixed-120s/76000-dqn-failure.replay.json
python3 ai/runner.py --view ai/artifacts/generalization/lane-blocks-30s/77000-dqn-failure.replay.json
```

## 稳健性退化诊断

冻结四份既有检查点，与规则策略在同一批种子上逐局配对。两条赛道对所有策略开放同一五动作接口。诊断使用 `MIXED_ACTIONS` 的 79000–79099 和 `LANE_BLOCKS` 的 79500–79599，保留前一轮的三批独立种子。

| 策略 | 混合赛道 120 秒跑满 | 封道赛道 30 秒跑满 |
| --- | ---: | ---: |
| 规则 | 100/100 | 100/100 |
| 原 DQN | 100/100 | 4/100 |
| 纵向成本 0.08 | 96/100 | 0/100 |
| 换道成本 0.24 | 74/100 | 0/100 |
| 最终 DQN | 19/100 | 33/100 |

混合长局全部策略都通过前 30 秒。四份检查点的训练环境速度上限是 27.50 m/s，长局在 60 秒达到 35 m/s。纵向成本版的 4 次失败全是封道碰撞，换道成本版的 26 次失败全是高横杆碰撞。最终模型 81 次失败中，18 次发生在 30–60 秒，63 次发生在 60 秒之后，失败速度为 29.40–35.00 m/s。80 次撞高横杆前都发过滑铲指令，并在滑铲结束的同一个决策步碰撞。把这些回合最后一次滑铲指令对应的观察速度截在 27.50 m/s，78 次指令会改为保持。这个只重算模型输入的诊断表明其决策依赖速度，无法单独测定改变游戏速度后的跑满率。原 DQN 在同样的实际长局速度下全部跑满，而且在最终模型撞高横杆前的最后一条相同观察上，77/80 次选择滑铲，最终模型 80/80 次选择保持。

封道赛道有 12 局首排只封中央，这种首排不会在四份模型的混合训练赛道生成。原 DQN、纵向成本版和换道成本版都在这 12 局的首排失败，最终模型在其中 2 局首排失败，分别是 `79509` 和 `79591`，碰撞时为 1.10 秒、20.275 m/s。两局最终模型开局已移向安全的右侧，0.80 秒开始往中央折返，最后在中央范围内撞上。观测分布变化与折返行为都可在记录中核查。检查点的奖励配置、选中步数和学习结果不同，这组比较不能单独识别动作成本的因果效应。

```bash
python3 ai/diagnose_robustness.py
python3 ai/diagnose_robustness.py --summarize-only
```

首条命令需要新输出目录，已有诊断目录时可用 `--output` 指定新目录。第二条命令只由 `episodes.csv` 复算 `summary.csv`。默认目录 `ai/artifacts/robustness-diagnosis/` 中还包含检查点校验值，以及 `decisions.jsonl.gz`，后者保存每局前 2 秒的观察和动作、碰撞前最多 12 次决策、碰撞时的观察，以及把同一份观察交给其他冻结策略的结果。

## 稳健性修复训练

每个候选都从同一份冻结的旧最终 DQN 权重出发，重新初始化优化器和经验缓冲区，固定训练种子 84，各执行 48 万决策步。混合赛道仍用训练种子 61000–70999，30 秒回合均匀抽选五档起速 20、23.75、27.5、31.25、35 m/s，之后按现有速度曲线加速。A 只跑这套混合课程。B 和条件候选 C 从原速 `LANE_BLOCKS` 抽约 30% 的训练回合，封道训练种子为 0–9999，包含只封中央的首排。A、B 的生效换道、跳跃指令和滑铲指令成本分别为 0.24、0.08、0.24。只有 A、B 均未通过稳健性验证才训练 C，三项成本一起减半。

三组验证种子为 71100–71149（混合 30 秒）、71200–71249（混合 120 秒）、71300–71349（封道 30 秒），每组从正常起速开始。每个候选在 36 万到 48 万步每隔 1 万步验证一次，门槛为跑满 50/50、48/50、45/50。稳健性过线后按短混合局三类动作合计从少到多排序，效率线为每局少于 55.87 次。如果没有稳健性过线者，依次比较最大的跑满率缺口、缺口合计和动作总数。所有选型指标来自这三组验证种子。

| 候选 | 保留检查点 | 混合 30 秒 | 混合 120 秒 | 封道 30 秒 | 短混合动作/局 | 稳健性 |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| **A** | **480,000** | **50/50** | **50/50** | **49/50** | **37.26** | **达标，选中** |
| B | 450,000 | 49/50 | 49/50 | 50/50 | 32.94 | 短混合差 1 局 |

A 已达稳健性验证线，本轮跳过 C。B 仍完成 48 万训练步，表中保留的是其验证最好的 45 万步检查点。

选定的模型与规则、原 DQN、上一版最终 DQN 在固定种子 75000–75099（混合 30 秒）、76000–76099（混合 120 秒）、77000–77099（封道 30 秒）和 78000–78099（连续换道 30 秒）上复测一次。前 3 组测试门槛为 100/100、95/100、90/100。连续换道组用于观察迁移表现。

每格为跑满局数和每局平均三类动作总数。平均数包含提前碰撞的回合。

| 策略 | 混合 30 秒 | 混合 120 秒 | 封道 30 秒 | 连续换道 30 秒 |
| --- | ---: | ---: | ---: | ---: |
| 规则 | 100/100 · 21.40 | 100/100 · 114.12 | 100/100 · 13.30 | 100/100 · 33.16 |
| 原 DQN | 100/100 · 55.87 | 97/100 · 356.32 | 4/100 · 13.24 | 100/100 · 39.76 |
| 当前最终 DQN | 100/100 · 33.89 | 20/100 · 113.34 | 33/100 · 39.69 | 100/100 · 102.21 |
| 候选 A | 100/100 · 36.45 | 100/100 · 194.58 | 88/100 · 50.86 | 100/100 · 127.25 |

A 通过短混合、长混合及短混合动作效率门槛，封道跑满率差 2 局。保留 `ai/artifacts/final-action-efficiency/final/model.pt` 作为当前最终模型。候选 A 的检查点、验证和测试逐局记录分别保存在 `ai/artifacts/robustness-repair/A/model.pt`、`validation/` 和 `test/`。

```bash
python3 ai/train_robustness_repair.py
python3 ai/evaluate_robustness_repair.py test \
  --validation ai/artifacts/robustness-repair/validation \
  --current-model ai/artifacts/robustness-repair/previous-final.pt \
  --output ai/artifacts/robustness-repair/test
```

训练和测试各使用一个新输出目录。训练日志中的 `curriculum.json` 记录各档实际起跑次数，`checkpoint-validation.csv` 记录各检查点的验证指标。测试只载入已按验证集锁定并校验过的检查点，逐局记录和汇总保存在测试目录中。

## 真实无尽评估与单因素修复

### 正式无尽基准测试

`ai/evaluate_endless.py` 在真实 `ENDLESS` 模式（`MEDIUM`、单局最长 120 秒、五动作接口与实况障碍观察）上使用同一批种子配对评估规则策略、当前最终 DQN 和候选 A，保存逐局 CSV（含平均距离、30 秒存活率、800 米到达率和碰撞原因）、汇总表、撞车前 15 步决策轨迹（`decisions.jsonl.gz`）、跳跃轨迹诊断（`diagnosis.json`）与典型回放（`replays/`）。

```bash
python3 ai/evaluate_endless.py --output ai/artifacts/endless-baseline
```

在基线种子 `80000..80099` 上：

| 策略 | 平均距离（米） | 30 秒存活 | 800 米到达 | 碰撞（跳 / 滑 / 封道 / 集装箱） |
| --- | ---: | ---: | ---: | --- |
| 规则 | 258.14 | 3/100 | 1/100 | 31 / 12 / 53 / 4 |
| 当前最终 DQN | 101.71 | 0/100 | 0/100 | 64 / 16 / 19 / 1 |
| 候选 A | 107.30 | 0/100 | 0/100 | 73 / 17 / 8 / 2 |

候选 A 在 `MIXED_ACTIONS` 的高速收益未能迁移到真实无尽。`diagnosis.json` 与离线反事实探针定位了同一根因：模型**能看到**单道低障碍（`unseen_obstacle` 仅 1/64 与 0/73），但接地时有 `49/64`（当前最终）和 `55/73`（候选 A）未发出跳跃指令（`no_jump_command`）；把这些单道观测的另外两道补齐为 `MIXED_ACTIONS` 风格的对称三道低障碍后，`49/49` 和 `34/55` 立即改选跳跃。

### 单因素修复与独立验收

保持网络结构、25 维观察编码、边界屏蔽与动作成本 `(0.24, 0.08, 0.24)` 完全不变，仅将训练课程调整为 `55% ENDLESS (81000..81999) + 30% MIXED_ACTIONS + 15% LANE_BLOCKS`，从候选 A 起继续训练 60 万步，并在 `82000..82049`（真实无尽）与 `71100..71349`（固定三项验证）联合选型（选中第 `460,000` 步，`endless_val = 294.37 m`）。

```bash
python3 ai/train_endless_repair.py --output ai/artifacts/endless-repair
python3 ai/evaluate_endless.py \
  --output ai/artifacts/endless-repair/test-endless-83000 \
  --seed-start 83000 --episodes 100 --duration-seconds 120 --difficulty MEDIUM \
  --extra-model endless_repaired=ai/artifacts/endless-repair/model.pt
python3 ai/train_endless_repair.py \
  --test-fixed ai/artifacts/endless-repair/test-fixed \
  --repaired-model ai/artifacts/endless-repair/model.pt
python3 ai/build_endless_showcase.py
```

独立新种子 `83000..83099` 真实无尽结果与 `75000..78099` 固定回归结果：

| 策略 | 真实无尽平均距离（米） | 30 秒存活 | 800 米到达 | 跳跃碰撞 | 混合 30 秒 | 混合 120 秒 | 封道 30 秒 | 连续换道 30 秒 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 规则 | 255.99 | 0/100 | 0/100 | 25 | 100/100 · 21.40 | 100/100 · 114.12 | 100/100 · 13.30 | 100/100 · 33.16 |
| 当前最终 DQN | 92.42 | 0/100 | 0/100 | 67 | 100/100 · 33.89 | 20/100 · 113.34 | 33/100 · 39.69 | 100/100 · 102.21 |
| 候选 A | 103.07 | 0/100 | 0/100 | 79 | 100/100 · 36.45 | 100/100 · 194.58 | 88/100 · 50.86 | 100/100 · 127.25 |
| **修复版 (`endless_repaired`)** | **292.96** | **4/100** | **1/100** | **17** | **100/100 · 43.06** | **100/100 · 173.34** | **100/100 · 36.86** | **96/100 · 78.10** |

完整对照演示报告与可直接回放的录像列表见 `ai/artifacts/endless-showcase/SHOWCASE.md`：

```bash
python3 ai/runner.py --view ai/artifacts/endless-showcase/replays/83007-candidate_a.replay.json
python3 ai/runner.py --view ai/artifacts/endless-showcase/replays/83007-endless_repaired.replay.json
python3 ai/runner.py --view ai/artifacts/endless-showcase/replays/83004-endless_repaired.replay.json
```

## 金币与道具权衡

在无尽稳健模型基础上引入金币与五类道具权衡（P0–P5）：

1. **P0 封道观察修复（`base_v2`）**：定位 `87000..87099` 中 `75.4%`（`43/57`）的封道撞车来自 `observeLiveWorld` 对横向扫地机与带斜坡集装箱的误报。仅更新 Java 观察编码后，`endless_repaired`（`base_v2` 权重相同）在 `89500..89599` 从 `diagnosis-87000` 的 `281.00 m` 提升至 `377.05 m`（封道由 `57/100` 降至 `27/100`）。
2. **P1–P2 57 维道具观察与贪心规则基线**：在 `ENDLESS + pickupObs` 接入 32 维归一化观察（金币距离/计数/高位标记、道具距离/类型、磁铁/冲刺/双倍剩余时间、`baseSpeed`、胶囊数），`obs_version=2` 保持旧模型与固定赛道零回归（`83000..83099` 开关前后字节级一致）；`rule_greedy` 按「金币 + 道具权重（冲刺/磁铁 8 > 胶囊 5 > 跑步机 3 > 随机 2）」选安全车道。
3. **P3 权重手术与 α 扫描（`85000..85049` 验证集）**：从 `base_v2` 无损扩展至 57→128→128→5（第 0 步与 `base_v2` Q 值/动作完全一致），比较 `α ∈ {0, 0.02, 0.05, 0.10}`（动作成本 `0.24, 0.08, 0.24`）。全部候选通过硬约束（`>= 278.88 m`、`APM <= 114.67`、四项固定回归），`alpha_0.05` 以 `458.40 m`、`41.08` 金币/局（`8.96/100m`）、四项回归全 `100/100` 胜出（Pareto 图见 `ai/artifacts/coin-tradeoff/pareto.png`）。
4. **P4 自动胶囊复活与道具诊断**：Java 新增 `autoCapsuleRevive`（单局最多 1 次复活、扣 `1.0` 奖励），并用道具绕路率、冲刺期/后 1 秒碰撞率、磁铁期换道率与持胶囊风险诊断选型。续训检查点 `p4_revive`（第 `220,000` 步）在 `mixed_30` 固定回归滑落至 `97/100`（未通过硬约束），因此保留 `alpha_0.05` 为最终权衡模型（`ai/artifacts/coin-tradeoff/alpha_0.05/model.pt`）。

### P5 独立新种子最终验收（`86000..86099`，MEDIUM，120 秒，开启胶囊复活）

因 P0 仅修改 Java 实况观察，`endless_repaired` 与 `base_v2` 使用同一组权重，在当前 Java 构建下结果一致。

| 策略 | 平均距离 (m) | 中位距离 (m) | 首次死亡 (m) | 30s 存活 | 800m 到达 | 金币/局 | 金币/100m | Score | 道具 (磁铁/冲刺/跑/胶/随) | 贪心致死 | 复活 | 碰撞 (J/S/L/C) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- |
| rule | 306.01 | 240.84 | 304.05 | 4/100 | 4/100 | 30.01 | 9.81 | 767.36 | 0.02/0.02/0.02/0.01/0.00 | 1 | 1 | 34/20/44/2 |
| rule_greedy | 441.68 | 389.74 | 421.28 | 16/100 | 11/100 | 56.40 | 12.77 | 1375.46 | 0.11/0.13/0.09/0.05/0.08 | 8 | 5 | 24/7/58/11 |
| endless_repaired | 363.06 | 253.62 | 354.99 | 11/100 | 9/100 | 22.33 | 6.15 | 790.29 | 0.04/0.02/0.04/0.02/0.01 | 4 | 2 | 40/26/24/10 |
| base_v2 | 363.06 | 253.62 | 354.99 | 11/100 | 9/100 | 22.33 | 6.15 | 790.29 | 0.04/0.02/0.04/0.02/0.01 | 4 | 2 | 40/26/24/10 |
| **coin_tradeoff** | **445.45** | **384.67** | **435.86** | **14/100** | **11/100** | **36.00** | **8.08** | **1095.45** | 0.05/0.10/0.10/0.03/0.03 | 6 | 2 | 26/31/34/9 |

复现评估、生成四类场景配对回放及查看典型回放（完整报告见 `ai/artifacts/coin-tradeoff/SHOWCASE.md`）：

```bash
python3 ai/evaluate_endless.py \
  --output ai/artifacts/coin-tradeoff/test-86000 \
  --seed-start 86000 --episodes 100 --duration-seconds 120 --difficulty MEDIUM \
  --skip-current --skip-candidate-a --include-greedy-rule --auto-capsule-revive \
  --extra-model endless_repaired=ai/artifacts/endless-repair/model.pt \
  --extra-model base_v2=ai/artifacts/lane-block-repair/model.pt \
  --extra-model coin_tradeoff=ai/artifacts/coin-tradeoff/alpha_0.05/model.pt
python3 ai/build_coin_tradeoff_showcase.py
python3 ai/runner.py --view ai/artifacts/coin-tradeoff/replays/86063-coin_tradeoff.replay.json
python3 ai/runner.py --view ai/artifacts/coin-tradeoff/replays/86089-coin_tradeoff.replay.json
python3 ai/runner.py --view ai/artifacts/coin-tradeoff/replays/86091-coin_tradeoff.replay.json
python3 ai/runner.py --view ai/artifacts/coin-tradeoff/replays/86057-coin_tradeoff.replay.json
```

## 无尽长距突破：V3 观察、步长加密与 Dueling N-step DQfD（P1–P4）

在 V2 基座（`coin_tradeoff` 均值 `445–492 m`）的逐帧失败诊断基础上，完成以下四步联合升级：

1. **斜坡/集装箱 1 米幽灵墙修复**：修复 `TrainingRun.observeLiveWorld` 在斜坡顶端 `[containerFront - 1.0, containerFront)` 的误报死区。零重训下 `coin_tradeoff` 在 `86000..86099` 提升至 `496.43 m`，在 `90000..90099` 提升至 `549.06 m`。
2. **`obs_version = 3` 扩展观察与 `ticksPerAction = 3` 决策步长**：
   - 新增每道 Top-2 障碍、障碍尾端距离 `obstacleTailDistances`、角色垂直状态（`velocityY`、`slideRemaining`、`floorY`）、定尺度（15 m）+ TTC 双通道、以玩家为中心的 ego 相对特征及上一动作 `prev_action`（共 122 维）；并加入安全空中动作屏蔽。
   - 决策步长从 `6` tick（10 Hz）加密至 `3` tick（20 Hz），配合 `v3_rule_action` 在 `90000..90099` 将规则上限由 `789.86 m`（6 tick）推高至 `1513.33 m`（3 tick）。
3. **Dueling N-step DDQN + 校准 DQfD 预训练（`ai/train_endless_v3.py`）**：
   - 修正 20 Hz 折扣视野至 `gamma = 0.995`、`n_step = 6`，先在训练集种子（`81000..81999`、`84000..84999`）采集 15 万步 `v3_rule` 演示做蒙特卡洛回报校准 + 非 `KEEP` 加权大间隔预训练（`step=0` 验证集 `85000..85049` 即达 `1346.66 m`），再执行 150 万步纯 RL 微调（撞车惩罚 `-6.0`、对称轻动作成本 `0.04/0.03/0.03`、`90%` 无尽多速课程）。
   - 选中第 `1,200,000` 步模型 `ai/artifacts/endless-v3/model.pt`（验证均值 **`1848.50 m`**，`30s` 与 `800m` 均 `45/50`）。
4. **11 地图 `ObstacleKit` 标志性障碍对齐与 `ChunkValidator` 加固**：
   - `TrainingRun` 支持 `--use-theme-kits`（每 800 m 按确定性轮换 11 张地图套件，与 `ReplayPlayer` 字节级一致）以及 `SwingingObstacle`（`xAfter` 时间窗投影）、`RollingObstacle`（相对逼近速度 `BASE_SPEED + ROLL_SPEED`）、`VerticalGateObstacle`（`willBlockAfter` 相位检测）；`ChunkValidator.validateEndlessNetClearance` 与 `ChunkGenerationStressTest` 验证全程序化无尽块净空 >= 2.0 m。

### 独立留出测试集验收（120 秒，开启自动胶囊复活）

| 评估条件 | 策略 | 平均距离 (m) | 中位距离 (m) | 30s 存活 | 800m 到达 | 120s 完赛 | 金币/局 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `86000..86099` (MEDIUM) | `coin_tradeoff` (V2) | 496.43 | 424.96 | 21/100 | 15/100 | 0/100 | 42.02 |
| `86000..86099` (MEDIUM) | **`endless_v3`** | **1862.92** | **1741.86** | **80/100** | **80/100** | **9/100** | **226.87** |
| `90000..90099` (MEDIUM) | `v3_rule` (3-tick) | 1513.33 | 1507.03 | 74/100 | 71/100 | 4/100 | 248.68 |
| `90000..90099` (MEDIUM) | **`endless_v3`** | **1836.08** | **1597.43** | **80/100** | **80/100** | **9/100** | **223.44** |
| `91000..91099` (MEDIUM) | `v3_rule` (3-tick) | 1634.46 | 1637.21 | 83/100 | 79/100 | 1/100 | 276.03 |
| `91000..91099` (MEDIUM) | **`endless_v3`** | **1776.91** | **1635.49** | **77/100** | **74/100** | **9/100** | **215.89** |
| `91000..91049` (**HARD** 零样本) | `v3_rule` (3-tick) | 1158.17 | 1131.91 | 33/50 | 33/50 | 0/50 | 186.80 |
| `91000..91049` (**HARD** 零样本) | **`endless_v3`** | **1840.87** | **1730.76** | **40/50** | **40/50** | **2/50** | **238.40** |
| `91000..91099` (11 图轮换 `--use-theme-kits`) | **`endless_v3`** | **1841.00** | **1745.55** | **77/100** | **74/100** | **10/100** | **225.42** |

```bash
python3 ai/train_endless_v3.py --steps 1500000 --force
python3 ai/evaluate_endless.py \
  --output ai/artifacts/endless-v3-kits/zeroshot-91000 \
  --seed-start 91000 --episodes 100 --duration-seconds 120 --difficulty MEDIUM \
  --skip-current --skip-candidate-a --include-v3-rule --auto-capsule-revive --use-theme-kits \
  --extra-model endless_v3=ai/artifacts/endless-v3/model.pt
```

## V3.5 屋顶安全微调与纯 Java 游戏内接入

在 V3 基础上引入物理净空屏蔽 `mask_roof_sidestep`（`floorY > 0.05` 且 `(y - floorY) <= 0.15` 时锁定 `LEFT`/`RIGHT`，消除 94% 的集装箱侧滑撞车）并在 11 地图每 800 m 轮换（`--use-theme-kits`）下完成 75 万步稳态微调（`step=300,000` 选中 `ai/artifacts/endless-v3.5/model.pt`）：

- 全新留出集 `92000..92099`（MEDIUM, 120s, 11 图轮换）：均值 **`2314.85 m`**（中位 `2196.11 m`），30s 存活 **`91/100`**，800m 到达 **`91/100`**，120s 完赛 **`16/100`**，集装箱撞击 **`0/100`**（对比 V3 `1747.04 m`、`v3_rule` `1441.43 m`）。
- 跨难度 `HARD` 零样本（`92000..92049`, 50 局）：均值 **`1724.42 m`**，30s / 800m 均为 **`39/50 (78%)`**，集装箱撞击 **`0/50`**。
- 使用 `ai/export_java_weights.py` 将模型导出为纯 Java 大端 float32 权重 `src/main/resources/assets/ai/endless_v3_dueling.bin`（~642 KB），由 `com.ycom.ai`（`DuelingQNet` + `EndlessV3Observer` + `AiActionInput` + `AiGhostSimulator`）在游戏主菜单直接驱动 **「AI 观战」** 与 **「挑战 AI 影子」**（`DuelingQNetTest` 验证前向输出与 PyTorch 误差 `< 1e-5`）。

```bash
python3 ai/export_java_weights.py
./mvnw -o -Dtest=DuelingQNetTest,EndlessV3ObserverTest,AiGhostSimulatorTest test
```

## 训练接口

`dqn.py` 与基线共用 `runner.py` 的 `Runner.reset(seed)` 和 `Runner.step(action)`。每个 `Runner` 拥有自己的 Java 进程，同一进程顺序运行不同回合。

- 默认的 `LANE_BLOCKS` 是 30 秒静态路障赛道。用 `reset(seed, "SINGLE_GATE")` 可以运行 3 秒的中央路障验收场景。
- 观察包括实际横坐标 `x`、目标车道 `lane`、当前前进速度 `speed`，以及按左、中、右排列的 `obstacleDistances`。速度单位为米每秒，距离单位为米，最远观察范围为 60 米。
- 所有模式支持 `0` 保持、`1` 左移、`2` 右移。一次决策最多推进 6 个物理步，指令在第一个物理步触发。撞车是 `terminated`，跑满时限是 `truncated`。
- 奖励等于本次决策前进距离除以 10，撞车再减 1。回合结束后，`Runner.replay()` 可导出同一个种子下按物理步记录的动作。

固定赛道验收和回放一致性测试可用 `./mvnw -Dtest=TrainingRunTest test` 运行。
DQN 的训练目标和模型加载可用 `python3 -m unittest discover -s ai` 验证。
