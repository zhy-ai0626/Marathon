"""Curate paired coin-tradeoff showcase replays from independent holdout runs and verify bit-exact playback."""

import argparse
import csv
import json
import subprocess
from collections import defaultdict
from pathlib import Path

from dqn import load_policy
from runner import ROOT, Runner, greedy_rule_action, java_command, mixed_rule_action, run_episode


DEFAULT_TEST_DIR = ROOT / "ai" / "artifacts" / "coin-tradeoff" / "test-86000"
DEFAULT_P3_SELECTION = ROOT / "ai" / "artifacts" / "coin-tradeoff" / "selection.json"
DEFAULT_P4_DIR = ROOT / "ai" / "artifacts" / "item-revive"
DEFAULT_P0_SELECTION = ROOT / "ai" / "artifacts" / "lane-block-repair" / "selection.json"
DEFAULT_SHOWCASE_DIR = ROOT / "ai" / "artifacts" / "coin-tradeoff"
DEFAULT_BASE_V2_MODEL = ROOT / "ai" / "artifacts" / "lane-block-repair" / "model.pt"
DEFAULT_ENDLESS_REPAIRED_MODEL = ROOT / "ai" / "artifacts" / "endless-repair" / "model.pt"
DEFAULT_TRADEOFF_MODEL = ROOT / "ai" / "artifacts" / "coin-tradeoff" / "alpha_0.05" / "model.pt"


def read_csv(path: Path) -> list[dict]:
    with path.open(newline="", encoding="utf-8") as file:
        return list(csv.DictReader(file))


def group_episodes_by_seed(episodes_rows: list[dict]) -> dict[int, dict[str, dict]]:
    by_seed: dict[int, dict[str, dict]] = defaultdict(dict)
    for row in episodes_rows:
        by_seed[int(row["seed"])][row["policy"]] = row
    return dict(by_seed)


def find_trap_avoid_events(steps: list[dict]) -> list[dict]:
    """Identify steps where coin_tradeoff leaves or avoids a coin line backed by a blocking obstacle."""
    events: list[dict] = []
    for step in steps:
        obs = step["observation"]
        nxt = step["next_observation"]
        pickups = obs.get("pickups") or {}
        coin_counts = pickups.get("coinCounts30m", [0, 0, 0])
        coin_dists = pickups.get("coinDistances", [60.0, 60.0, 60.0])
        obs_dists = obs["obstacleDistances"]
        obs_types = obs["obstacleTypes"]
        cur_idx = int(obs["lane"]) + 1
        nxt_idx = int(nxt["lane"]) + 1
        for lane_idx in range(3):
            c_cnt = float(coin_counts[lane_idx])
            c_dist = float(coin_dists[lane_idx])
            o_dist = float(obs_dists[lane_idx])
            o_type = obs_types[lane_idx]
            if (
                c_cnt >= 2
                and c_dist <= 28.0
                and 0.0 < o_dist <= 32.0
                and o_type in ("LANE_BLOCK", "CONTAINER")
                and o_dist >= c_dist - 6.0
            ):
                if cur_idx == lane_idx and nxt_idx != lane_idx and int(step["action"]) in (1, 2):
                    events.append({
                        "kind": "leave",
                        "tick": int(step["tick"]),
                        "trap_lane": lane_idx - 1,
                        "coin_count": int(c_cnt),
                        "coin_dist_m": round(c_dist, 1),
                        "obstacle_type": o_type,
                        "obstacle_dist_m": round(o_dist, 1),
                        "from_lane": int(obs["lane"]),
                        "to_lane": int(nxt["lane"]),
                    })
                elif (
                    cur_idx != lane_idx
                    and nxt_idx != lane_idx
                    and float(obs_dists[cur_idx]) > 25.0
                    and o_dist <= 22.0
                    and c_dist <= 18.0
                ):
                    events.append({
                        "kind": "skip",
                        "tick": int(step["tick"]),
                        "trap_lane": lane_idx - 1,
                        "coin_count": int(c_cnt),
                        "coin_dist_m": round(c_dist, 1),
                        "obstacle_type": o_type,
                        "obstacle_dist_m": round(o_dist, 1),
                        "from_lane": int(obs["lane"]),
                        "to_lane": int(nxt["lane"]),
                    })
    return events


