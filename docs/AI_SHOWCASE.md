# YCOM Endless AI Showcase (V2 Baseline → V3.5)

This report summarizes the progression of YCOM's headless Endless-Mode AI from the initial V2 trade-off baseline to **Endless V3.5**, deployed directly inside the game client as a **pure-Java, zero-dependency** neural policy (`com.ycom.ai`).

## 1. Architecture & Policy Contract (`ENDLESS_V3` / `endless_v3_5`)

- **Locked PyTorch Checkpoint**: `ai/artifacts/endless-v3.5/model.pt` (step `300,000`, SHA-256 `308540da336bfa8985761a91075e0f09811aaad7ae32b9e64cb7dcf34b191548`)
- **Embedded Java Weight Asset**: [endless_v3_dueling.bin](file:///Users/zhanghanyi/IdeaProjects/Marathon_Runner/src/main/resources/assets/ai/endless_v3_dueling.bin) (`657,465` bytes, SHA-256 `5263997cac46bd1c83b56f1fa028c0965efb7745543fcc4143b7ce81947aa7bb`)
- **Network**: `DuelingQNetwork` (`122 -> 256 (LayerNorm + ReLU) -> 256 (ReLU)` trunk, `Value 128 -> 1`, `Advantage 128 -> 5`)
- **Control Stride**: `ticksPerAction = 3` (`0.05 s`, 20 Hz decision rate at 60 Hz physics)
- **Observation (`obs_version = 3`, 122 dims)**:
  - `18` global player state & `prev_action` (`x`, lane one-hot, `speed`, `baseSpeed`, `y`, `velocityY`, `floorY`, `grounded`, `sliding`, `slideRemaining`, `onElevated`, `prev_action` one-hot)
  - `39` per-lane Top-1 & Top-2 obstacle block (`d1/60`, `d1/15`, `d1/ttc`, `tail/15`, `t1`, `d2/60`, `t2`), plus dynamic projection for `SwingingObstacle`, `RollingObstacle`, `VerticalGateObstacle`, and ramp/container passability
  - `33` ego-centric relative slots (`current`, `left`, `right`)
  - `32` coin/power-up lookahead and active effect timers
- **Action Masks** (`flags = 7`):
  - Track-edge masking (`LEFT` at lane `-1`, `RIGHT` at lane `+1`)
  - Safe airborne masking (`vy > 0.1` or `(y - floorY) > 1.2` masks `JUMP`/`SLIDE`, preserving late-landing input buffering)
  - Physical roof-clearance masking (`floorY > 0.05` and `(y - floorY) <= 0.15` masks `LEFT`/`RIGHT`, preventing off-roof `CONTAINER` collisions without touching gameplay physics)

## 2. Cross-Milestone Endless Benchmark (120 s cap, `--auto-capsule-revive`)

All V3.5 runs below use **`--use-theme-kits`** (full 11-map rotation every 800 m matching live gameplay and `ReplayPlayer`).

| Stage / Policy | Seed Set & Mode | Mean Dist (m) | Median (m) | 30s Surv | 800m Reach | 120s Full | Coins/Ep | Collisions (J/S/L/C) |
|---|---|---:|---:|---:|---:|---:|---:|---|
| P0 V2-Baseline (`coin_tradeoff`) | `86000..86099` (MED) | 445.45 | 384.67 | 14/100 | 11/100 | 0/100 | 36.00 | 26 / 31 / 34 / 9 |
| P1 Ramp Fix (`coin_tradeoff`) | `86000..86099` (MED) | 496.43 | 424.96 | 21/100 | 15/100 | 0/100 | 42.02 | 29 / 28 / 38 / 5 |
| **P3 `endless_v3`** | `86000..86099` (MED) | **1862.92** | **1741.86** | **80/100** | **80/100** | **9/100** | **226.87** | 20 / 20 / 38 / 13 |
| P0 V2-Baseline (`coin_tradeoff`) | `90000..90099` (MED) | 491.64 | 426.61 | 20/100 | 17/100 | 0/100 | 40.21 | 23 / 37 / 24 / 16 |
| P1 Ramp Fix (`coin_tradeoff`) | `90000..90099` (MED) | 549.06 | 446.09 | 21/100 | 20/100 | 0/100 | 46.70 | 27 / 39 / 28 / 6 |
| P2 Ceiling (`v3_rule_t3`) | `90000..90099` (MED) | 1513.33 | 1507.03 | 74/100 | 71/100 | 4/100 | 248.68 | 38 / 5 / 45 / 8 |
| P4 `endless_v3` (11-map) | `90000..90099` (MED) | 1924.40 | 1650.14 | 80/100 | 80/100 | 12/100 | 236.16 | 22 / 30 / 22 / 14 |
| **Track C `endless_v3_5` (11-map)** | `90000..90099` (MED) | **2241.60** | **1958.52** | **93/100** | **93/100** | **15/100** | **272.45** | 32 / 19 / 34 / **0** |
| P4 `endless_v3` (11-map) | `91000..91099` (MED) | 1841.00 | 1745.55 | 77/100 | 74/100 | 10/100 | 225.42 | 24 / 20 / 29 / 17 |
| Zero-Retrain `endless_v3 + roofmask` | `91000..91099` (MED) | 2125.64 | 2088.01 | 84/100 | 81/100 | 14/100 | 259.61 | 29 / 22 / 34 / 1 |
| **Track C `endless_v3_5` (11-map)** | `91000..91099` (MED) | **2128.27** | **1922.35** | **88/100** | **85/100** | **13/100** | **263.94** | 23 / 16 / 48 / **0** |
| Holdout Rule (`v3_rule`, 11-map) | `92000..92099` (MED) | 1441.43 | 1243.62 | 75/100 | 72/100 | 0/100 | 269.47 | 39 / 4 / 47 / 10 |
| P4 `endless_v3` (11-map) | `92000..92099` (MED) | 1747.04 | 1595.08 | 79/100 | 78/100 | 7/100 | 233.55 | 14 / 30 / 25 / 24 |
| **Track C `endless_v3_5` (11-map)** | `92000..92099` (MED) | **2314.85** | **2196.11** | **91/100** | **91/100** | **16/100** | **323.26** | 23 / 19 / 42 / **0** |
| Zero-Shot Rule (`v3_rule`, 11-map) | `92000..92049` (**HARD**) | 1105.33 | 1212.15 | 32/50 | 32/50 | 0/50 | 203.26 | 21 / 1 / 22 / 6 |
| P4 `endless_v3` (Zero-shot, 11-map) | `92000..92049` (**HARD**) | 1418.85 | 1220.44 | 34/50 | 34/50 | 0/50 | 181.82 | 11 / 12 / 16 / 11 |
| **Track C `endless_v3_5` (Zero-shot, 11-map)** | `92000..92049` (**HARD**) | **1724.42** | **1467.33** | **39/50** | **39/50** | **2/50** | **225.70** | 12 / 18 / 18 / **0** |

## 3. Reproducing Training, Evaluation & Java Export

```bash
# 1. Stage 1+2 base V3 training (CPU, 1.5M steps)
python3 ai/train_endless_v3.py --steps 1500000 --force

# 2. V3.5 11-map roof-masked fine-tune (CPU, 750k steps, 150k low-epsilon pre-fill)
python3 ai/train_endless_v3.py \
  --initial-checkpoint ai/artifacts/endless-v3/model.pt \
  --demo-steps 0 --pretrain-epochs 0 \
  --steps 750000 --replay-warmup 150000 \
  --validation-interval 100000 --first-validation-step 200000 \
  --seed 104 --use-theme-kits --mask-roof-sidestep \
  --coin-reward 0.02 --item-bonus-scale 1.0 \
  --lr-start 2e-5 --lr-end 5e-6 --epsilon-start 0.04 --epsilon-end 0.01 \
  --output ai/artifacts/endless-v3.5 --force

# 3. Formal 11-map holdout benchmark (92000..92099)
python3 ai/evaluate_endless.py \
  --output ai/artifacts/endless-v3.5/test-92000 \
  --seed-start 92000 --episodes 100 --duration-seconds 120 --difficulty MEDIUM \
  --skip-current --skip-candidate-a --skip-rule --include-v3-rule \
  --auto-capsule-revive --use-theme-kits \
  --extra-model endless_v3=ai/artifacts/endless-v3/model.pt \
  --extra-model endless_v3_5=ai/artifacts/endless-v3.5/model.pt --force

# 4. Export float32 weights + golden verification vectors for Java
python3 ai/export_java_weights.py
./mvnw -o -Dtest=DuelingQNetTest,EndlessV3ObserverTest,AiGhostSimulatorTest test
```
