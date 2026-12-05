"""Curate paired Endless showcase replays from independent holdout runs and verify bit-exact playback."""

import argparse
import csv
import json
from collections import defaultdict
from pathlib import Path

from dqn import load_policy
from evaluate_endless import CANDIDATE_A_MODEL, CURRENT_MODEL
from runner import ROOT, Runner, java_command, mixed_rule_action, run_episode


DEFAULT_TEST_DIR = ROOT / "ai" / "artifacts" / "endless-repair" / "test-endless-83000"
DEFAULT_REPAIRED_MODEL = ROOT / "ai" / "artifacts" / "endless-repair" / "model.pt"
DEFAULT_SHOWCASE_DIR = ROOT / "ai" / "artifacts" / "endless-showcase"


def read_csv(path: Path) -> list[dict]:
    with path.open(newline="", encoding="utf-8") as file:
        return list(csv.DictReader(file))


def select_showcase_seeds(episodes_rows: list[dict]) -> tuple[dict, dict]:
    by_seed: dict[int, dict[str, dict]] = defaultdict(dict)
    for row in episodes_rows:
        by_seed[int(row["seed"])][row["policy"]] = row

    jump_contrast = []
    for seed, policies in by_seed.items():
        if not {"rule", "current_final", "candidate_a", "endless_repaired"} <= policies.keys():
            continue
        cur = policies["current_final"]
        cand = policies["candidate_a"]
        rep = policies["endless_repaired"]
        if (
            cur["collision_type"] == "JUMP"
            and cand["collision_type"] == "JUMP"
            and float(cur["distance_m"]) < 150.0
            and float(cand["distance_m"]) < 150.0
        ):
            margin = float(rep["distance_m"]) - max(float(cur["distance_m"]), float(cand["distance_m"]))
            jump_contrast.append((margin, seed, policies))
    if not jump_contrast:
        raise RuntimeError("No jump-fix contrast seed found in holdout episodes.")
    _, contrast_seed, contrast_rows = max(jump_contrast, key=lambda item: (item[0], -item[1]))

    longest = max(
        by_seed.items(),
        key=lambda item: (float(item[1]["endless_repaired"]["distance_m"]), -item[0]),
    )
    long_seed, long_rows = longest
    return (
        {"seed": contrast_seed, "rows": contrast_rows},
        {"seed": long_seed, "rows": long_rows},
    )


def export_replays(replays_dir: Path, seeds_to_export: dict[int, list[str]],
                   policies: dict) -> list[dict]:
    replays_dir.mkdir(parents=True, exist_ok=True)
    exported = []
    with Runner(java_command()) as runner:
        for seed, policy_names in sorted(seeds_to_export.items()):
            for name in policy_names:
                result = run_episode(
                    runner, seed, policies[name], course="ENDLESS",
                    duration_seconds=120, five_actions=True, difficulty="MEDIUM",
                )
                replay_json = runner.replay()
                header = json.loads(replay_json)
                if (
                    int(header["durationTicks"]) != int(result["physicsTicks"])
                    or int(header["finalDistance"]) != int(result["distanceMeters"])
                ):
                    raise AssertionError(f"Replay mismatch for seed={seed} policy={name}")
                path = replays_dir / f"{seed}-{name}.replay.json"
                path.write_text(replay_json + "\n", encoding="utf-8")
                exported.append({
                    "seed": seed,
                    "policy": name,
                    "path": path,
                    "ticks": int(header["durationTicks"]),
                    "distance_m": round(float(result["distanceMeters"]), 2),
                    "score": int(header["finalScore"]),
                    "collision_type": result.get("collisionType") or "timeout",
                })
    return exported


