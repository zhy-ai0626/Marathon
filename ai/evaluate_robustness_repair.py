"""Rank repair candidates on validation runs and measure the locked selection once."""

import argparse
import csv
import hashlib
import json
from dataclasses import dataclass
from pathlib import Path
from statistics import mean

from dqn import load_policy
from runner import PHYSICS_TICKS_PER_SECOND, ROOT, Runner, java_command, mixed_rule_action, rule_action, run_episode


ARTIFACTS = ROOT / "ai" / "artifacts"
REFERENCE_MODEL = ARTIFACTS / "vertical-efficiency" / "reference" / "seed84" / "model.pt"
CURRENT_MODEL = ARTIFACTS / "final-action-efficiency" / "final" / "model.pt"
ACTION_LIMIT = 55.87
ACTION_FIELDS = ("lane_changes", "jump_actions", "slide_actions", "total_actions", "ignored_edge_actions")


@dataclass(frozen=True)
class Condition:
    key: str
    course: str
    duration_seconds: int
    seed_start: int
    episodes: int
    minimum_percent: int | None = None

    @property
    def seeds(self):
        return range(self.seed_start, self.seed_start + self.episodes)

    @property
    def required_completions(self):
        if self.minimum_percent is None:
            return None
        return (self.minimum_percent * self.episodes + 99) // 100


VALIDATION_CONDITIONS = (
    Condition("mixed_30", "MIXED_ACTIONS", 30, 71100, 50, 100),
    Condition("mixed_120", "MIXED_ACTIONS", 120, 71200, 50, 95),
    Condition("lane_blocks", "LANE_BLOCKS", 30, 71300, 50, 90),
)
TEST_CONDITIONS = (
    Condition("mixed_30", "MIXED_ACTIONS", 30, 75000, 100, 100),
    Condition("mixed_120", "MIXED_ACTIONS", 120, 76000, 100, 95),
    Condition("lane_blocks", "LANE_BLOCKS", 30, 77000, 100, 90),
    Condition("lane_weave", "LANE_WEAVE", 30, 78000, 100),
)


def evaluate_condition(runner, condition, policies):
    rows = []
    for seed in condition.seeds:
        for name, policy in policies.items():
            result = run_episode(runner, seed, policy, condition.course,
                                 duration_seconds=condition.duration_seconds, five_actions=True)
            rows.append({
                "condition": condition.key, "course": condition.course,
                "duration_seconds": condition.duration_seconds, "seed": seed, "policy": name,
                "completed": int(result["truncated"]), "physics_ticks": result["physicsTicks"],
                "distance_m": result["distanceMeters"], "collision_type": result.get("collisionType"),
                **{field: result[field] for field in ACTION_FIELDS},
            })
    return rows


def summarize_condition(condition, rows, policy):
    runs = [row for row in rows if row["policy"] == policy and row["condition"] == condition.key]
    if sorted(int(row["seed"]) for row in runs) != list(condition.seeds):
        raise ValueError(f"Unexpected seeds for {policy} on {condition.key}")
    completed = sum(int(row["completed"]) for row in runs)
    required = condition.required_completions
    total_minutes = sum(int(row["physics_ticks"]) for row in runs) / (60 * PHYSICS_TICKS_PER_SECOND)
    totals = sum(int(row["total_actions"]) for row in runs)
    return {
        "condition": condition.key, "course": condition.course, "duration_seconds": condition.duration_seconds,
        "seed_start": condition.seeds.start, "seed_end": condition.seeds.stop - 1, "policy": policy,
        "completed": completed, "episodes": condition.episodes, "stability_required": required,
        "stability_pass": completed >= required if required is not None else None,
        "mean_distance_m": mean(float(row["distance_m"]) for row in runs),
        **{f"mean_{field}": mean(int(row[field]) for row in runs) for field in ACTION_FIELDS},
        "actions_per_minute": totals / total_minutes,
        "efficiency_pass": totals / len(runs) < ACTION_LIMIT if condition.key == "mixed_30" else None,
    }


def passes_stability(summaries):
    return all(summaries[condition.key]["stability_pass"] for condition in VALIDATION_CONDITIONS)


def validation_rank(summaries):
    mean_actions = summaries["mixed_30"]["mean_total_actions"]
    if passes_stability(summaries):
        return (True, -mean_actions)
    shortfalls = [max(0, row["stability_required"] - row["completed"]) / row["episodes"]
                  for row in (summaries[condition.key] for condition in VALIDATION_CONDITIONS)]
    return (False, -max(shortfalls), -sum(shortfalls), -mean_actions)


def file_record(path):
    return {"model_path": str(path.resolve()), "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def write_csv(path, rows):
    with path.open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)


def read_csv(path):
    with path.open(newline="", encoding="utf-8") as file:
        return list(csv.DictReader(file))


