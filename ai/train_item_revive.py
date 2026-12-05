"""Continued P4 training with auto-capsule-revive and item-value diagnostics."""

import argparse
import csv
import json
import random
import shutil
import time
from collections import Counter, deque
from pathlib import Path
from statistics import mean

from dqn import COURSE_SEEDS, load_policy, train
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
from train_coin_tradeoff import (
    BASE_V2_MODEL,
    ENDLESS_DIFFICULTY,
    ENDLESS_SHARE,
    ENDLESS_SPEED_OFFSETS,
    ENDLESS_TRAIN_DURATION_SECONDS,
    ENDLESS_TRAIN_SEEDS,
    ENDLESS_VAL_DURATION_SECONDS,
    ENDLESS_VAL_SEEDS,
    FULL_COST,
    LANE_BLOCKS_SHARE,
    MIXED_SHARE,
    MIXED_SPEED_OFFSETS,
    P3_HOLDOUT_FIXED_CONDITIONS,
    P3_VALIDATION_FIXED_CONDITIONS,
    coin_tradeoff_rank,
    constraint_shortfalls,
)


P3_SELECTION = ARTIFACTS / "coin-tradeoff" / "selection.json"
DEFAULT_OUTPUT = ARTIFACTS / "item-revive"
STEPS = 300_000
SEED = 84
FIRST_VALIDATION_STEP = 120_000
VALIDATION_INTERVAL = 20_000


def p4_training_curriculum(seed: int):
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
                auto_capsule_revive=True,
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


def evaluate_endless_revive_val(runner, policy) -> tuple[list[dict], dict]:
    rows = []
    for seed in ENDLESS_VAL_SEEDS:
        recent = deque(maxlen=TRACE_WINDOW)
        prev_revives = 0
        revive_greedy_deaths = 0

        def trace(step):
            nonlocal prev_revives, revive_greedy_deaths
            recent.append(step)
            cur_revives = int(step.get("revives", 0))
            if cur_revives > prev_revives:
                is_greedy_revive, _ = classify_greedy_death(
                    list(recent), int(step["next_tick"]), step.get("pickups")
                )
                revive_greedy_deaths += int(is_greedy_revive)
                prev_revives = cur_revives

        result = run_episode(
            runner, seed, policy, course="ENDLESS",
            duration_seconds=ENDLESS_VAL_DURATION_SECONDS, five_actions=True,
            difficulty=ENDLESS_DIFFICULTY, pickup_obs=True,
            auto_capsule_revive=True, decision_trace=trace,
        )
        ticks = int(result["physicsTicks"])
        dist = float(result["distanceMeters"])
        first_death = float(result.get("firstDeathDistanceMeters", dist))
        coins = int(result.get("runCoinsEarned", 0))
        pickups_map = result.get("pickups") or {}
        final_greedy, _ = (
            classify_greedy_death(list(recent), ticks, pickups_map)
            if result["terminated"] else (False, None)
        )
        rows.append({
            "seed": seed,
            "completed": int(result["truncated"]),
            "physics_ticks": ticks,
            "distance_m": dist,
            "first_death_distance_m": first_death,
            "score": int(result.get("score", 0)),
            "coins": coins,
            "revives": int(result.get("revives", 0)),
            "greedy_deaths": revive_greedy_deaths + int(final_greedy),
            "survived_30s": int(ticks >= SURVIVAL_30S_TICKS),
            "reached_800m": int(dist >= TARGET_DISTANCE_M),
            "total_actions": int(result["total_actions"]),
            **{f"pickups_{k.lower()}": int(pickups_map.get(k, 0)) for k in PICKUP_TYPES},
        })
    episodes = len(rows)
    total_dist = sum(r["distance_m"] for r in rows)
    total_first = sum(r["first_death_distance_m"] for r in rows)
    total_coins = sum(r["coins"] for r in rows)
    total_actions = sum(r["total_actions"] for r in rows)
    total_minutes = sum(r["physics_ticks"] for r in rows) / (60 * PHYSICS_TICKS_PER_SECOND)
    summary = {
        "condition": "endless_val_revive",
        "course": "ENDLESS",
        "duration_seconds": ENDLESS_VAL_DURATION_SECONDS,
        "seed_start": ENDLESS_VAL_SEEDS.start,
        "seed_end": ENDLESS_VAL_SEEDS.stop - 1,
        "episodes": episodes,
        "mean_distance_m": round(total_dist / episodes, 3),
        "mean_first_death_distance_m": round(total_first / episodes, 3),
        "mean_coins": round(total_coins / episodes, 3),
        "coins_per_100m": round(total_coins * 100.0 / total_dist, 3) if total_dist else 0.0,
        "mean_score": round(mean(r["score"] for r in rows), 2),
        "total_revives": sum(r["revives"] for r in rows),
        "greedy_deaths": sum(r["greedy_deaths"] for r in rows),
        "survived_30s": sum(r["survived_30s"] for r in rows),
        "reached_800m": sum(r["reached_800m"] for r in rows),
        "completed_full": sum(r["completed"] for r in rows),
        "mean_total_actions": round(total_actions / episodes, 3),
        "actions_per_minute": round(total_actions / total_minutes, 3) if total_minutes else 0.0,
    }
    return rows, summary


