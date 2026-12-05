"""Single-factor Endless Mode repair training and fixed-course regression verification."""

import argparse
import csv
import json
import random
import shutil
import time
from collections import Counter
from pathlib import Path
from statistics import mean

from dqn import COURSE_SEEDS, load_policy, train
from evaluate_endless import SURVIVAL_30S_TICKS, TARGET_DISTANCE_M
from evaluate_robustness_repair import (
    ACTION_LIMIT, ARTIFACTS, CURRENT_MODEL, TEST_CONDITIONS, VALIDATION_CONDITIONS,
    evaluate_condition, file_record, passes_stability, summarize_condition, write_csv, write_json,
)
from runner import Runner, java_command, mixed_rule_action, rule_action, run_episode


CANDIDATE_A_MODEL = ARTIFACTS / "robustness-repair" / "A" / "model.pt"
STEPS = 600_000
SEED = 84
FIRST_VALIDATION_STEP = 360_000
VALIDATION_INTERVAL = 20_000
ENDLESS_SHARE = 0.55
MIXED_SHARE = 0.30
LANE_BLOCKS_SHARE = 0.15
MIXED_SPEED_OFFSETS = (0, 15, 30, 45, 60)
ENDLESS_SPEED_OFFSETS = (0, 0, 30, 60)
ENDLESS_TRAIN_SEEDS = range(81_000, 82_000)
ENDLESS_VAL_SEEDS = range(82_000, 82_050)
ENDLESS_TRAIN_DURATION_SECONDS = 90
ENDLESS_VAL_DURATION_SECONDS = 120
ENDLESS_DIFFICULTY = "MEDIUM"
FULL_COST = (0.24, 0.08, 0.24)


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


def evaluate_endless_validation(runner, policy) -> tuple[list[dict], dict]:
    rows = []
    for seed in ENDLESS_VAL_SEEDS:
        result = run_episode(
            runner, seed, policy, course="ENDLESS",
            duration_seconds=ENDLESS_VAL_DURATION_SECONDS, five_actions=True,
            difficulty=ENDLESS_DIFFICULTY,
        )
        ticks = int(result["physicsTicks"])
        dist = float(result["distanceMeters"])
        rows.append({
            "seed": seed,
            "completed": int(result["truncated"]),
            "physics_ticks": ticks,
            "distance_m": dist,
            "survived_30s": int(ticks >= SURVIVAL_30S_TICKS),
            "reached_800m": int(dist >= TARGET_DISTANCE_M),
            "total_actions": int(result["total_actions"]),
            "collision_type": result.get("collisionType") or "",
        })
    episodes = len(rows)
    summary = {
        "condition": "endless_val",
        "course": "ENDLESS",
        "duration_seconds": ENDLESS_VAL_DURATION_SECONDS,
        "seed_start": ENDLESS_VAL_SEEDS.start,
        "seed_end": ENDLESS_VAL_SEEDS.stop - 1,
        "episodes": episodes,
        "mean_distance_m": round(mean(r["distance_m"] for r in rows), 3),
        "survived_30s": sum(r["survived_30s"] for r in rows),
        "reached_800m": sum(r["reached_800m"] for r in rows),
        "completed_full": sum(r["completed"] for r in rows),
        "mean_total_actions": round(mean(r["total_actions"] for r in rows), 3),
    }
    return rows, summary


def endless_validation_rank(fixed_summary: dict, endless_summary: dict):
    fixed_pass = passes_stability(fixed_summary)
    mean_actions = float(fixed_summary["mixed_30"]["mean_total_actions"])
    eff_pass = mean_actions < ACTION_LIMIT
    endless_dist = float(endless_summary["mean_distance_m"])
    reached_800 = int(endless_summary["reached_800m"])
    survived_30 = int(endless_summary["survived_30s"])
    if fixed_pass and eff_pass:
        return (2, endless_dist, reached_800, survived_30, -mean_actions)
    if fixed_pass:
        return (1, endless_dist, reached_800, -mean_actions)
    shortfalls = [
        max(0, row["stability_required"] - row["completed"]) / row["episodes"]
        for row in (fixed_summary[condition.key] for condition in VALIDATION_CONDITIONS)
    ]
    return (0, -max(shortfalls), -sum(shortfalls), endless_dist)