def record_candidate(output, candidate, checkpoint, rows):
    """Persist the frozen checkpoint and its existing validation episodes."""
    output.mkdir(parents=True, exist_ok=True)
    groups, _ = prior_validation(output)
    if candidate not in ("A", "B", "C") or candidate in groups:
        raise ValueError(f"Invalid or already validated candidate: {candidate}")
    if candidate == "C" and (not {"A", "B"} <= groups.keys() or any(map(passes_stability, groups.values()))):
        raise ValueError("C is only eligible after both A and B miss a stability floor.")
    for condition in VALIDATION_CONDITIONS:
        summarize_condition(condition, rows, candidate)
    receipt = file_record(checkpoint)
    write_csv(output / f"{candidate}-episodes.csv", rows)
    write_json(output / f"{candidate}-checkpoint.json", receipt)


def prior_validation(output):
    groups, receipts = {}, {}
    for name in ("A", "B", "C"):
        receipt_path = output / f"{name}-checkpoint.json"
        if receipt_path.is_file():
            receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
            if file_record(Path(receipt["model_path"])) != receipt:
                raise ValueError(f"Validated checkpoint changed: {name}")
            rows = read_csv(output / f"{name}-episodes.csv")
            groups[name] = {condition.key: summarize_condition(condition, rows, name)
                            for condition in VALIDATION_CONDITIONS}
            receipts[name] = receipt
    return groups, receipts


def select(output):
    groups, receipts = prior_validation(output)
    if not {"A", "B"} <= groups.keys():
        print("A and B must both be validated before selection.", flush=True)
        return None
    eligible = [name for name in groups if passes_stability(groups[name])]
    selected = (max(eligible or groups, key=lambda name: validation_rank(groups[name]))
                if eligible or "C" in groups else None)
    write_csv(output / "summary.csv", [
        {**row, "candidate_stability_pass": passes_stability(group), "selected": name == selected}
        for name, group in groups.items() for row in group.values()
    ])
    if selected is None:
        print("A and B missed the stability floors. Validate C before selection.", flush=True)
        return None
    write_json(output / "selection.json", {
        "selected": selected, **receipts[selected], "validation_stability_pass": bool(eligible),
        "rule": ("Among stability passes, prefer fewer mixed_30 total actions. If no candidate passes, "
                 "prefer the smallest maximum completion-rate shortfall, then the smallest sum of shortfalls, "
                 "then fewer mixed_30 total actions. Exact ties keep candidate order A, B, C."),
        "validation_results": groups[selected],
    })
    print(f"Selected {selected}", flush=True)
    return selected


def test(output, validation, current_model):
    selection = json.loads((validation / "selection.json").read_text(encoding="utf-8"))
    new_model = Path(selection["model_path"])
    if file_record(new_model)["sha256"] != selection["sha256"]:
        raise ValueError("The selected checkpoint has changed.")
    checkpoints = {"original": REFERENCE_MODEL, "current": current_model, "new": new_model}
    records = {name: file_record(path) for name, path in checkpoints.items()}
    output.mkdir(parents=True, exist_ok=False)
    policies = {name: load_policy(path) for name, path in checkpoints.items()}
    write_json(output / "manifest.json", {"candidate": selection["selected"], "checkpoints": records})
    episodes, summaries = [], []
    with Runner(java_command()) as runner:
        for condition in TEST_CONDITIONS:
            rule = mixed_rule_action if condition.course == "MIXED_ACTIONS" else rule_action
            runners = {"rule": rule, **policies}
            rows = evaluate_condition(runner, condition, runners)
            episodes.extend(rows)
            summaries.extend(summarize_condition(condition, rows, name) for name in runners)
            write_csv(output / f"{condition.key}-episodes.csv", rows)
            print(f"Test measured {condition.key}", flush=True)

    if records != {name: file_record(path) for name, path in checkpoints.items()}:
        raise ValueError("A checkpoint changed during the test.")
    write_csv(output / "episodes.csv", episodes)
    write_csv(output / "summary.csv", summaries)
    new = {row["condition"]: row for row in summaries if row["policy"] == "new"}
    write_json(output / "result.json", {"candidate": selection["selected"], "checkpoints": records,
                                       "new_stability_pass": passes_stability(new),
                                       "new_efficiency_pass": new["mixed_30"]["efficiency_pass"]})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    selector = commands.add_parser("select", help="Rank recorded validation episodes without rerunning them.")
    selector.add_argument("--validation", type=Path, required=True)
    holdout = commands.add_parser("test")
    holdout.add_argument("--validation", type=Path, required=True)
    holdout.add_argument("--current-model", type=Path, default=CURRENT_MODEL)
    holdout.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.command == "test":
        test(args.output, args.validation, args.current_model)
    else:
        select(args.validation)


if __name__ == "__main__":
    main()
