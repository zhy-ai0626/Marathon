"""Weight-surgery expansion and alpha sweep for coin-tradeoff Endless DQN (P3)."""

import argparse
import csv
import json
import random
import shutil
import time
from collections import Counter, deque
from pathlib import Path
from statistics import mean

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import torch

from dqn import (
    CHECKPOINT_VERSION,
    COURSE_SEEDS,
    OBS_VERSION_V2,
    load_policy,
    make_network,
    network_shape,
    train,
)
from evaluate_endless import (
    PICKUP_TYPES,
    SURVIVAL_30S_TICKS,
    TARGET_DISTANCE_M,
    TRACE_WINDOW,
    classify_greedy_death,
    evaluate as evaluate_endless_suite,
)
from evaluate_robustness_repair import (
    ARTIFACTS,
    Condition,
    VALIDATION_CONDITIONS,
    evaluate_condition,
    file_record,
    summarize_condition,
    write_csv,
    write_json,
)
from runner import (
    PHYSICS_TICKS_PER_SECOND,
    Runner,
    java_command,
    mixed_rule_action,
    rule_action,
    run_episode,
)


BASE_V2_MODEL = ARTIFACTS / "lane-block-repair" / "model.pt"
DEFAULT_OUTPUT = ARTIFACTS / "coin-tradeoff"
ALPHAS = (0.0, 0.02, 0.05, 0.10)
STEPS = 600_000
SEED = 84
FIRST_VALIDATION_STEP = 360_000
VALIDATION_INTERVAL = 20_000
ENDLESS_SHARE = 0.55
MIXED_SHARE = 0.30
LANE_BLOCKS_SHARE = 0.15
ENDLESS_SPEED_OFFSETS = (0, 0, 30, 60)
MIXED_SPEED_OFFSETS = (0, 15, 30, 45, 60)
ENDLESS_TRAIN_SEEDS = range(84_000, 85_000)
ENDLESS_VAL_SEEDS = range(85_000, 85_050)
ENDLESS_TRAIN_DURATION_SECONDS = 90
ENDLESS_VAL_DURATION_SECONDS = 120
ENDLESS_DIFFICULTY = "MEDIUM"
FULL_COST = (0.24, 0.08, 0.24)
DISTANCE_FLOOR_RATIO = 0.95
ACTION_RATE_CAP_RATIO = 1.20

P3_VALIDATION_FIXED_CONDITIONS = (
    *VALIDATION_CONDITIONS,
    Condition("lane_weave", "LANE_WEAVE", 30, 51_000, 50, 95),
)
P3_HOLDOUT_FIXED_CONDITIONS = (
    Condition("mixed_30", "MIXED_ACTIONS", 30, 75_000, 100, 100),
    Condition("mixed_120", "MIXED_ACTIONS", 120, 76_000, 100, 95),
    Condition("lane_blocks", "LANE_BLOCKS", 30, 77_000, 100, 90),
    Condition("lane_weave", "LANE_WEAVE", 30, 78_000, 100, 95),
)


def candidate_name(alpha: float) -> str:
    return "alpha_0" if alpha == 0.0 else f"alpha_{alpha:g}"


def expand_v1_to_v2(v1_state: dict, seed: int = SEED) -> dict:
    """Expand a 25->96->96->5 checkpoint to 57->128->128->5 with exact step-0 equivalence."""
    torch.manual_seed(seed)
    v2_net = make_network("ENDLESS_PICKUP")
    with torch.no_grad():
        # Layer 0: preserve v1 units [0:96] on obstacle inputs [0:25], zero new pickup weights [25:57].
        v2_net[0].weight[:96, :25].copy_(v1_state["0.weight"])
        v2_net[0].weight[:96, 25:].zero_()
        v2_net[0].bias[:96].copy_(v1_state["0.bias"])
        # Layer 2: preserve v1 units [0:96], zero connections from new layer-0 units [96:128].
        v2_net[2].weight[:96, :96].copy_(v1_state["2.weight"])
        v2_net[2].weight[:96, 96:].zero_()
        v2_net[2].bias[:96].copy_(v1_state["2.bias"])
        # Layer 4: preserve v1 output mapping, zero contributions from new layer-2 units [96:128].
        v2_net[4].weight[:, :96].copy_(v1_state["4.weight"])
        v2_net[4].weight[:, 96:].zero_()
        v2_net[4].bias.copy_(v1_state["4.bias"])
    return v2_net.state_dict()


