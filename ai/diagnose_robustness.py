"""Evaluate the four locked checkpoints on the two robustness diagnosis splits."""

import argparse
import csv
import gzip
import hashlib
import json
import statistics
from collections import Counter, deque
from pathlib import Path

from dqn import load_policy
from runner import PHYSICS_TICKS_PER_SECOND, ROOT, Runner, java_command, mixed_rule_action, rule_action, run_episode


ARTIFACTS = ROOT / "ai" / "artifacts"
CHECKPOINTS = {
    "original": "vertical-efficiency/reference/seed84/model.pt",
    "vertical": "vertical-efficiency/cost-0.08/model.pt",
    "joint": "joint-action-efficiency/cost-0.24/model.pt",
    "final": "final-action-efficiency/final/model.pt",
}
CONDITIONS = (("MIXED_ACTIONS", 120, 79000), ("LANE_BLOCKS", 30, 79500))
SEED_COUNT = 100
OPENING_TICKS = 2 * PHYSICS_TICKS_PER_SECOND
# At the end of the 30-second MEDIUM training episodes: 20 + 0.25 * 30 m/s.
TRAINING_SPEED_CEILING = 27.5


def action_probe(observation, policies):
    return {name: policy(observation) for name, policy in policies.items()}


def capture_episode(runner, course, seconds, seed, name, policies):
    opening = []
    recent = deque(maxlen=12)

    def trace(step):
        if step["tick"] < OPENING_TICKS:
            opening.append(step)
        recent.append(step)

    result = run_episode(runner, seed, policies[name], course, duration_seconds=seconds, five_actions=True,
                         decision_trace=trace)
    ticks = result["physicsTicks"]
    snapshot = result["observation"]
    row = {
        "course": course, "duration_seconds": seconds, "seed": seed, "policy": name,
        "outcome": "collision" if result["terminated"] else "timeout", "ticks": ticks,
        "elapsed_seconds": round(ticks / PHYSICS_TICKS_PER_SECOND, 6),
        "distance_m": round(result["distanceMeters"], 6), "speed_mps": snapshot["speed"],
        "collision_type": result.get("collisionType"),
    }
    details = {**row, "terminal_observation": snapshot, "opening": opening}
    if result["terminated"]:
        models = {key: policy for key, policy in policies.items() if key != "rule"}
        details["before_collision"] = []
        for step in recent:
            obs = step["observation"]
            probe = {**step, "same_observation_actions": action_probe(obs, policies)}
            if obs["speed"] > TRAINING_SPEED_CEILING:
                # Offline input probe only. The simulated speed and trajectory have already been fixed.
                capped = {**obs, "speed": TRAINING_SPEED_CEILING}
                probe["capped_observation_actions"] = action_probe(capped, models)
            details["before_collision"].append(probe)
    return row, details


def evaluate(output):
    output.mkdir(parents=True, exist_ok=False)
    models = {name: load_policy(ARTIFACTS / path) for name, path in CHECKPOINTS.items()}
    hashes = {name: hashlib.sha256((ARTIFACTS / path).read_bytes()).hexdigest()
              for name, path in CHECKPOINTS.items()}
    manifest = {"checkpoints": CHECKPOINTS, "sha256": hashes, "conditions": CONDITIONS,
                "seed_count": SEED_COUNT, "five_actions": True,
                "action_order": ["keep", "left", "right", "jump", "slide"]}
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    with (Runner(java_command()) as runner,
          (output / "episodes.csv").open("w", encoding="utf-8", newline="") as episodes,
          gzip.open(output / "decisions.jsonl.gz", "wt", encoding="utf-8") as decisions):
        writer = None
        for course, seconds, start in CONDITIONS:
            rule = mixed_rule_action if course == "MIXED_ACTIONS" else rule_action
            policies = {"rule": rule, **models}
            for seed in range(start, start + SEED_COUNT):
                for name in policies:
                    row, details = capture_episode(runner, course, seconds, seed, name, policies)
                    if writer is None:
                        writer = csv.DictWriter(episodes, fieldnames=row)
                        writer.writeheader()
                    writer.writerow(row)
                    decisions.write(json.dumps(details, separators=(",", ":")) + "\n")
                if (seed - start + 1) % 20 == 0:
                    print(f"{course} {seed - start + 1}/{SEED_COUNT} paired seeds", flush=True)


def summarize(output):
    with (output / "episodes.csv").open(encoding="utf-8", newline="") as episodes:
        rows = list(csv.DictReader(episodes))
    policies = ("rule", *CHECKPOINTS)
    expected = {(course, str(seed), policy) for course, _, start in CONDITIONS
                for seed in range(start, start + SEED_COUNT) for policy in policies}
    actual = {(row["course"], row["seed"], row["policy"]) for row in rows}
    if actual != expected or len(rows) != len(expected):
        raise ValueError("Episodes are missing, duplicated, or outside the diagnosis splits.")

    columns = ("course", "duration_seconds", "policy", "completed", "total", "collision_le_30s",
               "collision_30_to_60s", "collision_gt_60s", "collision_lane_block", "collision_jump",
               "collision_slide", "median_collision_seconds", "min_collision_speed_mps",
               "max_collision_speed_mps")
    with (output / "summary.csv").open("w", encoding="utf-8", newline="") as summary:
        writer = csv.writer(summary)
        writer.writerow(columns)
        for course, seconds, _ in CONDITIONS:
            for policy in policies:
                runs = [row for row in rows if row["course"] == course and row["policy"] == policy]
                failures = [row for row in runs if row["outcome"] == "collision"]
                causes = Counter(row["collision_type"] for row in failures)
                ticks = [int(row["ticks"]) for row in failures]
                within_30 = sum(tick <= 30 * PHYSICS_TICKS_PER_SECOND for tick in ticks)
                within_60 = sum(tick <= 60 * PHYSICS_TICKS_PER_SECOND for tick in ticks)
                speeds = [float(row["speed_mps"]) for row in failures]
                writer.writerow((course, seconds, policy, len(runs) - len(failures), len(runs), within_30,
                                 within_60 - within_30, len(ticks) - within_60, causes["CHANGE_LANE"],
                                 causes["JUMP"], causes["SLIDE"],
                                 round(statistics.median(ticks) / PHYSICS_TICKS_PER_SECOND, 6) if ticks else "",
                                 min(speeds, default=""), max(speeds, default="")))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ARTIFACTS / "robustness-diagnosis")
    parser.add_argument("--summarize-only", action="store_true", help="Recompute the CSV summary without rerunning episodes.")
    args = parser.parse_args()
    if not args.summarize_only:
        evaluate(args.output)
    summarize(args.output)


if __name__ == "__main__":
    main()