def train_and_select(output: Path, p3_selection_path: Path, base_model: Path,
                     steps: int, seed: int, first_validation_step: int, validation_interval: int,
                     force: bool = False):
    p3_selection = json.loads(p3_selection_path.read_text(encoding="utf-8"))
    alpha = float(p3_selection["selected_alpha"])
    p3_model = Path(p3_selection["selected_checkpoint"]["model_path"])
    if not p3_model.is_file():
        raise FileNotFoundError(f"P3 selected checkpoint not found: {p3_model}")

    if output.exists():
        if not force:
            raise FileExistsError(f"Output directory already exists: {output}")
        shutil.rmtree(output)
    output.mkdir(parents=True)

    anchor_path = output / "anchor-p3-selected.pt"
    shutil.copyfile(p3_model, anchor_path)
    anchor_record = file_record(anchor_path)

    # Measure base_v2 under auto_capsule_revive=True on validation 85000..85049.
    with Runner(java_command()) as runner:
        _, base_revive_val = evaluate_endless_revive_val(runner, load_policy(base_model))
    base_dist = float(base_revive_val["mean_distance_m"])
    base_apm = float(base_revive_val["actions_per_minute"])

    write_json(output / "training-plan.json", {
        "p3_selection_path": str(p3_selection_path.resolve()),
        "p3_selected_name": p3_selection["selected"],
        "p3_anchor_checkpoint": anchor_record,
        "base_v2_checkpoint": file_record(base_model),
        "base_v2_revive_val": base_revive_val,
        "alpha": alpha,
        "steps": steps,
        "seed": seed,
        "auto_capsule_revive": True,
        "first_validation_step": first_validation_step,
        "validation_interval": validation_interval,
    })

    training_reset, starts = p4_training_curriculum(seed)
    best_rank = None
    best_step = None
    start = time.monotonic()

    with (output / "checkpoint-validation.csv").open("w", newline="", encoding="utf-8") as log:
        writer = None

        def validate(runner, policy, step):
            nonlocal best_rank, best_step, writer
            fixed_rows = [
                row for cond in P3_VALIDATION_FIXED_CONDITIONS
                for row in evaluate_condition(runner, cond, {"p4_revive": policy})
            ]
            fixed_summary = {
                cond.key: summarize_condition(cond, fixed_rows, "p4_revive")
                for cond in P3_VALIDATION_FIXED_CONDITIONS
            }
            _, endless_summary = evaluate_endless_revive_val(runner, policy)
            rank = coin_tradeoff_rank(
                fixed_summary, P3_VALIDATION_FIXED_CONDITIONS, endless_summary, base_dist, base_apm
            )
            checks = constraint_shortfalls(
                fixed_summary, P3_VALIDATION_FIXED_CONDITIONS, endless_summary, base_dist, base_apm
            )
            if best_rank is None or rank > best_rank:
                best_rank = rank
                best_step = step

            row = {
                "step": step,
                "endless_mean_distance_m": endless_summary["mean_distance_m"],
                "endless_first_death_m": endless_summary["mean_first_death_distance_m"],
                "endless_mean_coins": endless_summary["mean_coins"],
                "endless_revives": endless_summary["total_revives"],
                "endless_greedy_deaths": endless_summary["greedy_deaths"],
                "endless_apm": endless_summary["actions_per_minute"],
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
                f"[p4_revive] step {step:>7}: dist={row['endless_mean_distance_m']:.2f}m "
                f"(first_death={row['endless_first_death_m']:.2f}m) coins={row['endless_mean_coins']:.2f} "
                f"revives={row['endless_revives']} greedy_deaths={row['endless_greedy_deaths']} "
                f"apm={row['endless_apm']:.1f} fixed={row['mixed_30_completed']}/{row['mixed_120_completed']}/"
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
            steps, seed, output, validation_interval, course="ENDLESS_PICKUP",
            lane_change_cost=lane_cost, mask_edge_actions=True,
            vertical_action_cost=jump_cost, slide_action_cost=slide_cost,
            initial_checkpoint=anchor_path, training_reset=training_reset,
            checkpoint_validator=validate, first_validation_step=first_validation_step,
            coin_reward=alpha,
        )

    write_json(output / "curriculum.json", {
        "alpha": alpha,
        "auto_capsule_revive": True,
        "shares": {"ENDLESS": ENDLESS_SHARE, "MIXED_ACTIONS": MIXED_SHARE, "LANE_BLOCKS": LANE_BLOCKS_SHARE},
        "start_counts": dict(starts),
        "lane_jump_slide_cost": FULL_COST,
        "training_steps": steps,
        "training_seed": seed,
        "elapsed_seconds": round(time.monotonic() - start, 2),
        "selected_step": best_step,
    })

    # Post-training paired validation on 85000..85049 with auto_capsule_revive=True.
    p4_model = output / "model.pt"
    val_dir = output / "val-85000"
    endless_res = evaluate_endless_suite(
        val_dir,
        seed_start=ENDLESS_VAL_SEEDS.start,
        episodes=len(ENDLESS_VAL_SEEDS),
        duration_seconds=ENDLESS_VAL_DURATION_SECONDS,
        difficulty=ENDLESS_DIFFICULTY,
        checkpoints={"base_v2": base_model, "p3_selected": anchor_path, "p4_revive": p4_model},
        force=True,
        include_rule=True,
        include_greedy_rule=True,
        pickup_obs=True,
        auto_capsule_revive=True,
    )
    summary_by_policy = {row["policy"]: row for row in endless_res["summary"]}

    fixed_dir = output / "val-fixed-regression"
    fixed_dir.mkdir(parents=True, exist_ok=True)
    fixed_policies = {
        "p3_selected": load_policy(anchor_path),
        "p4_revive": load_policy(p4_model),
    }
    fixed_rows = []
    fixed_summaries = {name: {} for name in fixed_policies}
    with Runner(java_command()) as runner:
        for cond in P3_HOLDOUT_FIXED_CONDITIONS:
            rule = mixed_rule_action if cond.course == "MIXED_ACTIONS" else rule_action
            rows = evaluate_condition(runner, cond, {"rule": rule, **fixed_policies})
            fixed_rows.extend(rows)
            for name in fixed_policies:
                fixed_summaries[name][cond.key] = summarize_condition(cond, rows, name)
            print(f"P4 fixed check measured {cond.key}", flush=True)
    write_csv(fixed_dir / "episodes.csv", fixed_rows)
    write_csv(fixed_dir / "summary.csv", [s for name in fixed_policies for s in fixed_summaries[name].values()])

    base_row = summary_by_policy["base_v2"]
    b_dist = float(base_row["mean_distance_m"])
    b_apm = float(base_row["actions_per_minute"])
    candidates = {}
    ranks = {}
    for name, ckpt_path in (("p3_selected", anchor_path), ("p4_revive", p4_model)):
        e_row = summary_by_policy[name]
        f_sum = fixed_summaries[name]
        checks = constraint_shortfalls(f_sum, P3_HOLDOUT_FIXED_CONDITIONS, e_row, b_dist, b_apm)
        rank = coin_tradeoff_rank(f_sum, P3_HOLDOUT_FIXED_CONDITIONS, e_row, b_dist, b_apm)
        ranks[name] = rank
        candidates[name] = {
            "checkpoint": file_record(ckpt_path),
            "endless_val": e_row,
            "fixed_regression": f_sum,
            "constraints": checks,
            "rank": list(rank),
        }

    winner = max(candidates, key=lambda n: ranks[n])
    hard_pass = candidates[winner]["constraints"]["hard_pass"]
    item_diag = {
        policy: endless_res["diagnosis"]["policies"][policy]["item_diagnostics"]
        for policy in endless_res["diagnosis"]["policies"]
    }
    selection = {
        "final_selected": winner,
        "final_checkpoint": candidates[winner]["checkpoint"],
        "p3_anchor": anchor_record,
        "p4_checkpoint": file_record(p4_model),
        "alpha": alpha,
        "steps": steps,
        "selected_step": best_step,
        "meets_hard_constraints": hard_pass,
        "status": "达标" if hard_pass else "未达标",
        "val_85000_summary": summary_by_policy,
        "candidates": candidates,
        "item_diagnostics": item_diag,
    }
    write_json(output / "selection.json", selection)
    print(f"P4 final selected: {winner} (status={selection['status']})", flush=True)
    return selection


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--p3-selection", type=Path, default=P3_SELECTION)
    parser.add_argument("--base-model", type=Path, default=BASE_V2_MODEL)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--steps", type=int, default=STEPS)
    parser.add_argument("--seed", type=int, default=SEED)
    parser.add_argument("--first-validation-step", type=int, default=FIRST_VALIDATION_STEP)
    parser.add_argument("--validation-interval", type=int, default=VALIDATION_INTERVAL)
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()

    train_and_select(
        args.output,
        args.p3_selection,
        args.base_model,
        args.steps,
        args.seed,
        args.first_validation_step,
        args.validation_interval,
        force=args.force,
    )


if __name__ == "__main__":
    main()