def run_training(output: Path, anchor_model: Path):
    if output.exists():
        raise FileExistsError(f"Output directory already exists: {output}")
    output.mkdir(parents=True)
    anchor = output / "anchor-candidate-a.pt"
    shutil.copyfile(anchor_model, anchor)
    anchor_record = file_record(anchor)

    write_json(output / "training-plan.json", {
        "anchor_checkpoint": anchor_record,
        "steps": STEPS,
        "seed": SEED,
        "curriculum_shares": {
            "ENDLESS": ENDLESS_SHARE,
            "MIXED_ACTIONS": MIXED_SHARE,
            "LANE_BLOCKS": LANE_BLOCKS_SHARE,
        },
        "endless_train_seeds": [ENDLESS_TRAIN_SEEDS.start, ENDLESS_TRAIN_SEEDS.stop - 1],
        "endless_val_seeds": [ENDLESS_VAL_SEEDS.start, ENDLESS_VAL_SEEDS.stop - 1],
        "endless_speed_offsets_seconds": ENDLESS_SPEED_OFFSETS,
        "mixed_speed_offsets_seconds": MIXED_SPEED_OFFSETS,
        "lane_jump_slide_cost": FULL_COST,
        "first_validation_step": FIRST_VALIDATION_STEP,
        "validation_interval": VALIDATION_INTERVAL,
    })

    training_reset, starts = training_curriculum(SEED)
    best_rank = None
    best_step = None
    best_fixed_summary = None
    best_endless_summary = None
    start = time.monotonic()

    with (output / "checkpoint-validation.csv").open("w", newline="", encoding="utf-8") as log:
        writer = None

        def validate(runner, policy, step):
            nonlocal best_rank, best_step, best_fixed_summary, best_endless_summary, writer
            fixed_rows = [
                row for condition in VALIDATION_CONDITIONS
                for row in evaluate_condition(runner, condition, {"endless_repaired": policy})
            ]
            fixed_summary = {
                condition.key: summarize_condition(condition, fixed_rows, "endless_repaired")
                for condition in VALIDATION_CONDITIONS
            }
            _, endless_summary = evaluate_endless_validation(runner, policy)
            rank = endless_validation_rank(fixed_summary, endless_summary)
            if best_rank is None or rank > best_rank:
                best_rank = rank
                best_step = step
                best_fixed_summary = fixed_summary
                best_endless_summary = endless_summary

            row = {
                "step": step,
                "endless_mean_distance_m": endless_summary["mean_distance_m"],
                "endless_survived_30s": endless_summary["survived_30s"],
                "endless_reached_800m": endless_summary["reached_800m"],
                "mixed_30_completed": fixed_summary["mixed_30"]["completed"],
                "mixed_30_actions": round(fixed_summary["mixed_30"]["mean_total_actions"], 3),
                "mixed_120_completed": fixed_summary["mixed_120"]["completed"],
                "lane_blocks_completed": fixed_summary["lane_blocks"]["completed"],
                "fixed_stability_pass": passes_stability(fixed_summary),
                "fixed_efficiency_pass": fixed_summary["mixed_30"]["efficiency_pass"],
            }
            if writer is None:
                writer = csv.DictWriter(log, fieldnames=list(row.keys()))
                writer.writeheader()
            writer.writerow(row)
            log.flush()
            print(
                f"step {step}: endless={row['endless_mean_distance_m']:.2f}m "
                f"(30s={row['endless_survived_30s']}/50, 800m={row['endless_reached_800m']}/50) | "
                f"fixed={row['mixed_30_completed']}/50, {row['mixed_120_completed']}/50, "
                f"{row['lane_blocks_completed']}/50 (mixed30_act={row['mixed_30_actions']:.2f})",
                flush=True,
            )
            mixed = [
                {**r, "distanceMeters": r["distance_m"], "truncated": r["completed"]}
                for r in fixed_rows if r["condition"] == "mixed_30"
            ]
            return mixed, rank

        lane_cost, jump_cost, slide_cost = FULL_COST
        train(
            STEPS, SEED, output, VALIDATION_INTERVAL, course="MIXED_ACTIONS",
            lane_change_cost=lane_cost, mask_edge_actions=True,
            vertical_action_cost=jump_cost, slide_action_cost=slide_cost,
            initial_checkpoint=anchor, training_reset=training_reset,
            checkpoint_validator=validate, first_validation_step=FIRST_VALIDATION_STEP,
        )

    write_json(output / "curriculum.json", {
        "shares": {"ENDLESS": ENDLESS_SHARE, "MIXED_ACTIONS": MIXED_SHARE, "LANE_BLOCKS": LANE_BLOCKS_SHARE},
        "start_counts": dict(starts),
        "lane_jump_slide_cost": FULL_COST,
        "training_steps": STEPS,
        "training_seed": SEED,
        "elapsed_seconds": round(time.monotonic() - start, 2),
    })

    selected_record = file_record(output / "model.pt")
    write_json(output / "selection.json", {
        "selected_step": best_step,
        "checkpoint": selected_record,
        "anchor_checkpoint": anchor_record,
        "fixed_stability_pass": passes_stability(best_fixed_summary),
        "fixed_efficiency_pass": best_fixed_summary["mixed_30"]["efficiency_pass"],
        "validation_results": {
            **best_fixed_summary,
            "endless_val": best_endless_summary,
        },
    })
    print(f"Selected step {best_step} -> {selected_record['model_path']}", flush=True)