def format_markdown(baseline_summary: list[dict], holdout_summary: list[dict],
                    fixed_summary: list[dict], contrast: dict, longest: dict,
                    exported: list[dict]) -> str:
    def row_by(rows, policy):
        return next(r for r in rows if r["policy"] == policy)

    lines = [
        "# 无尽模式 AI 诊断与单因素修复演示",
        "",
        "## 1. 真实无尽基线与根因定位（种子 `80000..80099`，MEDIUM，120 秒）",
        "",
        "| 策略 | 平均距离 (m) | 中位距离 (m) | 30 秒存活 | 800 米到达 | 碰撞分布 (J / S / L / C) |",
        "| --- | ---: | ---: | ---: | ---: | --- |",
    ]
    for policy in ("rule", "current_final", "candidate_a"):
        r = row_by(baseline_summary, policy)
        lines.append(
            f"| {policy} | {float(r['mean_distance_m']):.2f} | {float(r['median_distance_m']):.2f} | "
            f"{r['survived_30s']}/{r['episodes']} | {r['reached_800m']}/{r['episodes']} | "
            f"{r['collision_jump']} / {r['collision_slide']} / {r['collision_change_lane']} / {r['collision_container']} |"
        )

    lines.extend([
        "",
        "- **结论**：候选 A 在固定 `MIXED_ACTIONS` 的高速收益未迁移到真实无尽；`current_final` 与 `candidate_a` 均在 ~100 米前撞低障碍（`JUMP` 占 64/100 与 73/100）。",
        "- **轨迹归因**：`no_jump_command` 占 `49/64`（`current_final`）与 `55/73`（`candidate_a`）。反事实探测显示将失败样本的另两道补齐为 `MIXED_ACTIONS` 风格的对称三道低障碍后，`49/49`（`current_final`）与 `34/55`（`candidate_a`）立即改选跳跃 —— 原因在于固定混合赛道只有三道全齐障碍，从未训练过真实无尽里的单道非对称跳跃障碍。",
        "",
        "## 2. 单因素修复与验证选型",
        "",
        "- 从候选 A（`ai/artifacts/robustness-repair/A/model.pt`）出发，保持网络结构、25 维观察编码、边界屏蔽与动作成本 `(0.24, 0.08, 0.24)` 完全不变，仅将训练课程调整为 `55% ENDLESS (81000..81999) + 30% MIXED_ACTIONS + 15% LANE_BLOCKS`，训练 60 万步。",
        "- 验证选型选中第 `460,000` 步：`endless_val` (`82000..82049`) 均值提升至 `294.37 m`，固定回归验证 `mixed_30 = 49/50`（动作 `43.00 < 55.87`）、`mixed_120 = 50/50`、`lane_blocks = 50/50`。",
        "",
        "## 3. 独立新种子验收结果",
        "",
        "### 真实无尽独立验收（新种子 `83000..83099`，MEDIUM，120 秒）",
        "",
        "| 策略 | 平均距离 (m) | 中位距离 (m) | 最远距离 (m) | 30 秒存活 | 800 米到达 | 碰撞分布 (J / S / L / C) |",
        "| --- | ---: | ---: | ---: | ---: | ---: | --- |",
    ])
    for policy in ("rule", "current_final", "candidate_a", "endless_repaired"):
        r = row_by(holdout_summary, policy)
        lines.append(
            f"| {policy} | {float(r['mean_distance_m']):.2f} | {float(r['median_distance_m']):.2f} | "
            f"{float(r['max_distance_m']):.2f} | {r['survived_30s']}/{r['episodes']} | "
            f"{r['reached_800m']}/{r['episodes']} | "
            f"{r['collision_jump']} / {r['collision_slide']} / {r['collision_change_lane']} / {r['collision_container']} |"
        )

    lines.extend([
        "",
        "### 固定赛道回归验收（`75000..78099`）",
        "",
        "| 赛道 | 规则 | 原最终 DQN | 候选 A | 修复版 (`endless_repaired`) |",
        "| --- | ---: | ---: | ---: | ---: |",
    ])
    for cond in ("mixed_30", "mixed_120", "lane_blocks", "lane_weave"):
        subset = [r for r in fixed_summary if r["condition"] == cond]
        cells = []
        for p in ("rule", "current_final", "candidate_a", "endless_repaired"):
            r = row_by(subset, p)
            cells.append(f"{r['completed']}/{r['episodes']} · {float(r['mean_total_actions']):.2f}")
        lines.append(f"| {cond} | {' | '.join(cells)} |")

    c_seed = contrast["seed"]
    l_seed = longest["seed"]
    lines.extend([
        "",
        "## 4. 典型对照回放演示",
        "",
        f"### 对照组 1：跳跃修复配对回放（种子 `{c_seed}`）",
        f"- `current_final`: {float(contrast['rows']['current_final']['distance_m']):.2f} m（碰撞：{contrast['rows']['current_final']['collision_type']}）",
        f"- `candidate_a`: {float(contrast['rows']['candidate_a']['distance_m']):.2f} m（碰撞：{contrast['rows']['candidate_a']['collision_type']}）",
        f"- `rule`: {float(contrast['rows']['rule']['distance_m']):.2f} m（碰撞：{contrast['rows']['rule']['collision_type']}）",
        f"- `endless_repaired`: **{float(contrast['rows']['endless_repaired']['distance_m']):.2f} m**（碰撞：{contrast['rows']['endless_repaired']['collision_type']}）",
        "",
        f"### 对照组 2：长距离生态切换演示（种子 `{l_seed}`，突破 800 米触发区域换图）",
        f"- `rule`: {float(longest['rows']['rule']['distance_m']):.2f} m（碰撞：{longest['rows']['rule']['collision_type']}）",
        f"- `endless_repaired`: **{float(longest['rows']['endless_repaired']['distance_m']):.2f} m**（碰撞：{longest['rows']['endless_repaired']['collision_type']}）",
        "",
        "```bash",
    ])
    for item in exported:
        rel = item["path"].relative_to(ROOT)
        lines.append(
            f"python3 ai/runner.py --view {rel}  # {item['policy']} {item['distance_m']:.2f}m ({item['collision_type']})"
        )
    lines.append("```")
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--test-dir", type=Path, default=DEFAULT_TEST_DIR)
    parser.add_argument("--repaired-model", type=Path, default=DEFAULT_REPAIRED_MODEL)
    parser.add_argument("--showcase-dir", type=Path, default=DEFAULT_SHOWCASE_DIR)
    args = parser.parse_args()

    episodes = read_csv(args.test_dir / "episodes.csv")
    contrast, longest = select_showcase_seeds(episodes)

    seeds_to_export: dict[int, list[str]] = {}
    seeds_to_export[contrast["seed"]] = ["rule", "current_final", "candidate_a", "endless_repaired"]
    if longest["seed"] == contrast["seed"]:
        pass
    else:
        seeds_to_export[longest["seed"]] = ["rule", "endless_repaired"]

    policies = {
        "rule": mixed_rule_action,
        "current_final": load_policy(CURRENT_MODEL),
        "candidate_a": load_policy(CANDIDATE_A_MODEL),
        "endless_repaired": load_policy(args.repaired_model),
    }
    exported = export_replays(args.showcase_dir / "replays", seeds_to_export, policies)

    baseline_summary = read_csv(ROOT / "ai" / "artifacts" / "endless-baseline" / "summary.csv")
    holdout_summary = read_csv(args.test_dir / "summary.csv")
    fixed_summary = read_csv(args.repaired_model.parent / "test-fixed" / "summary.csv")

    markdown = format_markdown(baseline_summary, holdout_summary, fixed_summary, contrast, longest, exported)
    (args.showcase_dir / "SHOWCASE.md").write_text(markdown, encoding="utf-8")
    print(f"Wrote showcase to {args.showcase_dir}", flush=True)


if __name__ == "__main__":
    main()
