"""Run the bounded A/B robustness repair and train C only if both miss validation."""

import argparse
import csv
import random
import shutil
import time
from collections import Counter
from pathlib import Path

from dqn import COURSE_SEEDS, train
from evaluate_robustness_repair import (
    ARTIFACTS, CURRENT_MODEL, VALIDATION_CONDITIONS, evaluate_condition, file_record,
    passes_stability, record_candidate, select, summarize_condition, validation_rank, write_json,
)


STEPS = 480_000
SEED = 84
VALIDATION_INTERVAL = 10_000
FIRST_VALIDATION_STEP = 360_000
SPEED_OFFSETS = (0, 15, 30, 45, 60)
LANE_BLOCKS_SHARE = 0.30
FULL_COST = (0.24, 0.08, 0.24)


def training_curriculum(seed, lane_share):
    course_rng = random.Random(seed ^ 0x4300)
    speed_rng = random.Random(seed ^ 0x5EED)
    seed_rng = {course: random.Random(seed) for course in ("MIXED_ACTIONS", "LANE_BLOCKS")}
    starts = Counter()

    def reset(runner):
        course = "LANE_BLOCKS" if course_rng.random() < lane_share else "MIXED_ACTIONS"
        offset = speed_rng.choice(SPEED_OFFSETS) if course == "MIXED_ACTIONS" else 0
        seed = seed_rng[course].choice(COURSE_SEEDS[course][0])
        obs = runner.reset(seed, course, five_actions=True, start_speed_seconds=offset)["observation"]
        starts[f"{course}@{obs['speed']:.2f}mps"] += 1
        if course == "LANE_BLOCKS":
            gaps = obs["obstacleDistances"]
            if gaps[1] < min(gaps[0], gaps[2]):
                starts["lane_blocks_center_only_opening"] += 1
        return obs

    return reset, starts


def train_candidate(output, anchor, name, lane_share, costs):
    candidate = output / name
    candidate.mkdir()
    training_reset, starts = training_curriculum(SEED, lane_share)
    best_rank, best_rows, best_summary = None, None, None
    start = time.monotonic()
    with (candidate / "checkpoint-validation.csv").open("w", newline="", encoding="utf-8") as log:
        writer = None

        def validate(runner, policy, step):
            nonlocal best_rank, best_rows, best_summary, writer
            rows = [row for condition in VALIDATION_CONDITIONS
                    for row in evaluate_condition(runner, condition, {name: policy})]
            summary = {condition.key: summarize_condition(condition, rows, name)
                       for condition in VALIDATION_CONDITIONS}
            rank = validation_rank(summary)
            if best_rank is None or rank > best_rank:
                best_rank, best_rows, best_summary = rank, rows, summary
            logged = [{"step": step, **row} for row in summary.values()]
            if writer is None:
                writer = csv.DictWriter(log, fieldnames=logged[0])
                writer.writeheader()
            writer.writerows(logged)
            log.flush()
            completions = "/".join(str(row["completed"]) for row in summary.values())
            print(f"{name} step {step} completions (mixed30/mixed120/blocks): {completions}", flush=True)
            # The existing trainer log reports short-MIXED metrics alongside its TD loss.
            mixed = [{**row, "distanceMeters": row["distance_m"], "truncated": row["completed"]}
                     for row in rows if row["condition"] == "mixed_30"]
            return mixed, rank

        lane_cost, jump_cost, slide_cost = costs
        train(STEPS, SEED, candidate, VALIDATION_INTERVAL, course="MIXED_ACTIONS", lane_change_cost=lane_cost,
              mask_edge_actions=True, vertical_action_cost=jump_cost, slide_action_cost=slide_cost,
              initial_checkpoint=anchor, training_reset=training_reset, checkpoint_validator=validate,
              first_validation_step=FIRST_VALIDATION_STEP)

    write_json(candidate / "curriculum.json", {"lane_blocks_share": lane_share, "start_counts": dict(starts),
               "lane_jump_slide_cost": costs, "training_steps": STEPS, "training_seed": SEED,
               "elapsed_seconds": round(time.monotonic() - start, 2)})
    record_candidate(output / "validation", name, candidate / "model.pt", best_rows)
    return best_summary


def run(output, initial_model):
    output.mkdir(parents=True, exist_ok=False)
    anchor = output / "previous-final.pt"
    shutil.copyfile(initial_model, anchor)
    write_json(output / "training-plan.json", {
        "initial_checkpoint": file_record(anchor), "steps": STEPS, "seed": SEED,
        "lane_blocks_share": LANE_BLOCKS_SHARE, "mixed_speed_offsets_seconds": SPEED_OFFSETS,
        "first_validation_step": FIRST_VALIDATION_STEP, "validation_interval": VALIDATION_INTERVAL,
    })
    (output / "validation").mkdir()
    a = train_candidate(output, anchor, "A", 0.0, FULL_COST)
    b = train_candidate(output, anchor, "B", LANE_BLOCKS_SHARE, FULL_COST)
    if not (passes_stability(a) or passes_stability(b)):
        train_candidate(output, anchor, "C", LANE_BLOCKS_SHARE, tuple(cost / 2 for cost in FULL_COST))
    select(output / "validation")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ARTIFACTS / "robustness-repair")
    parser.add_argument("--initial-model", type=Path, default=CURRENT_MODEL)
    args = parser.parse_args()
    run(args.output, args.initial_model)


if __name__ == "__main__":
    main()