def run_fixed_regression(output: Path, repaired_model: Path,
                         current_model: Path = CURRENT_MODEL,
                         candidate_a_model: Path = CANDIDATE_A_MODEL):
    if output.exists():
        raise FileExistsError(f"Output directory already exists: {output}")
    checkpoints = {
        "current_final": current_model,
        "candidate_a": candidate_a_model,
        "endless_repaired": repaired_model,
    }
    records = {name: file_record(path) for name, path in checkpoints.items()}
    policies = {name: load_policy(path) for name, path in checkpoints.items()}
    output.mkdir(parents=True)
    write_json(output / "manifest.json", {"checkpoints": records})

    episodes, summaries = [], []
    with Runner(java_command()) as runner:
        for condition in TEST_CONDITIONS:
            rule = mixed_rule_action if condition.course == "MIXED_ACTIONS" else rule_action
            runners = {"rule": rule, **policies}
            rows = evaluate_condition(runner, condition, runners)
            episodes.extend(rows)
            summaries.extend(summarize_condition(condition, rows, name) for name in runners)
            write_csv(output / f"{condition.key}-episodes.csv", rows)
            print(f"Fixed regression measured {condition.key}", flush=True)

    if records != {name: file_record(path) for name, path in checkpoints.items()}:
        raise ValueError("A checkpoint changed during fixed regression evaluation.")
    write_csv(output / "episodes.csv", episodes)
    write_csv(output / "summary.csv", summaries)
    repaired = {row["condition"]: row for row in summaries if row["policy"] == "endless_repaired"}
    write_json(output / "result.json", {
        "checkpoints": records,
        "endless_repaired_stability_pass": passes_stability(repaired),
        "endless_repaired_efficiency_pass": repaired["mixed_30"]["efficiency_pass"],
    })


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ARTIFACTS / "endless-repair")
    parser.add_argument("--anchor-model", type=Path, default=CANDIDATE_A_MODEL)
    parser.add_argument("--test-fixed", type=Path,
                        help="Run fixed-course holdout regression into this directory instead of training.")
    parser.add_argument("--repaired-model", type=Path,
                        help="Repaired checkpoint to test with --test-fixed.")
    args = parser.parse_args()
    if args.test_fixed is not None:
        if args.repaired_model is None or not args.repaired_model.is_file():
            parser.error("--test-fixed requires a valid --repaired-model")
        run_fixed_regression(args.test_fixed, args.repaired_model)
    else:
        if not args.anchor_model.is_file():
            parser.error(f"Anchor model does not exist: {args.anchor_model}")
        run_training(args.output, args.anchor_model)


if __name__ == "__main__":
    main()
