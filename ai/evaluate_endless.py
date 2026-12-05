"""Formal paired evaluation and trajectory diagnosis for Endless Mode policies."""

import argparse
import csv
import gzip
import hashlib
import json
import shutil
import statistics
from collections import Counter, defaultdict, deque
from pathlib import Path

from dqn import load_policy
from runner import JUMP, PHYSICS_TICKS_PER_SECOND, ROOT, Runner, java_command, mixed_rule_action, run_episode


ARTIFACTS = ROOT / "ai" / "artifacts"
CURRENT_MODEL = ARTIFACTS / "final-action-efficiency" / "final" / "model.pt"
CANDIDATE_A_MODEL = ARTIFACTS / "robustness-repair" / "A" / "model.pt"
DEFAULT_SEED_START = 80_000
DEFAULT_EPISODES = 100
DEFAULT_DURATION_SECONDS = 120
DEFAULT_DIFFICULTY = "MEDIUM"
TRACE_WINDOW = 15
SURVIVAL_30S_TICKS = 30 * PHYSICS_TICKS_PER_SECOND
TARGET_DISTANCE_M = 800.0
JUMP_APPROACH_WINDOW_M = 20.0


def file_record(path: Path) -> dict[str, str]:
    return {"model_path": str(path.resolve()), "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def parse_extra_models(items: list[str]) -> dict[str, Path]:
    extras = {}
    for item in items:
        if "=" not in item:
            raise ValueError(f"Expected NAME=PATH for --extra-model, got: {item}")
        name, raw_path = item.split("=", 1)
        name = name.strip()
        path = Path(raw_path.strip())
        if not name:
            raise ValueError(f"Empty policy name in --extra-model: {item}")
        if not path.is_file():
            raise FileNotFoundError(f"Checkpoint not found for {name}: {path}")
        extras[name] = path
    return extras


def classify_jump_failure(before_collision: list[dict], terminal_observation: dict,
                          unconsumed_jump_actions: int = 0) -> dict:
    """Classify why a JUMP collision happened from its pre-collision trajectory."""
    seen_steps = []
    jump_after_seeing = None
    for idx, step in enumerate(before_collision):
        obs = step["observation"]
        lane_idx = obs["lane"] + 1
        obs_types = obs.get("obstacleTypes") or []
        obs_dists = obs.get("obstacleDistances") or []
        if len(obs_types) == 3 and len(obs_dists) == 3 and obs_types[lane_idx] == "JUMP_OBSTACLE":
            gap = float(obs_dists[lane_idx])
            entry = (idx, step, gap)
            seen_steps.append(entry)
            if step["action"] == JUMP and jump_after_seeing is None:
                jump_after_seeing = entry

    term_y = float(terminal_observation.get("y", 0.0))
    if jump_after_seeing is not None:
        _, step, gap = jump_after_seeing
        obs = step["observation"]
        return {
            "bucket": "late_jump_or_unconsumed",
            "gap_at_jump": round(gap, 4),
            "speed_at_jump": round(float(obs["speed"]), 4),
            "y_at_jump": round(float(obs.get("y", 0.0)), 4),
            "sliding_at_jump": bool(obs.get("sliding", False)),
            "y_at_collision": round(term_y, 4),
            "unconsumed_jump_actions": int(unconsumed_jump_actions),
        }

    close_seen = [(idx, s, g) for idx, s, g in seen_steps if g <= JUMP_APPROACH_WINDOW_M]
    if close_seen:
        grounded_close = [item for item in close_seen if float(item[1]["observation"].get("y", 0.0)) <= 0.05]
        if grounded_close:
            _, step, gap = grounded_close[-1]
            return {
                "bucket": "no_jump_command",
                "last_seen_gap": round(gap, 4),
                "last_seen_action": int(step["action"]),
                "speed": round(float(step["observation"]["speed"]), 4),
                "y_at_collision": round(term_y, 4),
            }
        return {
            "bucket": "midair_or_landing",
            "last_seen_gap": round(close_seen[-1][2], 4),
            "y_at_collision": round(term_y, 4),
        }

    airborne_recent = term_y > 0.05 or any(
        float(s["observation"].get("y", 0.0)) > 0.05 for s in before_collision[-2:]
    )
    if airborne_recent:
        return {
            "bucket": "midair_or_landing",
            "last_seen_gap": None,
            "y_at_collision": round(term_y, 4),
        }

    last_obs = before_collision[-1]["observation"] if before_collision else terminal_observation
    return {
        "bucket": "unseen_obstacle",
        "last_lane": int(last_obs.get("lane", 0)),
        "last_obstacle_types": last_obs.get("obstacleTypes"),
        "last_obstacle_distances": last_obs.get("obstacleDistances"),
        "y_at_collision": round(term_y, 4),
    }


def summarize_episodes(rows: list[dict], policy_order: list[str]) -> list[dict]:
    summaries = []
    for policy in policy_order:
        runs = [r for r in rows if r["policy"] == policy]
        if not runs:
            continue
        episodes = len(runs)
        distances = [float(r["distance_m"]) for r in runs]
        scores = [int(r["score"]) for r in runs]
        survived_30s = sum(int(r["survived_30s"]) for r in runs)
        reached_800m = sum(int(r["reached_800m"]) for r in runs)
        completed_full = sum(1 for r in runs if r["outcome"] == "timeout")
        total_actions = sum(int(r["total_actions"]) for r in runs)
        total_minutes = sum(int(r["physics_ticks"]) for r in runs) / (60 * PHYSICS_TICKS_PER_SECOND)
        causes = Counter(r["collision_type"] for r in runs if r["outcome"] == "collision")
        other_causes = sum(
            count for kind, count in causes.items()
            if kind not in ("JUMP", "SLIDE", "CHANGE_LANE", "CONTAINER")
        )
        summaries.append({
            "policy": policy,
            "episodes": episodes,
            "mean_distance_m": round(statistics.mean(distances), 3),
            "median_distance_m": round(statistics.median(distances), 3),
            "max_distance_m": round(max(distances), 3),
            "mean_score": round(statistics.mean(scores), 2),
            "survived_30s": survived_30s,
            "survived_30s_rate": round(survived_30s / episodes, 4),
            "reached_800m": reached_800m,
            "reached_800m_rate": round(reached_800m / episodes, 4),
            "completed_full": completed_full,
            "mean_total_actions": round(total_actions / episodes, 3),
            "actions_per_minute": round(total_actions / total_minutes, 3) if total_minutes else 0.0,
            "collision_jump": causes.get("JUMP", 0),
            "collision_slide": causes.get("SLIDE", 0),
            "collision_change_lane": causes.get("CHANGE_LANE", 0),
            "collision_container": causes.get("CONTAINER", 0),
            "collision_other": other_causes,
        })
    return summaries


def evaluate(output: Path, seed_start: int, episodes: int, duration_seconds: int,
             difficulty: str, checkpoints: dict[str, Path], force: bool = False) -> dict:
    if output.exists():
        if not force:
            raise FileExistsError(f"Output directory already exists: {output}")
        shutil.rmtree(output)

    records = {name: file_record(path) for name, path in checkpoints.items()}
    policies = {"rule": mixed_rule_action, **{name: load_policy(path) for name, path in checkpoints.items()}}
    policy_order = list(policies.keys())

    replays_dir = output / "replays"
    replays_dir.mkdir(parents=True, exist_ok=True)
    manifest = {
        "course": "ENDLESS",
        "difficulty": difficulty,
        "duration_seconds": duration_seconds,
        "seed_start": seed_start,
        "episodes": episodes,
        "policies": policy_order,
        "checkpoints": records,
    }
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    episode_rows = []
    diagnosis_buckets: dict[str, dict[str, list[dict]]] = {
        name: defaultdict(list) for name in policy_order
    }
    collision_counts: dict[str, Counter] = {name: Counter() for name in policy_order}
    best_dqn: dict[str, tuple[float, int, str]] = {}
    saved_failure_keys: set[tuple[str, str, str | None]] = set()

    with (
        Runner(java_command()) as runner,
        gzip.open(output / "decisions.jsonl.gz", "wt", encoding="utf-8") as decisions_file,
    ):
        for idx, seed in enumerate(range(seed_start, seed_start + episodes), start=1):
            for name, policy in policies.items():
                recent = deque(maxlen=TRACE_WINDOW)

                def trace(step):
                    recent.append(step)

                result = run_episode(
                    runner, seed, policy, course="ENDLESS",
                    duration_seconds=duration_seconds, five_actions=True,
                    difficulty=difficulty, decision_trace=trace,
                )
                ticks = int(result["physicsTicks"])
                distance = float(result["distanceMeters"])
                outcome = "collision" if result["terminated"] else "timeout"
                collision_type = result.get("collisionType") or ""
                obs = result["observation"]

                row = {
                    "seed": seed,
                    "policy": name,
                    "difficulty": difficulty,
                    "duration_seconds": duration_seconds,
                    "outcome": outcome,
                    "physics_ticks": ticks,
                    "elapsed_seconds": round(ticks / PHYSICS_TICKS_PER_SECOND, 4),
                    "distance_m": round(distance, 3),
                    "score": int(result.get("score", 0)),
                    "survived_30s": int(ticks >= SURVIVAL_30S_TICKS),
                    "reached_800m": int(distance >= TARGET_DISTANCE_M),
                    "end_speed_mps": round(float(obs["speed"]), 4),
                    "collision_type": collision_type,
                    "lane_changes": int(result["lane_changes"]),
                    "jump_actions": int(result["jump_actions"]),
                    "slide_actions": int(result["slide_actions"]),
                    "jump_starts": int(result["jump_starts"]),
                    "slide_starts": int(result["slide_starts"]),
                    "slide_extensions": int(result["slide_extensions"]),
                    "unconsumed_jump_actions": int(result["unconsumed_jump_actions"]),
                    "unconsumed_slide_actions": int(result["unconsumed_slide_actions"]),
                    "total_actions": int(result["total_actions"]),
                    "ignored_edge_actions": int(result["ignored_edge_actions"]),
                }
                episode_rows.append(row)

                replay_text = None
                if seed == seed_start:
                    replay_text = runner.replay()
                    (replays_dir / f"{seed}-{name}.replay.json").write_text(replay_text + "\n", encoding="utf-8")

                if name != "rule":
                    prev_best = best_dqn.get(name)
                    if prev_best is None or distance > prev_best[0]:
                        if replay_text is None:
                            replay_text = runner.replay()
                        best_dqn[name] = (distance, seed, replay_text)

                if result["terminated"]:
                    collision_counts[name][collision_type] += 1
                    before = list(recent)
                    jump_diag = None
                    if collision_type == "JUMP":
                        jump_diag = classify_jump_failure(
                            before, obs, unconsumed_jump_actions=row["unconsumed_jump_actions"]
                        )
                        diagnosis_buckets[name][jump_diag["bucket"]].append({
                            "seed": seed,
                            "ticks": ticks,
                            "elapsed_seconds": row["elapsed_seconds"],
                            "distance_m": row["distance_m"],
                            "end_speed_mps": row["end_speed_mps"],
                            **jump_diag,
                            "tail_steps": before[-5:],
                        })

                    decisions_file.write(json.dumps({
                        "seed": seed,
                        "policy": name,
                        "distance_m": row["distance_m"],
                        "physics_ticks": ticks,
                        "elapsed_seconds": row["elapsed_seconds"],
                        "collision_type": collision_type,
                        "jump_diagnosis": jump_diag,
                        "terminal_observation": obs,
                        "before_collision": before,
                    }, separators=(",", ":")) + "\n")

                    if name != "rule":
                        bucket = jump_diag["bucket"] if jump_diag is not None else None
                        fail_key = (name, collision_type, bucket)
                        if fail_key not in saved_failure_keys:
                            if replay_text is None:
                                replay_text = runner.replay()
                            suffix = f"-{bucket}" if bucket else ""
                            fname = f"fail-{name}-{collision_type.lower()}{suffix}-{seed}.replay.json"
                            (replays_dir / fname).write_text(replay_text + "\n", encoding="utf-8")
                            saved_failure_keys.add(fail_key)

            if idx % 20 == 0 or idx == episodes:
                print(f"Evaluated {idx}/{episodes} seeds", flush=True)

    for name, (dist, seed, replay_text) in best_dqn.items():
        (replays_dir / f"best-{name}-{seed}.replay.json").write_text(replay_text + "\n", encoding="utf-8")

    if records != {name: file_record(path) for name, path in checkpoints.items()}:
        raise ValueError("A frozen checkpoint changed during evaluation.")

    episode_fields = list(episode_rows[0].keys())
    with (output / "episodes.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=episode_fields)
        writer.writeheader()
        writer.writerows(episode_rows)

    summary_rows = summarize_episodes(episode_rows, policy_order)
    with (output / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=list(summary_rows[0].keys()))
        writer.writeheader()
        writer.writerows(summary_rows)

    diagnosis = {"policies": {}}
    for name in policy_order:
        buckets = diagnosis_buckets[name]
        jump_total = sum(len(items) for items in buckets.values())
        bucket_summary = {}
        for bucket, items in buckets.items():
            gaps = [item["gap_at_jump"] for item in items if "gap_at_jump" in item]
            bucket_summary[bucket] = {
                "count": len(items),
                "mean_gap_at_jump": round(statistics.mean(gaps), 4) if gaps else None,
                "median_gap_at_jump": round(statistics.median(gaps), 4) if gaps else None,
                "samples": [
                    {k: v for k, v in item.items() if k != "tail_steps"}
                    for item in items[:5]
                ],
            }
        diagnosis["policies"][name] = {
            "collision_counts": dict(collision_counts[name]),
            "jump_collision_total": jump_total,
            "jump_buckets": bucket_summary,
        }
    (output / "diagnosis.json").write_text(json.dumps(diagnosis, indent=2) + "\n", encoding="utf-8")

    for row in summary_rows:
        print(
            f"{row['policy']:14s} mean={row['mean_distance_m']:7.2f} m  "
            f"median={row['median_distance_m']:7.2f} m  "
            f"30s={row['survived_30s']}/{row['episodes']}  "
            f"800m={row['reached_800m']}/{row['episodes']}  "
            f"collisions(J/S/L/C)={row['collision_jump']}/{row['collision_slide']}/"
            f"{row['collision_change_lane']}/{row['collision_container']}",
            flush=True,
        )
    return {"summary": summary_rows, "diagnosis": diagnosis}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--seed-start", type=int, default=DEFAULT_SEED_START)
    parser.add_argument("--episodes", type=int, default=DEFAULT_EPISODES)
    parser.add_argument("--duration-seconds", type=int, default=DEFAULT_DURATION_SECONDS)
    parser.add_argument("--difficulty", choices=("EASY", "MEDIUM", "HARD"), default=DEFAULT_DIFFICULTY)
    parser.add_argument("--current-model", type=Path, default=CURRENT_MODEL)
    parser.add_argument("--candidate-a-model", type=Path, default=CANDIDATE_A_MODEL)
    parser.add_argument("--skip-candidate-a", action="store_true")
    parser.add_argument("--extra-model", action="append", default=[], metavar="NAME=PATH")
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()

    checkpoints = {"current_final": args.current_model}
    if not args.skip_candidate_a:
        checkpoints["candidate_a"] = args.candidate_a_model
    checkpoints.update(parse_extra_models(args.extra_model))
    for name, path in checkpoints.items():
        if not path.is_file():
            parser.error(f"Checkpoint does not exist for {name}: {path}")

    evaluate(
        args.output,
        seed_start=args.seed_start,
        episodes=args.episodes,
        duration_seconds=args.duration_seconds,
        difficulty=args.difficulty,
        checkpoints=checkpoints,
        force=args.force,
    )


if __name__ == "__main__":
    main()