def create_expanded_anchor(base_v2_path: Path, target_path: Path, seed: int = SEED) -> dict:
    v1_ckpt = torch.load(base_v2_path, map_location="cpu", weights_only=True)
    if tuple(v1_ckpt.get("network_shape", ())) != network_shape("MIXED_ACTIONS"):
        raise ValueError(f"Expected MIXED_ACTIONS base checkpoint, got {v1_ckpt.get('network_shape')}")
    expanded_state = expand_v1_to_v2(v1_ckpt["model_state"], seed=seed)
    target_path.parent.mkdir(parents=True, exist_ok=True)
    torch.save(
        {
            "format_version": CHECKPOINT_VERSION,
            "obs_version": OBS_VERSION_V2,
            "course": "ENDLESS_PICKUP",
            "network_shape": network_shape("ENDLESS_PICKUP"),
            "mask_edge_actions": bool(v1_ckpt.get("mask_edge_actions", True)),
            "model_state": expanded_state,
            "source_base_sha256": file_record(base_v2_path)["sha256"],
        },
        target_path,
    )
    return file_record(target_path)


def training_curriculum(seed: int):
    course_rng = random.Random(seed ^ 0x4300)
    speed_rng = random.Random(seed ^ 0x5EED)
    seed_rng = {
        "ENDLESS": random.Random(seed ^ 0xE1D1),
        "MIXED_ACTIONS": random.Random(seed),
        "LANE_BLOCKS": random.Random(seed ^ 0xB10C),
    }
    starts = Counter()

    def reset(runner):
        roll = course_rng.random()
        if roll < ENDLESS_SHARE:
            course = "ENDLESS"
            offset = speed_rng.choice(ENDLESS_SPEED_OFFSETS)
            ep_seed = seed_rng["ENDLESS"].choice(ENDLESS_TRAIN_SEEDS)
            obs = runner.reset(
                ep_seed, "ENDLESS",
                difficulty=ENDLESS_DIFFICULTY,
                duration_seconds=ENDLESS_TRAIN_DURATION_SECONDS,
                start_speed_seconds=offset,
                pickup_obs=True,
            )["observation"]
        elif roll < ENDLESS_SHARE + MIXED_SHARE:
            course = "MIXED_ACTIONS"
            offset = speed_rng.choice(MIXED_SPEED_OFFSETS)
            ep_seed = seed_rng["MIXED_ACTIONS"].choice(COURSE_SEEDS["MIXED_ACTIONS"][0])
            obs = runner.reset(
                ep_seed, "MIXED_ACTIONS", five_actions=True, start_speed_seconds=offset
            )["observation"]
        else:
            course = "LANE_BLOCKS"
            ep_seed = seed_rng["LANE_BLOCKS"].choice(COURSE_SEEDS["LANE_BLOCKS"][0])
            obs = runner.reset(ep_seed, "LANE_BLOCKS", five_actions=True)["observation"]
        starts[f"{course}@{obs['speed']:.2f}mps"] += 1
        return obs

    return reset, starts


def evaluate_endless_val(runner, policy) -> tuple[list[dict], dict]:
    rows = []
    for seed in ENDLESS_VAL_SEEDS:
        recent = deque(maxlen=TRACE_WINDOW)
        result = run_episode(
            runner, seed, policy, course="ENDLESS",
            duration_seconds=ENDLESS_VAL_DURATION_SECONDS, five_actions=True,
            difficulty=ENDLESS_DIFFICULTY, pickup_obs=True,
            decision_trace=recent.append,
        )
        ticks = int(result["physicsTicks"])
        dist = float(result["distanceMeters"])
        coins = int(result.get("runCoinsEarned", 0))
        pickups_map = result.get("pickups") or {}
        greedy_death, _ = (
            classify_greedy_death(list(recent), ticks, pickups_map)
            if result["terminated"] else (False, None)
        )
        rows.append({
            "seed": seed,
            "completed": int(result["truncated"]),
            "physics_ticks": ticks,
            "distance_m": dist,
            "score": int(result.get("score", 0)),
            "coins": coins,
            "greedy_deaths": int(greedy_death),
            "survived_30s": int(ticks >= SURVIVAL_30S_TICKS),
            "reached_800m": int(dist >= TARGET_DISTANCE_M),
            "total_actions": int(result["total_actions"]),
            "collision_type": result.get("collisionType") or "",
            **{f"pickups_{k.lower()}": int(pickups_map.get(k, 0)) for k in PICKUP_TYPES},
        })
    episodes = len(rows)
    total_dist = sum(r["distance_m"] for r in rows)
    total_coins = sum(r["coins"] for r in rows)
    total_actions = sum(r["total_actions"] for r in rows)
    total_minutes = sum(r["physics_ticks"] for r in rows) / (60 * PHYSICS_TICKS_PER_SECOND)
    summary = {
        "condition": "endless_val",
        "course": "ENDLESS",
        "duration_seconds": ENDLESS_VAL_DURATION_SECONDS,
        "seed_start": ENDLESS_VAL_SEEDS.start,
        "seed_end": ENDLESS_VAL_SEEDS.stop - 1,
        "episodes": episodes,
        "mean_distance_m": round(total_dist / episodes, 3),
        "mean_coins": round(total_coins / episodes, 3),
        "coins_per_100m": round(total_coins * 100.0 / total_dist, 3) if total_dist else 0.0,
        "mean_score": round(mean(r["score"] for r in rows), 2),
        "greedy_deaths": sum(r["greedy_deaths"] for r in rows),
        "survived_30s": sum(r["survived_30s"] for r in rows),
        "reached_800m": sum(r["reached_800m"] for r in rows),
        "completed_full": sum(r["completed"] for r in rows),
        "mean_total_actions": round(total_actions / episodes, 3),
        "actions_per_minute": round(total_actions / total_minutes, 3) if total_minutes else 0.0,
    }
    return rows, summary