def find_boost_smash_events(steps: list[dict]) -> list[dict]:
    """Identify steps where boost is active and player smashes straight through a lane obstacle."""
    events: list[dict] = []
    for step in steps:
        obs = step["observation"]
        nxt = step["next_observation"]
        pickups = obs.get("pickups") or {}
        boost_rem = float(pickups.get("boostRemaining", 0.0))
        if boost_rem <= 0.0:
            continue
        cur_idx = int(obs["lane"]) + 1
        nxt_idx = int(nxt["lane"]) + 1
        o_dist = float(obs["obstacleDistances"][cur_idx])
        o_type = obs["obstacleTypes"][cur_idx]
        nxt_o_dist = float(nxt["obstacleDistances"][cur_idx])
        grounded = float(obs["y"]) <= 0.05 and not bool(obs["sliding"])
        fatal_if_unboosted = o_type == "LANE_BLOCK" or grounded
        if (
            cur_idx == nxt_idx
            and int(step["action"]) == 0
            and 0.0 < o_dist <= 10.0
            and o_type != "NONE"
            and fatal_if_unboosted
            and nxt_o_dist > o_dist + 2.0
        ):
            events.append({
                "tick": int(step["tick"]),
                "boost_remaining_s": round(boost_rem, 2),
                "obstacle_type": o_type,
                "obstacle_dist_m": round(o_dist, 1),
                "next_obstacle_dist_m": round(nxt_o_dist, 1),
                "grounded": grounded,
                "y": round(float(obs["y"]), 2),
                "coins": int(step.get("coins", 0)),
            })
    return events


def select_capsule_revive_seeds(
    episodes_rows: list[dict],
    val_episodes_rows: list[dict] | None = None,
    limit: int = 2,
    excluded_seeds: set[int] | None = None,
) -> list[dict]:
    """Select paired capsule-revive showcase seeds (preferring coin_tradeoff in holdout 86000..86099)."""
    excluded = excluded_seeds or set()
    selected: list[dict] = []

    def gather(rows: list[dict], source_label: str, target_policy: str, contrast_policy: str):
        by_seed = group_episodes_by_seed(rows)
        ranked = []
        for seed, pols in by_seed.items():
            if seed in excluded or any(item["seed"] == seed for item in selected):
                continue
            row = pols.get(target_policy)
            contrast = pols.get(contrast_policy)
            if row is None or contrast is None:
                continue
            revives = int(row.get("revives", 0))
            dist = float(row["distance_m"])
            first_death = float(row.get("first_death_distance_m", dist))
            post_gain = dist - first_death
            if revives >= 1 and post_gain > 5.0:
                ranked.append((post_gain, dist, -seed, seed, row, contrast))
        ranked.sort(reverse=True)
        for post_gain, dist, _, seed, row, contrast in ranked:
            if len(selected) >= limit:
                break
            selected.append({
                "seed": seed,
                "source": source_label,
                "focus_policy": target_policy,
                "contrast_policy": contrast_policy,
                "first_death_m": round(float(row.get("first_death_distance_m", dist)), 2),
                "final_distance_m": round(dist, 2),
                "post_revive_gain_m": round(post_gain, 2),
                "focus_coins": int(row["coins"]),
                "contrast_distance_m": round(float(contrast["distance_m"]), 2),
                "contrast_coins": int(contrast["coins"]),
                "contrast_collision": contrast.get("collision_type") or "timeout",
            })

    gather(episodes_rows, "holdout-86000", "coin_tradeoff", "base_v2")
    if len(selected) < limit and val_episodes_rows:
        gather(val_episodes_rows, "val-85000", "p3_selected", "base_v2")
    if len(selected) < limit:
        gather(episodes_rows, "holdout-86000", "rule_greedy", "base_v2")
    return selected[:limit]


def select_coin_sweep_seeds(
    episodes_rows: list[dict],
    limit: int = 2,
    excluded_seeds: set[int] | None = None,
) -> list[dict]:
    """Select holdout seeds where base_v2 ignores coin lines while coin_tradeoff sweeps them."""
    excluded = excluded_seeds or set()
    by_seed = group_episodes_by_seed(episodes_rows)
    ranked = []
    for seed, pols in by_seed.items():
        if seed in excluded:
            continue
        ct = pols.get("coin_tradeoff")
        bv = pols.get("base_v2")
        if ct is None or bv is None:
            continue
        coin_gain = int(ct["coins"]) - int(bv["coins"])
        ct_density = float(ct["coins_per_100m"])
        bv_density = float(bv["coins_per_100m"])
        ct_dist = float(ct["distance_m"])
        bv_dist = float(bv["distance_m"])
        if coin_gain >= 20 and ct_density > bv_density and ct_dist >= bv_dist:
            ranked.append((coin_gain, ct_density - bv_density, ct_dist - bv_dist, -seed, seed, ct, bv))
    ranked.sort(reverse=True)
    return [
        {
            "seed": seed,
            "source": "holdout-86000",
            "focus_policy": "coin_tradeoff",
            "contrast_policy": "base_v2",
            "coin_gain": coin_gain,
            "focus_distance_m": round(float(ct["distance_m"]), 2),
            "focus_coins": int(ct["coins"]),
            "focus_coins_per_100m": round(float(ct["coins_per_100m"]), 2),
            "contrast_distance_m": round(float(bv["distance_m"]), 2),
            "contrast_coins": int(bv["coins"]),
            "contrast_coins_per_100m": round(float(bv["coins_per_100m"]), 2),
            "contrast_collision": bv.get("collision_type") or "timeout",
        }
        for coin_gain, _, _, _, seed, ct, bv in ranked[:limit]
    ]


