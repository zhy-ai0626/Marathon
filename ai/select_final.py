"""Select among the four locked action-efficiency checkpoints using validation only."""

import csv
from hashlib import sha256
import json
from pathlib import Path
import shutil
from statistics import mean

from dqn import load_policy
from runner import ROOT, Runner, java_command, run_episode


ARTIFACTS = ROOT / "ai" / "artifacts"
EXPERIMENT = ARTIFACTS / "final-action-efficiency"
REFERENCE = ARTIFACTS / "vertical-efficiency" / "reference" / "seed84" / "model.pt"
VALIDATION_SEEDS = range(71000, 71050)
ACTION_LIMITS = {"lane_changes": 21.49, "jump_actions": 9.06, "slide_actions": 8.22}
CANDIDATES = ("previous", "slide-0.12", "slide-0.16", "slide-0.24")


def validation_rank(summary):
    if summary["all_goals_met"]:
        return (1, -summary["total_actions"], -summary["lane_changes"])
    return (0, summary["completed"], -summary["worst_relative_overage"], -summary["total_actions"])


def file_hash(path):
    return sha256(path.read_bytes()).hexdigest()


def evaluate(runner, name, model_path):
    policy = load_policy(model_path)
    rows = []
    for seed in VALIDATION_SEEDS:
        result = run_episode(runner, seed, policy, course="MIXED_ACTIONS")
        rows.append({
            "candidate": name, "seed": seed, "completed": result["truncated"],
            "distance_m": result["distanceMeters"],
            **{key: result[key] for key in (*ACTION_LIMITS, "total_actions")},
        })
    return rows


def write_csv(path, rows):
    with path.open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)


def main():
    with (EXPERIMENT / "locked-validation-checkpoints.csv").open(encoding="utf-8") as file:
        locked = {row["candidate"]: row for row in csv.DictReader(file)}
    if set(locked) != set(CANDIDATES):
        raise ValueError("The validation manifest must contain the four locked checkpoints.")
    for entry in locked.values():
        if file_hash(ROOT / entry["model_path"]) != entry["sha256"]:
            raise ValueError(f"Checkpoint changed since it was locked: {entry['candidate']}")

    all_rows = []
    summaries = []
    with Runner(java_command()) as runner:
        reference_rows = evaluate(runner, "original_dqn", REFERENCE)
        reference_total = mean(row["total_actions"] for row in reference_rows)
        all_rows.extend(reference_rows)
        limits = {**ACTION_LIMITS, "total_actions": reference_total}
        for name in CANDIDATES:
            entry = locked[name]
            rows = evaluate(runner, name, ROOT / entry["model_path"])
            all_rows.extend(rows)
            completed = sum(row["completed"] for row in rows)
            counts = {key: mean(row[key] for row in rows) for key in limits}
            summaries.append({
                "candidate": name, "slide_cost": float(entry["slide_cost"]),
                "checkpoint_step": int(entry["checkpoint_step"]), "completed": completed,
                **counts,
                "all_goals_met": (
                    completed == len(VALIDATION_SEEDS)
                    and all(counts[key] <= limit for key, limit in ACTION_LIMITS.items())
                    and counts["total_actions"] < reference_total
                ),
                "worst_relative_overage": max(0.0, *(counts[key] / limit - 1 for key, limit in limits.items())),
            })
    picked = max(summaries, key=validation_rank)
    for summary in summaries:
        summary["selected"] = summary is picked
    write_csv(EXPERIMENT / "validation-results.csv", all_rows)
    write_csv(EXPERIMENT / "validation-summary.csv", summaries)

    entry = locked[picked["candidate"]]
    final = EXPERIMENT / "final"
    final.mkdir(exist_ok=True)
    selection_path = final / "selection.json"
    archived_selection = EXPERIMENT / "selection-using-73000-and-74000.json"
    if selection_path.is_file() and not archived_selection.exists():
        previous = json.loads(selection_path.read_text(encoding="utf-8"))
        if "main_test" in previous or "repeat_test" in previous:
            shutil.copy2(selection_path, archived_selection)
    model = final / "model.pt"
    if not model.is_file() or file_hash(model) != entry["sha256"]:
        staged = final / "model.pt.tmp"
        shutil.copy2(ROOT / entry["model_path"], staged)
        staged.replace(model)
    selection = {
        "candidate": picked["candidate"],
        "source_model": entry["model_path"],
        "final_model": str(model.relative_to(ROOT)),
        "sha256": entry["sha256"],
        "lane_cost": 0.24, "jump_cost": 0.08, "slide_cost": picked["slide_cost"],
        "checkpoint_step": picked["checkpoint_step"],
        "validation_seeds": [VALIDATION_SEEDS.start, VALIDATION_SEEDS.stop - 1],
        "selection_rule": (
            "Use only validation seeds 71000–71049. Prefer full validation acceptance, "
            "then fewer total actions. If no candidate passes, prefer more complete episodes, "
            "then smaller worst relative overage across action limits, then fewer total actions."
        ),
        "action_limits": ACTION_LIMITS,
        "validation_original_dqn_total_actions": reference_total,
        "validation_summary": picked,
    }
    staged_selection = final / "selection.json.tmp"
    staged_selection.write_text(json.dumps(selection, indent=2) + "\n", encoding="utf-8")
    staged_selection.replace(selection_path)
    print((EXPERIMENT / "validation-summary.csv").read_text(encoding="utf-8").strip())


if __name__ == "__main__":
    main()