def passes_all_fixed(fixed_summary: dict, conditions: tuple[Condition, ...]) -> bool:
    return all(fixed_summary[c.key]["completed"] >= c.required_completions for c in conditions)


def constraint_shortfalls(fixed_summary: dict, fixed_conditions: tuple[Condition, ...],
                          endless_summary: dict, base_distance_m: float, base_actions_per_min: float) -> dict:
    dist_floor = DISTANCE_FLOOR_RATIO * base_distance_m
    apm_cap = ACTION_RATE_CAP_RATIO * base_actions_per_min
    endless_dist = float(endless_summary["mean_distance_m"])
    endless_apm = float(endless_summary["actions_per_minute"])
    dist_shortfall = max(0.0, dist_floor - endless_dist) / dist_floor if dist_floor > 0 else 0.0
    apm_shortfall = max(0.0, endless_apm - apm_cap) / apm_cap if apm_cap > 0 else 0.0
    fixed_shortfalls = {
        c.key: max(0, c.required_completions - int(fixed_summary[c.key]["completed"])) / c.episodes
        for c in fixed_conditions
    }
    max_shortfall = max(dist_shortfall, apm_shortfall, *fixed_shortfalls.values())
    return {
        "distance_floor_m": round(dist_floor, 3),
        "endless_distance_pass": endless_dist >= dist_floor,
        "distance_shortfall": round(dist_shortfall, 6),
        "apm_cap": round(apm_cap, 3),
        "apm_pass": endless_apm <= apm_cap,
        "apm_shortfall": round(apm_shortfall, 6),
        "fixed_pass": passes_all_fixed(fixed_summary, fixed_conditions),
        "fixed_shortfalls": {k: round(v, 6) for k, v in fixed_shortfalls.items()},
        "max_shortfall": round(max_shortfall, 6),
        "hard_pass": (endless_dist >= dist_floor) and (endless_apm <= apm_cap) and passes_all_fixed(
            fixed_summary, fixed_conditions
        ),
    }


def coin_tradeoff_rank(fixed_summary: dict, fixed_conditions: tuple[Condition, ...],
                       endless_summary: dict, base_distance_m: float, base_actions_per_min: float) -> tuple:
    check = constraint_shortfalls(
        fixed_summary, fixed_conditions, endless_summary, base_distance_m, base_actions_per_min
    )
    coins = float(endless_summary["mean_coins"])
    greedy_deaths = int(endless_summary["greedy_deaths"])
    dist = float(endless_summary["mean_distance_m"])
    if check["hard_pass"]:
        return (1, coins, -greedy_deaths, dist)
    return (0, -check["max_shortfall"], -check["distance_shortfall"], coins, -greedy_deaths)