def select_boost_smash_seeds(
    episodes_rows: list[dict],
    runner: Runner,
    tradeoff_policy,
    limit: int = 2,
    excluded_seeds: set[int] | None = None,
) -> list[dict]:
    """Trace EnergyDrink episodes to pick seeds where coin_tradeoff smashes obstacles during boost."""
    excluded = excluded_seeds or set()
    by_seed = group_episodes_by_seed(episodes_rows)
    candidates = [
        (seed, pols)
        for seed, pols in sorted(by_seed.items())
        if seed not in excluded
        and "coin_tradeoff" in pols
        and "base_v2" in pols
        and int(pols["coin_tradeoff"].get("pickups_energy_drink", 0)) >= 1
    ]
    ranked = []
    for seed, pols in candidates:
        steps: list[dict] = []
        result = run_episode(
            runner, seed, tradeoff_policy, course="ENDLESS", duration_seconds=120,
            five_actions=True, difficulty="MEDIUM", pickup_obs=True,
            auto_capsule_revive=True, decision_trace=steps.append,
        )
        smashes = find_boost_smash_events(steps)
        if not smashes:
            continue
        grounded_lane_block = sum(
            1 for ev in smashes if ev["grounded"] and ev["obstacle_type"] == "LANE_BLOCK"
        )
        grounded_any = sum(1 for ev in smashes if ev["grounded"])
        dist = float(result["distanceMeters"])
        ranked.append((grounded_lane_block, grounded_any, len(smashes), dist, -seed, seed, pols, smashes))
    ranked.sort(reverse=True)
    return [
        {
            "seed": seed,
            "source": "holdout-86000",
            "focus_policy": "coin_tradeoff",
            "contrast_policy": "base_v2",
            "smash_count": len(smashes),
            "primary_smash": next(
                (ev for ev in smashes if ev["grounded"] and ev["obstacle_type"] == "LANE_BLOCK"),
                next((ev for ev in smashes if ev["grounded"]), smashes[0]),
            ),
            "focus_distance_m": round(float(pols["coin_tradeoff"]["distance_m"]), 2),
            "focus_coins": int(pols["coin_tradeoff"]["coins"]),
            "contrast_distance_m": round(float(pols["base_v2"]["distance_m"]), 2),
            "contrast_coins": int(pols["base_v2"]["coins"]),
            "contrast_collision": pols["base_v2"].get("collision_type") or "timeout",
        }
        for _, _, _, _, _, seed, pols, smashes in ranked[:limit]
    ]


def select_trap_avoid_seeds(
    episodes_rows: list[dict],
    runner: Runner,
    tradeoff_policy,
    greedy_policy,
    limit: int = 2,
    excluded_seeds: set[int] | None = None,
) -> list[dict]:
    """Pick seeds where coin_tradeoff abandons coin+blocking traps while rule_greedy suffers greedy death."""
    excluded = excluded_seeds or set()
    by_seed = group_episodes_by_seed(episodes_rows)
    candidates = sorted(
        (
            (seed, pols)
            for seed, pols in by_seed.items()
            if seed not in excluded
            and "coin_tradeoff" in pols
            and "rule_greedy" in pols
            and float(pols["coin_tradeoff"]["distance_m"]) > float(pols["rule_greedy"]["distance_m"])
        ),
        key=lambda item: (
            int(item[1]["rule_greedy"].get("greedy_deaths", 0)),
            float(item[1]["coin_tradeoff"]["distance_m"]) - float(item[1]["rule_greedy"]["distance_m"]),
        ),
        reverse=True,
    )
    ranked = []
    for seed, pols in candidates[:25]:
        ct_steps: list[dict] = []
        run_episode(
            runner, seed, tradeoff_policy, course="ENDLESS", duration_seconds=120,
            five_actions=True, difficulty="MEDIUM", pickup_obs=True,
            auto_capsule_revive=True, decision_trace=ct_steps.append,
        )
        traps = find_trap_avoid_events(ct_steps)
        leave_traps = [ev for ev in traps if ev["kind"] == "leave"]
        if not leave_traps:
            continue
        # Confirm greedy run tick/cause too when present
        rg_steps: list[dict] = []
        rg_res = run_episode(
            runner, seed, greedy_policy, course="ENDLESS", duration_seconds=120,
            five_actions=True, difficulty="MEDIUM", pickup_obs=True,
            auto_capsule_revive=True, decision_trace=rg_steps.append,
        )
        rg_greedy = int(pols["rule_greedy"].get("greedy_deaths", 0))
        margin = float(pols["coin_tradeoff"]["distance_m"]) - float(pols["rule_greedy"]["distance_m"])
        # Prefer events where player was grounded before leaving a visible coin+LANE_BLOCK trap
        proactive = [
            ev for ev in leave_traps
            if ev["obstacle_dist_m"] >= 1.5
        ]
        ranked.append((
            rg_greedy,
            len(proactive),
            len(leave_traps),
            margin,
            -seed,
            seed,
            pols,
            (proactive or leave_traps)[0],
            int(rg_res["physicsTicks"]),
        ))
    ranked.sort(reverse=True)
    return [
        {
            "seed": seed,
            "source": "holdout-86000",
            "focus_policy": "coin_tradeoff",
            "contrast_policy": "rule_greedy",
            "trap_event": trap_ev,
            "focus_distance_m": round(float(pols["coin_tradeoff"]["distance_m"]), 2),
            "focus_coins": int(pols["coin_tradeoff"]["coins"]),
            "contrast_distance_m": round(float(pols["rule_greedy"]["distance_m"]), 2),
            "contrast_coins": int(pols["rule_greedy"]["coins"]),
            "contrast_collision": pols["rule_greedy"].get("collision_type") or "timeout",
            "contrast_greedy_deaths": int(pols["rule_greedy"].get("greedy_deaths", 0)),
            "contrast_ticks": rg_ticks,
        }
        for _, _, _, _, _, seed, pols, trap_ev, rg_ticks in ranked[:limit]
    ]