def load_or_measure_base_reference(output: Path, base_model: Path) -> tuple[float, float, dict]:
    p2_summary = output / "p2-val-85000" / "summary.csv"
    if p2_summary.is_file():
        with p2_summary.open(newline="", encoding="utf-8") as file:
            rows = {r["policy"]: r for r in csv.DictReader(file)}
        if "base_v2" in rows:
            base = rows["base_v2"]
            return float(base["mean_distance_m"]), float(base["actions_per_minute"]), rows
    eval_dir = output / "p2-val-85000"
    res = evaluate_endless_suite(
        eval_dir,
        seed_start=ENDLESS_VAL_SEEDS.start,
        episodes=len(ENDLESS_VAL_SEEDS),
        duration_seconds=ENDLESS_VAL_DURATION_SECONDS,
        difficulty=ENDLESS_DIFFICULTY,
        checkpoints={"base_v2": base_model},
        force=True,
        include_rule=True,
        include_greedy_rule=True,
        pickup_obs=True,
    )
    rows = {r["policy"]: r for r in res["summary"]}
    base = rows["base_v2"]
    return float(base["mean_distance_m"]), float(base["actions_per_minute"]), rows


def train_candidate(output: Path, base_model: Path, alpha: float, steps: int, seed: int,
                    base_dist: float, base_apm: float, force: bool = False) -> Path:
    name = candidate_name(alpha)
    cand_dir = output / name
    if cand_dir.exists():
        if not force:
            raise FileExistsError(f"Candidate directory already exists: {cand_dir}")
        shutil.rmtree(cand_dir)
    cand_dir.mkdir(parents=True)

    anchor_path = cand_dir / "anchor-base-v2-expanded.pt"
    anchor_record = create_expanded_anchor(base_model, anchor_path, seed=seed)
    base_record = file_record(base_model)
    write_json(cand_dir / "training-plan.json", {
        "candidate": name,
        "alpha": alpha,
        "base_v2_checkpoint": base_record,
        "expanded_anchor_checkpoint": anchor_record,
        "steps": steps,
        "seed": seed,
        "curriculum_shares": {
            "ENDLESS": ENDLESS_SHARE,
            "MIXED_ACTIONS": MIXED_SHARE,
            "LANE_BLOCKS": LANE_BLOCKS_SHARE,
        },
        "endless_train_seeds": [ENDLESS_TRAIN_SEEDS.start, ENDLESS_TRAIN_SEEDS.stop - 1],
        "endless_val_seeds": [ENDLESS_VAL_SEEDS.start, ENDLESS_VAL_SEEDS.stop - 1],
        "lane_jump_slide_cost": FULL_COST,
        "base_distance_m": base_dist,
        "base_actions_per_minute": base_apm,
    })

    training_reset, starts = training_curriculum(seed)
    best_rank = None
    best_step = None
    best_endless_summary = None
    best_fixed_summary = None
    start = time.monotonic()

    with (cand_dir / "checkpoint-validation.csv").open("w", newline="", encoding="utf-8") as log:
        writer = None

        def validate(runner, policy, step):
            nonlocal best_rank, best_step, best_endless_summary, best_fixed_summary, writer
            fixed_rows = [
                row for cond in P3_VALIDATION_FIXED_CONDITIONS
                for row in evaluate_condition(runner, cond, {name: policy})
            ]
            fixed_summary = {
                cond.key: summarize_condition(cond, fixed_rows, name)
                for cond in P3_VALIDATION_FIXED_CONDITIONS
            }
            _, endless_summary = evaluate_endless_val(runner, policy)
            rank = coin_tradeoff_rank(
                fixed_summary, P3_VALIDATION_FIXED_CONDITIONS, endless_summary, base_dist, base_apm
            )
            checks = constraint_shortfalls(
                fixed_summary, P3_VALIDATION_FIXED_CONDITIONS, endless_summary, base_dist, base_apm
            )
            if best_rank is None or rank > best_rank:
                best_rank = rank
                best_step = step
                best_endless_summary = endless_summary
                best_fixed_summary = fixed_summary

            row = {
                "step": step,
                "endless_mean_distance_m": endless_summary["mean_distance_m"],
                "endless_mean_coins": endless_summary["mean_coins"],
                "endless_coins_per_100m": endless_summary["coins_per_100m"],
                "endless_greedy_deaths": endless_summary["greedy_deaths"],
                "endless_apm": endless_summary["actions_per_minute"],
                "endless_survived_30s": endless_summary["survived_30s"],
                "endless_reached_800m": endless_summary["reached_800m"],
                "mixed_30_completed": fixed_summary["mixed_30"]["completed"],
                "mixed_120_completed": fixed_summary["mixed_120"]["completed"],
                "lane_blocks_completed": fixed_summary["lane_blocks"]["completed"],
                "lane_weave_completed": fixed_summary["lane_weave"]["completed"],
                "hard_pass": checks["hard_pass"],
            }
            if writer is None:
                writer = csv.DictWriter(log, fieldnames=list(row.keys()))
                writer.writeheader()
            writer.writerow(row)
            log.flush()
            print(
                f"[{name}] step {step:>7}: dist={row['endless_mean_distance_m']:.2f}m "
                f"coins={row['endless_mean_coins']:.2f} ({row['endless_coins_per_100m']:.2f}/100m) "
                f"greedy_deaths={row['endless_greedy_deaths']} apm={row['endless_apm']:.1f} "
                f"fixed={row['mixed_30_completed']}/{row['mixed_120_completed']}/"
                f"{row['lane_blocks_completed']}/{row['lane_weave_completed']} pass={row['hard_pass']}",
                flush=True,
            )
            mixed = [
                {**r, "distanceMeters": r["distance_m"], "truncated": r["completed"]}
                for r in fixed_rows if r["condition"] == "mixed_30"
            ]
            return mixed, rank

        lane_cost, jump_cost, slide_cost = FULL_COST
        train(
            steps, seed, cand_dir, VALIDATION_INTERVAL, course="ENDLESS_PICKUP",
            lane_change_cost=lane_cost, mask_edge_actions=True,
            vertical_action_cost=jump_cost, slide_action_cost=slide_cost,
            initial_checkpoint=anchor_path, training_reset=training_reset,
            checkpoint_validator=validate, first_validation_step=FIRST_VALIDATION_STEP,
            coin_reward=alpha,
        )

    write_json(cand_dir / "curriculum.json", {
        "candidate": name,
        "alpha": alpha,
        "shares": {"ENDLESS": ENDLESS_SHARE, "MIXED_ACTIONS": MIXED_SHARE, "LANE_BLOCKS": LANE_BLOCKS_SHARE},
        "start_counts": dict(starts),
        "lane_jump_slide_cost": FULL_COST,
        "training_steps": steps,
        "training_seed": seed,
        "elapsed_seconds": round(time.monotonic() - start, 2),
        "selected_step": best_step,
        "val_fixed_summary": best_fixed_summary,
        "val_endless_summary": best_endless_summary,
    })
    return cand_dir / "model.pt"