def export_verified_replays(
    replays_dir: Path,
    exports: dict[int, list[str]],
    policies: dict,
    runner: Runner,
) -> dict[tuple[int, str], dict]:
    """Export paired replays with pickup_obs=True & auto_capsule_revive=True and verify via ReplayPlayer."""
    replays_dir.mkdir(parents=True, exist_ok=True)
    exported: dict[tuple[int, str], dict] = {}
    replay_paths: list[Path] = []
    for seed, policy_names in sorted(exports.items()):
        for name in policy_names:
            result = run_episode(
                runner, seed, policies[name], course="ENDLESS", duration_seconds=120,
                five_actions=True, difficulty="MEDIUM", pickup_obs=True,
                auto_capsule_revive=True,
            )
            replay_json = runner.replay()
            header = json.loads(replay_json)
            if (
                int(header["durationTicks"]) != int(result["physicsTicks"])
                or int(header["finalDistance"]) != int(result["distanceMeters"])
            ):
                raise AssertionError(f"Replay header mismatch for seed={seed} policy={name}")
            path = replays_dir / f"{seed}-{name}.replay.json"
            path.write_text(replay_json + "\n", encoding="utf-8")
            replay_paths.append(path)
            exported[(seed, name)] = {
                "seed": seed,
                "policy": name,
                "path": path,
                "ticks": int(header["durationTicks"]),
                "distance_m": round(float(result["distanceMeters"]), 2),
                "first_death_m": round(float(result.get("firstDeathDistanceMeters", result["distanceMeters"])), 2),
                "score": int(header["finalScore"]),
                "coins": int(result.get("runCoinsEarned", 0)),
                "revives": int(result.get("revives", 0)),
                "collision_type": result.get("collisionType") or "timeout",
            }
    if replay_paths:
        verify_replays_bit_exact(replay_paths)
    return exported


def verify_replays_bit_exact(replay_paths: list[Path]) -> None:
    cmd = java_command("com.ycom.replay.ReplayPlayer") + [str(path) for path in replay_paths]
    subprocess.run(cmd, cwd=ROOT, check=True)