def plot_pareto(summary_rows: list[dict], selected_name: str, base_dist: float, output_path: Path):
    fig, ax = plt.subplots(figsize=(8.5, 5.5), dpi=150)
    dist_floor = DISTANCE_FLOOR_RATIO * base_dist
    ax.axvline(dist_floor, color="#999999", linestyle="--", linewidth=1.2,
               label=f"95% base_v2 floor ({dist_floor:.1f} m)")

    styles = {
        "rule": ("#6b7280", "s"),
        "rule_greedy": ("#f59e0b", "^"),
        "base_v2": ("#2563eb", "D"),
    }
    for row in summary_rows:
        name = row["policy"]
        x = float(row["mean_distance_m"])
        y = float(row["mean_coins"])
        is_selected = (name == selected_name)
        color, marker = styles.get(name, ("#16a34a" if is_selected else "#0d9488", "o"))
        size = 130 if is_selected else 75
        edge = "#111827" if is_selected else "white"
        label = f"{name} (selected)" if is_selected else name
        ax.scatter(x, y, c=color, marker=marker, s=size, edgecolors=edge, linewidths=1.5, zorder=4, label=label)
        ax.annotate(f"{name}\n({x:.1f}m, {y:.1f}c)", (x, y),
                    textcoords="offset points", xytext=(6, 6), fontsize=8.5)

    ax.set_title("Endless Mode Distance vs Coins / Episode (Validation 85000–85049)")
    ax.set_xlabel("Mean Distance (m)")
    ax.set_ylabel("Mean Coins Collected / Episode")
    ax.grid(True, linestyle=":", alpha=0.5)
    ax.legend(loc="upper left", fontsize=8.5)
    fig.tight_layout()
    fig.savefig(output_path, dpi=150)
    plt.close(fig)