def format_showcase_markdown(
    p0_selection: dict,
    p3_selection: dict,
    p4_selection: dict,
    holdout_summary: list[dict],
    holdout_diagnosis: dict,
    p4_val_diagnosis: dict,
    scenarios: dict[str, list[dict]],
    exported: dict[tuple[int, str], dict],
) -> str:
    def row_by(rows: list[dict], policy: str) -> dict:
        return next(r for r in rows if r["policy"] == policy)

    p0_diag = row_by(p0_selection["diagnosis_87000"], "endless_repaired")
    p0_test = row_by(p0_selection["test_89500"], "base_v2")
    p0_rule = row_by(p0_selection["test_89500"], "rule")

    lines = [
        "# 金币与道具权衡：P0–P5 完整报告与典型场景回放",
        "",
        "## 1. 阶段演进摘要（P0–P4）",
        "",
        "### P0：封道与移动障碍观察修复（形成 `base_v2`）",
        "- **根因诊断（`87000..87099`）**：封道碰撞占 `57/100`，其中 `43/57`（`75.4%`）来自 `observeLiveWorld` 误报——横向扫地机（`28/57`，`unseen_block` 18/18）未按到达时间窗投影横向跨度，带斜坡集装箱（`15/57`）在未到达前沿前被误报为不可通过。",
        f"- **单因素修复**：仅更新 Java `observeLiveWorld`（权重与 `endless_repaired` 一致，`sha256: {p0_selection['base_v2_checkpoint']['sha256'][:12]}...`）；"
        f"`diagnosis-87000` 平均 `{float(p0_diag['mean_distance_m']):.2f} m`（封道 `{p0_diag['collision_change_lane']}/100`）提升至独立新种子 `89500..89599` 的 **{float(p0_test['mean_distance_m']):.2f} m**（`rule = {float(p0_rule['mean_distance_m']):.2f} m`，30s 存活 `{p0_test['survived_30s']}/100`，800m 到达 `{p0_test['reached_800m']}/100`，封道降为 `{p0_test['collision_change_lane']}/100`）。",
        "",
        "### P1–P2：57 维道具观察与金币贪心规则基线",
        "- 在 `ENDLESS + pickupObs` 中新增 32 维归一化观察（3 道金币距离/计数/高位标记、3 道道具距离/类型、磁铁/冲刺/双倍剩余时间、`baseSpeed`、胶囊数），旧接口保持零回归并在 `83000..83099` 复测字节级一致。",
        "- `rule_greedy` 在规则判定安全的车道中按「金币数 + 道具权重（冲刺/磁铁 8 > 胶囊 5 > 跑步机 3 > 随机道具 2）」决策，在 `85000..85049`（关闭自动复活）达到 `457.39 m` / `61.20` 金币/局（对比 `rule = 311.26 m` / `30.80`、`base_v2 = 293.56 m` / `17.30`）。",
        "",
        "### P3：权重手术、α 扫描与 Pareto 选型（`85000..85049` 验证集）",
        "- 由 `base_v2` 做无损权重手术扩展至 57 维输入与 128 隐藏单元（第 0 步与 `base_v2` Q 值和动作误差 `< 1e-6`），奖励 `Δz/10 + α·Δcoins - 1[crash] - 动作成本(0.24, 0.08, 0.24)`，固定 `55% ENDLESS(84000..84999) + 30% MIXED + 15% LANE_BLOCKS` 训练 60 万步。",
        f"- 硬约束门槛：Endless 验证平均距离 ≥ `{p3_selection['distance_floor_m']:.2f} m`（95% × `base_v2`）、APM ≤ `{p3_selection['apm_cap']:.2f}`（1.2 × `base_v2`）、固定四项回归全过线。",
        "",
        "| 策略 / α | Endless 均值 (m) | 中位 (m) | 金币/局 | 金币/100m | 动作/分 | 混合30 | 混合120 | 封道30 | 连续换道 | 结论 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
    ]

    bv_val = p3_selection["base_v2_val"]
    rule_val = p3_selection["rule_val"]
    rg_val = p3_selection["rule_greedy_val"]
    lines.append(
        f"| rule | {rule_val['mean_distance_m']:.2f} | {rule_val['median_distance_m']:.2f} | "
        f"{rule_val['mean_coins']:.2f} | {rule_val['coins_per_100m']:.2f} | {rule_val['actions_per_minute']:.2f} | "
        f"— | — | — | — | 基线 |"
    )
    lines.append(
        f"| rule_greedy | {rg_val['mean_distance_m']:.2f} | {rg_val['median_distance_m']:.2f} | "
        f"{rg_val['mean_coins']:.2f} | {rg_val['coins_per_100m']:.2f} | {rg_val['actions_per_minute']:.2f} | "
        f"— | — | — | — | 贪心基线 |"
    )
    lines.append(
        f"| base_v2 | {bv_val['mean_distance_m']:.2f} | {bv_val['median_distance_m']:.2f} | "
        f"{bv_val['mean_coins']:.2f} | {bv_val['coins_per_100m']:.2f} | {bv_val['actions_per_minute']:.2f} | "
        f"— | — | — | — | 基座 |"
    )
    for key in ("alpha_0", "alpha_0.02", "alpha_0.05", "alpha_0.1"):
        cand = p3_selection["candidates"][key]
        ev = cand["endless_val"]
        fx = cand["fixed_regression"]
        tag = "**达标，选中**" if key == p3_selection["selected"] else ("达标" if cand["constraints"]["hard_pass"] else "未达标")
        lines.append(
            f"| {key} | {ev['mean_distance_m']:.2f} | {ev['median_distance_m']:.2f} | "
            f"{ev['mean_coins']:.2f} | {ev['coins_per_100m']:.2f} | {ev['actions_per_minute']:.2f} | "
            f"{fx['mixed_30']['completed']}/{fx['mixed_30']['episodes']} · {fx['mixed_30']['mean_total_actions']:.2f} | "
            f"{fx['mixed_120']['completed']}/{fx['mixed_120']['episodes']} · {fx['mixed_120']['mean_total_actions']:.2f} | "
            f"{fx['lane_blocks']['completed']}/{fx['lane_blocks']['episodes']} · {fx['lane_blocks']['mean_total_actions']:.2f} | "
            f"{fx['lane_weave']['completed']}/{fx['lane_weave']['episodes']} · {fx['lane_weave']['mean_total_actions']:.2f} | "
            f"{tag} |"
        )

    lines.extend([
        "",
        "- Pareto 图：[`ai/artifacts/coin-tradeoff/pareto.png`](file:///Users/zhanghanyi/IdeaProjects/Marathon_Runner/ai/artifacts/coin-tradeoff/pareto.png)",
        "",
        "### P4：自动胶囊复活验证选型（`85000..85049`，开启 `--auto-capsule-revive`）",
    ])
    p3_p4 = p4_selection["candidates"]["p3_selected"]
    p4_cand = p4_selection["candidates"]["p4_revive"]
    lines.extend([
        f"- `p3_selected`（`alpha_0.05`）：总距离 **{p3_p4['endless_val']['mean_distance_m']:.2f} m**（首次死亡 `{p3_p4['endless_val']['mean_first_death_distance_m']:.2f} m`），"
        f"金币 `{p3_p4['endless_val']['mean_coins']:.2f}`（`{p3_p4['endless_val']['coins_per_100m']:.2f}/100m`），道具绕路率 `48.5%`（`16/33`），固定四项全过（`100/100`），**锁定为最终模型**。",
        f"- `p4_revive`（在复活环境续训 30 万步，取第 `{p4_selection['selected_step']:,}` 步）：总距离 `{p4_cand['endless_val']['mean_distance_m']:.2f} m`（首次死亡 `{p4_cand['endless_val']['mean_first_death_distance_m']:.2f} m`），"
        f"胶囊绕路率升至 `50.0%`（`3/6`），但金币回落至 `{p4_cand['endless_val']['mean_coins']:.2f}` 且固定回归 `mixed_30` 降至 `{p4_cand['fixed_regression']['mixed_30']['completed']}/100`，未通过硬约束而保留 `alpha_0.05`。",
        "",
        "## 2. P5 独立新种子最终验收（`86000..86099`，MEDIUM，120 秒，开启胶囊复活）",
        "",
        "> [!NOTE]",
        "> 因 P0 仅修改 Java 端 `observeLiveWorld` 实况观察（未改模型权重），`endless_repaired` 与 `base_v2` 指向同一权重文件（`sha256: ac6ea88a3cb83aca8c176f20e012123f939a71bc5e23e4d9061554f148a581b4`），在当前 Java 二进制下两行数值一致；P0 的观测修复净收益体现于 `diagnosis-87000`（281.00 m）→ `test-89500`（377.05 m）。",
        "",
        "| 策略 | 平均距离 (m) | 中位距离 (m) | 首次死亡 (m) | 30s 存活 | 800m 到达 | 金币/局 | 金币/100m | Score | 道具 (磁铁/冲刺/跑/胶/随) | 贪心致死 | 复活 | 碰撞 (J/S/L/C) |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- |",
    ])
    for policy in ("rule", "rule_greedy", "endless_repaired", "base_v2", "coin_tradeoff"):
        r = row_by(holdout_summary, policy)
        items = (
            f"{float(r['mean_pickups_magnet']):.2f}/"
            f"{float(r['mean_pickups_energy_drink']):.2f}/"
            f"{float(r['mean_pickups_treadmill']):.2f}/"
            f"{float(r['mean_pickups_revival_capsule']):.2f}/"
            f"{float(r['mean_pickups_random_item']):.2f}"
        )
        col = f"{r['collision_jump']}/{r['collision_slide']}/{r['collision_change_lane']}/{r['collision_container']}"
        label = "**coin_tradeoff**" if policy == "coin_tradeoff" else policy
        lines.append(
            f"| {label} | {float(r['mean_distance_m']):.2f} | {float(r['median_distance_m']):.2f} | "
            f"{float(r['mean_first_death_distance_m']):.2f} | "
            f"{r['survived_30s']}/{r['episodes']} | {r['reached_800m']}/{r['episodes']} | "
            f"{float(r['mean_coins']):.2f} | {float(r['coins_per_100m']):.2f} | {float(r['mean_score']):.2f} | "
            f"{items} | {r['greedy_deaths']} | {r['total_revives']} | {col} |"
        )

    lines.extend([
        "",
        "### P5 道具行为专项诊断（`test-86000/diagnosis.json`）",
        "",
        "| 策略 | 总道具绕路 | 冲刺绕路 | 磁铁绕路 | 胶囊绕路 | 冲刺期/后1s撞车 | 磁铁/非磁铁换道(次/分) | 持胶囊 vs 无胶囊贪心致死 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
    ])
    for policy in ("rule", "rule_greedy", "base_v2", "coin_tradeoff"):
        idg = holdout_diagnosis["policies"][policy]["item_diagnostics"]
        det = idg["item_detour_rate"]
        bst = idg["boost_collision_diagnostics"]
        mag = idg["magnet_lane_change_diagnostics"]
        cap = idg["capsule_risk_diagnostics"]
        lines.append(
            f"| {policy} | "
            f"{det['ALL']['taken']}/{det['ALL']['opportunities']} ({det['ALL']['detour_rate'] * 100:.1f}%) | "
            f"{det['ENERGY_DRINK']['taken']}/{det['ENERGY_DRINK']['opportunities']} ({det['ENERGY_DRINK']['detour_rate'] * 100:.1f}%) | "
            f"{det['MAGNET']['taken']}/{det['MAGNET']['opportunities']} ({det['MAGNET']['detour_rate'] * 100:.1f}%) | "
            f"{det['REVIVAL_CAPSULE']['taken']}/{det['REVIVAL_CAPSULE']['opportunities']} ({det['REVIVAL_CAPSULE']['detour_rate'] * 100:.1f}%) | "
            f"{bst['collisions_during_boost']}/{bst['boost_activations']} · {bst['collisions_within_1s_after_boost']}/{bst['boost_ends']} | "
            f"{mag['magnet_lane_changes_per_min']:.1f} / {mag['non_magnet_lane_changes_per_min']:.1f} | "
            f"{cap['greedy_hits_with_capsule']}/{cap['hits_with_capsule']} vs {cap['greedy_hits_without_capsule']}/{cap['hits_without_capsule']} |"
        )

    lines.extend(["", "## 3. 四类典型场景配对回放（全部经 `ReplayPlayer` 逐帧核对一致）", ""])

    lines.append("### 场景 1：修复版无视金币线，权衡版顺路吃掉")
    for item in scenarios["coin_sweep"]:
        s = item["seed"]
        ct = exported[(s, item["focus_policy"])]
        bv = exported[(s, item["contrast_policy"])]
        lines.append(
            f"- **种子 `{s}`**：`base_v2` `{bv['distance_m']:.2f} m`、仅 `{bv['coins']}` 金币（`{item['contrast_coins_per_100m']:.2f}/100m`，撞车 `{bv['collision_type']}`）；"
            f"`coin_tradeoff` **{ct['distance_m']:.2f} m**、吃到 **`{ct['coins']}` 金币**（`{item['focus_coins_per_100m']:.2f}/100m`，+{item['coin_gain']} 枚，Score `{ct['score']}`）。"
        )

    lines.extend(["", "### 场景 2：权衡版放弃陷阱金币"])
    for item in scenarios["trap_avoid"]:
        s = item["seed"]
        ct = exported[(s, item["focus_policy"])]
        rg = exported[(s, item["contrast_policy"])]
        ev = item["trap_event"]
        lines.append(
            f"- **种子 `{s}`**：`rule_greedy` 跑至 `{rg['distance_m']:.2f} m`（tick `{item['contrast_ticks']}`，贪心致死 `{item['contrast_greedy_deaths']}` 次，死因 `{rg['collision_type']}`）；"
            f"`coin_tradeoff` 于 tick `{ev['tick']}` 在车道 `{ev['trap_lane']}` 面临前方 `{ev['coin_count']}` 枚金币（`{ev['coin_dist_m']} m`）后紧跟 `{ev['obstacle_type']}`（`{ev['obstacle_dist_m']} m`），果断向车道 `{ev['to_lane']}` 变道放弃陷阱金币并最终跑至 **{ct['distance_m']:.2f} m**（`{ct['coins']}` 金币）。"
        )

    lines.extend(["", "### 场景 3：拿冲刺之后撞碎障碍"])
    for item in scenarios["boost_smash"]:
        s = item["seed"]
        ct = exported[(s, item["focus_policy"])]
        bv = exported[(s, item["contrast_policy"])]
        sm = item["primary_smash"]
        lines.append(
            f"- **种子 `{s}`**：`coin_tradeoff` 拾取能量饮料进入冲刺后，在 tick `{sm['tick']}`（剩余冲刺 `{sm['boost_remaining_s']:.2f}s`、`y={sm['y']:.2f}`）保持车道正面撞碎距离 `{sm['obstacle_dist_m']} m` 的 `{sm['obstacle_type']}` 并继续推进至 **{ct['distance_m']:.2f} m**（`{ct['coins']}` 金币）；同种子 `base_v2` 为 `{bv['distance_m']:.2f} m`（`{bv['coins']}` 金币，撞车 `{bv['collision_type']}`）。"
        )

    lines.extend(["", "### 场景 4：胶囊复活后继续跑"])
    for item in scenarios["capsule_revive"]:
        s = item["seed"]
        ct = exported[(s, item["focus_policy"])]
        bv = exported[(s, item["contrast_policy"])]
        lines.append(
            f"- **种子 `{s}`**（来源 `{item['source']}`）：`coin_tradeoff` 首次死亡距离 `{ct['first_death_m']:.2f} m`，消耗复活胶囊继续狂奔 **`+{item['post_revive_gain_m']:.2f} m`** 至 **{ct['distance_m']:.2f} m**（`{ct['coins']}` 金币，Score `{ct['score']}`）；同种子 `base_v2` `{bv['distance_m']:.2f} m`（`{bv['coins']}` 金币，撞车 `{bv['collision_type']}`）。"
        )

    lines.extend(["", "### 可直接打开观战的配对回放命令", "", "```bash"])
    scenario_order = [
        ("场景1-吃金币线", scenarios["coin_sweep"]),
        ("场景2-弃陷阱金币", scenarios["trap_avoid"]),
        ("场景3-冲刺撞碎", scenarios["boost_smash"]),
        ("场景4-胶囊复活", scenarios["capsule_revive"]),
    ]
    for label, items in scenario_order:
        for item in items:
            s = item["seed"]
            for pol in (item["contrast_policy"], item["focus_policy"]):
                rec = exported[(s, pol)]
                rel = rec["path"].relative_to(ROOT)
                lines.append(
                    f"python3 ai/runner.py --view {rel}  # [{label}] seed={s} {pol} {rec['distance_m']:.2f}m coins={rec['coins']} revives={rec['revives']} ({rec['collision_type']})"
                )
    lines.append("```")
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--test-dir", type=Path, default=DEFAULT_TEST_DIR)
    parser.add_argument("--p0-selection", type=Path, default=DEFAULT_P0_SELECTION)
    parser.add_argument("--p3-selection", type=Path, default=DEFAULT_P3_SELECTION)
    parser.add_argument("--p4-dir", type=Path, default=DEFAULT_P4_DIR)
    parser.add_argument("--showcase-dir", type=Path, default=DEFAULT_SHOWCASE_DIR)
    parser.add_argument("--base-v2-model", type=Path, default=DEFAULT_BASE_V2_MODEL)
    parser.add_argument("--endless-repaired-model", type=Path, default=DEFAULT_ENDLESS_REPAIRED_MODEL)
    parser.add_argument("--tradeoff-model", type=Path, default=DEFAULT_TRADEOFF_MODEL)
    args = parser.parse_args()

    holdout_episodes = read_csv(args.test_dir / "episodes.csv")
    holdout_summary = read_csv(args.test_dir / "summary.csv")
    holdout_diagnosis = json.loads((args.test_dir / "diagnosis.json").read_text(encoding="utf-8"))
    p0_selection = json.loads(args.p0_selection.read_text(encoding="utf-8"))
    p3_selection = json.loads(args.p3_selection.read_text(encoding="utf-8"))
    p4_selection = json.loads((args.p4_dir / "selection.json").read_text(encoding="utf-8"))
    p4_val_episodes = read_csv(args.p4_dir / "val-85000" / "episodes.csv")
    p4_val_diagnosis = json.loads((args.p4_dir / "val-85000" / "diagnosis.json").read_text(encoding="utf-8"))

    tradeoff_policy = load_policy(args.tradeoff_model)
    base_v2_policy = load_policy(args.base_v2_model)

    used_seeds: set[int] = set()
    capsule_revive = select_capsule_revive_seeds(
        holdout_episodes, val_episodes_rows=p4_val_episodes, limit=2, excluded_seeds=used_seeds
    )
    used_seeds.update(item["seed"] for item in capsule_revive)

    with Runner(java_command()) as runner:
        boost_smash = select_boost_smash_seeds(
            holdout_episodes, runner, tradeoff_policy, limit=2, excluded_seeds=used_seeds
        )
        used_seeds.update(item["seed"] for item in boost_smash)

        trap_avoid = select_trap_avoid_seeds(
            holdout_episodes, runner, tradeoff_policy, greedy_rule_action, limit=2, excluded_seeds=used_seeds
        )
        used_seeds.update(item["seed"] for item in trap_avoid)

        coin_sweep = select_coin_sweep_seeds(holdout_episodes, limit=2, excluded_seeds=used_seeds)

        scenarios = {
            "coin_sweep": coin_sweep,
            "trap_avoid": trap_avoid,
            "boost_smash": boost_smash,
            "capsule_revive": capsule_revive,
        }
        for key, items in scenarios.items():
            if len(items) < 2:
                raise RuntimeError(f"Expected 2 seeds for scenario {key}, found {len(items)}")

        exports_map: dict[int, list[str]] = {}
        for items in scenarios.values():
            for item in items:
                exports_map[item["seed"]] = [item["contrast_policy"], item["focus_policy"]]

        policies = {
            "rule": mixed_rule_action,
            "rule_greedy": greedy_rule_action,
            "base_v2": base_v2_policy,
            "coin_tradeoff": tradeoff_policy,
            "p3_selected": tradeoff_policy,
        }
        exported = export_verified_replays(args.showcase_dir / "replays", exports_map, policies, runner)

    markdown = format_showcase_markdown(
        p0_selection,
        p3_selection,
        p4_selection,
        holdout_summary,
        holdout_diagnosis,
        p4_val_diagnosis,
        scenarios,
        exported,
    )
    (args.showcase_dir / "SHOWCASE.md").write_text(markdown, encoding="utf-8")
    print(f"Wrote showcase and {len(exported)} verified replays to {args.showcase_dir}", flush=True)


if __name__ == "__main__":
    main()