def select_and_plot(output: Path, base_model: Path, alphas: list[float]):
    checkpoints = {candidate_name(a): output / candidate_name(a) / "model.pt" for a in alphas}
    for name, path in checkpoints.items():
        if not path.is_file():
            raise FileNotFoundError(f"Missing candidate checkpoint for {name}: {path}")

    val_dir = output / "val-85000"
    endless_res = evaluate_endless_suite(
        val_dir,
        seed_start=ENDLESS_VAL_SEEDS.start,
        episodes=len(ENDLESS_VAL_SEEDS),
        duration_seconds=ENDLESS_VAL_DURATION_SECONDS,
        difficulty=ENDLESS_DIFFICULTY,
        checkpoints={"base_v2": base_model, **checkpoints},
        force=True,
        include_rule=True,
        include_greedy_rule=True,
        pickup_obs=True,
    )
    val_summary_by_policy = {row["policy"]: row for row in endless_res["summary"]}
    base_dist = float(val_summary_by_policy["base_v2"]["mean_distance_m"])
    base_apm = float(val_summary_by_policy["base_v2"]["actions_per_minute"])

    fixed_dir = output / "val-fixed-regression"
    if fixed_dir.exists():
        shutil.rmtree(fixed_dir)
    fixed_dir.mkdir(parents=True)
    cand_policies = {name: load_policy(path) for name, path in checkpoints.items()}
    fixed_all_rows = []
    fixed_summaries_by_policy: dict[str, dict] = {name: {} for name in cand_policies}
    with Runner(java_command()) as runner:
        for cond in P3_HOLDOUT_FIXED_CONDITIONS:
            rule = mixed_rule_action if cond.course == "MIXED_ACTIONS" else rule_action
            rows = evaluate_condition(runner, cond, {"rule": rule, **cand_policies})
            fixed_all_rows.extend(rows)
            for name in cand_policies:
                fixed_summaries_by_policy[name][cond.key] = summarize_condition(cond, rows, name)
            print(f"Fixed check measured {cond.key}", flush=True)
    write_csv(fixed_dir / "episodes.csv", fixed_all_rows)
    write_csv(fixed_dir / "summary.csv", [
        s for name in cand_policies for s in fixed_summaries_by_policy[name].values()
    ])

    candidate_reports = {}
    ranks = {}
    for alpha in alphas:
        name = candidate_name(alpha)
        endless_row = val_summary_by_policy[name]
        fixed_sum = fixed_summaries_by_policy[name]
        checks = constraint_shortfalls(fixed_sum, P3_HOLDOUT_FIXED_CONDITIONS, endless_row, base_dist, base_apm)
        rank = coin_tradeoff_rank(fixed_sum, P3_HOLDOUT_FIXED_CONDITIONS, endless_row, base_dist, base_apm)
        ranks[name] = rank
        candidate_reports[name] = {
            "alpha": alpha,
            "checkpoint": file_record(checkpoints[name]),
            "endless_val": endless_row,
            "fixed_regression": fixed_sum,
            "constraints": checks,
            "rank": list(rank),
        }

    winner = max(candidate_reports, key=lambda n: ranks[n])
    hard_pass = candidate_reports[winner]["constraints"]["hard_pass"]
    selection = {
        "selected": winner,
        "selected_alpha": candidate_reports[winner]["alpha"],
        "selected_checkpoint": candidate_reports[winner]["checkpoint"],
        "meets_hard_constraints": hard_pass,
        "status": "达标" if hard_pass else "未达标",
        "base_v2_val": val_summary_by_policy["base_v2"],
        "rule_val": val_summary_by_policy["rule"],
        "rule_greedy_val": val_summary_by_policy["rule_greedy"],
        "distance_floor_m": round(DISTANCE_FLOOR_RATIO * base_dist, 3),
        "apm_cap": round(ACTION_RATE_CAP_RATIO * base_apm, 3),
        "candidates": candidate_reports,
    }
    write_json(output / "selection.json", selection)
    plot_pareto(endless_res["summary"], winner, base_dist, output / "pareto.png")
    print(f"Selected {winner} (alpha={selection['selected_alpha']}, status={selection['status']})", flush=True)
    return selection


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--base-model", type=Path, default=BASE_V2_MODEL)
    parser.add_argument("--alphas", nargs="+", type=float, default=list(ALPHAS))
    parser.add_argument("--steps", type=int, default=STEPS)
    parser.add_argument("--seed", type=int, default=SEED)
    parser.add_argument("--force", action="store_true")
    parser.add_argument("--select-only", action="store_true")
    args = parser.parse_args()

    if not args.base_model.is_file():
        parser.error(f"Base model does not exist: {args.base_model}")

    if not args.select_only:
        base_dist, base_apm, _ = load_or_measure_base_reference(args.output, args.base_model)
        for alpha in args.alphas:
            train_candidate(args.output, args.base_model, alpha, args.steps, args.seed,
                            base_dist, base_apm, force=args.force)

    select_and_plot(args.output, args.base_model, args.alphas)


if __name__ == "__main__":
    main()
