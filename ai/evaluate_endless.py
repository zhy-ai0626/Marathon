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
from runner import (
    JUMP,
    LEFT,
    PHYSICS_TICKS_PER_SECOND,
    RIGHT,
    ROOT,
    Runner,
    greedy_rule_action,
    java_command,
    mixed_rule_action,
    run_episode,
)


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
LANE_BLOCK_APPROACH_WINDOW_M = 25.0
LANE_BLOCK_SWITCH_WINDOW_M = 30.0
LANE_BLOCK_SEEN_STEPS = 3
LANE_BLOCK_SWITCH_STEPS = 5
LANE_BLOCK_OSCILLATION_STEPS = 10
PICKUP_TYPES = ("MAGNET", "ENERGY_DRINK", "TREADMILL", "REVIVAL_CAPSULE", "RANDOM_ITEM")
GREEDY_DEATH_WINDOW_TICKS = PHYSICS_TICKS_PER_SECOND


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


def _sees_lane_block(obs: dict, lane: int, max_dist: float) -> bool:
    obs_types = obs.get("obstacleTypes") or []
    obs_dists = obs.get("obstacleDistances") or []
    lane_idx = lane + 1
    if len(obs_types) != 3 or len(obs_dists) != 3 or not 0 <= lane_idx < 3:
        return False
    return obs_types[lane_idx] == "LANE_BLOCK" and float(obs_dists[lane_idx]) <= max_dist


def classify_lane_block_failure(before_collision: list[dict], terminal_observation: dict,
                                collision_type: str = "CHANGE_LANE") -> dict:
    """Classify why a CHANGE_LANE or CONTAINER collision happened from its pre-collision trajectory."""
    term_lane = int(terminal_observation.get("lane", 0))
    term_x = float(terminal_observation.get("x", term_lane * 4.0))
    check_lanes = {term_lane}
    if before_collision:
        prev_lane = int(before_collision[-1]["observation"]["lane"])
        if prev_lane != term_lane and abs(term_x - prev_lane * 4.0) <= 2.5:
            check_lanes.add(prev_lane)

    last_obs = before_collision[-1]["observation"] if before_collision else terminal_observation
    seen_window = before_collision[-LANE_BLOCK_SEEN_STEPS:]
    if not any(
        _sees_lane_block(step["observation"], lane, LANE_BLOCK_APPROACH_WINDOW_M)
        for step in seen_window
        for lane in check_lanes
    ):
        return {
            "bucket": "unseen_block",
            "collision_type": collision_type,
            "seen_at_terminal": any(
                _sees_lane_block(terminal_observation, lane, LANE_BLOCK_APPROACH_WINDOW_M)
                for lane in check_lanes
            ),
            "term_lane": term_lane,
            "term_x": round(term_x, 4),
            "last_lane": int(last_obs.get("lane", 0)),
            "last_obstacle_types": last_obs.get("obstacleTypes"),
            "last_obstacle_distances": [round(float(d), 3) for d in (last_obs.get("obstacleDistances") or [])],
            "speed": round(float(last_obs.get("speed", 0.0)), 4),
        }

    recent = before_collision[-LANE_BLOCK_OSCILLATION_STEPS:]
    deltas = [
        int(s["next_observation"]["lane"]) - int(s["observation"]["lane"])
        for s in recent
        if int(s["next_observation"]["lane"]) != int(s["observation"]["lane"])
    ]
    if any(a * b < 0 for a, b in zip(deltas, deltas[1:])):
        raw_lanes = [int(s["observation"]["lane"]) for s in recent] + [term_lane]
        lane_sequence = []
        for lane in raw_lanes:
            if not lane_sequence or lane_sequence[-1] != lane:
                lane_sequence.append(lane)
        return {
            "bucket": "oscillation",
            "collision_type": collision_type,
            "deltas": deltas,
            "lane_sequence": lane_sequence,
            "term_lane": term_lane,
            "last_obstacle_types": last_obs.get("obstacleTypes"),
            "last_obstacle_distances": [round(float(d), 3) for d in (last_obs.get("obstacleDistances") or [])],
            "speed": round(float(last_obs.get("speed", 0.0)), 4),
        }

    for step in reversed(before_collision[-LANE_BLOCK_SWITCH_STEPS:]):
        from_lane = int(step["observation"]["lane"])
        to_lane = int(step["next_observation"]["lane"])
        if to_lane == term_lane and from_lane != term_lane:
            if _sees_lane_block(step["observation"], term_lane, LANE_BLOCK_SWITCH_WINDOW_M):
                src_idx = from_lane + 1
                dst_idx = term_lane + 1
                obs_at_switch = step["observation"]
                return {
                    "bucket": "switched_into_block",
                    "collision_type": collision_type,
                    "from_lane": from_lane,
                    "to_lane": term_lane,
                    "target_gap_at_switch": round(float(obs_at_switch["obstacleDistances"][dst_idx]), 4),
                    "source_gap_at_switch": round(float(obs_at_switch["obstacleDistances"][src_idx]), 4),
                    "source_type_at_switch": obs_at_switch["obstacleTypes"][src_idx],
                    "speed": round(float(obs_at_switch.get("speed", 0.0)), 4),
                }
            break

    last_seen_gap = None
    for step in reversed(seen_window):
        matching_gaps = [
            float(step["observation"]["obstacleDistances"][lane + 1])
            for lane in check_lanes
            if _sees_lane_block(step["observation"], lane, LANE_BLOCK_APPROACH_WINDOW_M)
        ]
        if matching_gaps:
            last_seen_gap = min(matching_gaps)
            break

    attempted_switch = any(int(s["action"]) in (LEFT, RIGHT) for s in seen_window)
    last_types = last_obs.get("obstacleTypes") or []
    last_dists = last_obs.get("obstacleDistances") or []
    all_three_lanes_blocked = (
        len(last_types) == 3
        and len(last_dists) == 3
        and all(
            last_types[i] == "LANE_BLOCK" and float(last_dists[i]) <= LANE_BLOCK_APPROACH_WINDOW_M
            for i in range(3)
        )
    )
    return {
        "bucket": "late_or_no_switch",
        "collision_type": collision_type,
        "last_lane": int(last_obs.get("lane", 0)),
        "term_lane": term_lane,
        "last_seen_gap": round(last_seen_gap, 4) if last_seen_gap is not None else None,
        "attempted_switch": attempted_switch,
        "all_three_lanes_blocked": all_three_lanes_blocked,
        "last_obstacle_types": last_obs.get("obstacleTypes"),
        "last_obstacle_distances": [round(float(d), 3) for d in (last_obs.get("obstacleDistances") or [])],
        "speed": round(float(last_obs.get("speed", 0.0)), 4),
    }


def classify_greedy_death(before_collision: list[dict], collision_tick: int,
                          terminal_pickups: dict | None) -> tuple[bool, str | None]:
    """Return (True, reason) if player collected an item or made a coin-seeking lane switch <=1s before crash."""
    if not before_collision:
        return False, None
    cutoff_tick = collision_tick - GREEDY_DEATH_WINDOW_TICKS
    window = [s for s in before_collision if int(s.get("next_tick", s["tick"])) >= cutoff_tick]
    if not window:
        return False, None

    prior = [s for s in before_collision if s not in window]
    if prior and prior[-1].get("pickups") is not None:
        baseline_pickups = prior[-1]["pickups"]
    elif collision_tick <= GREEDY_DEATH_WINDOW_TICKS + 6:
        baseline_pickups = {kind: 0 for kind in PICKUP_TYPES}
    else:
        baseline_pickups = window[0].get("pickups") or {}
    end_pickups = terminal_pickups if terminal_pickups is not None else (window[-1].get("pickups") or {})
    if any(int(end_pickups.get(kind, 0)) > int(baseline_pickups.get(kind, 0)) for kind in PICKUP_TYPES):
        return True, "picked_up_item_within_1s"

    for step in window:
        obs = step["observation"]
        from_lane = int(obs["lane"])
        to_lane = int(step["next_observation"]["lane"])
        if to_lane == from_lane:
            continue
        from_idx = from_lane + 1
        to_idx = to_lane + 1
        speed = float(obs["speed"])
        obs_dists = obs.get("obstacleDistances") or [60.0, 60.0, 60.0]
        if float(obs_dists[from_idx]) <= speed * 0.65:
            continue
        pickups = obs.get("pickups")
        if pickups is None:
            continue
        counts = pickups.get("coinCounts30m") or [0, 0, 0]
        coin_dists = pickups.get("coinDistances") or [60.0, 60.0, 60.0]
        item_dists = pickups.get("itemDistances") or [60.0, 60.0, 60.0]
        better_coins = int(counts[to_idx]) > int(counts[from_idx])
        closer_coin = float(coin_dists[to_idx]) < float(coin_dists[from_idx]) and float(coin_dists[to_idx]) < 30.0
        closer_item = float(item_dists[to_idx]) < float(item_dists[from_idx]) and float(item_dists[to_idx]) < 40.0
        if better_coins or closer_coin or closer_item:
            return True, "switched_for_coin_or_item"

    return False, None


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
        total_coins = sum(int(r.get("coins", 0)) for r in runs)
        total_distance = sum(distances)
        greedy_deaths = sum(int(r.get("greedy_deaths", 0)) for r in runs)
        total_revives = sum(int(r.get("revives", 0)) for r in runs)
        pickup_totals = {
            f"mean_pickups_{kind.lower()}": round(
                sum(int(r.get(f"pickups_{kind.lower()}", 0)) for r in runs) / episodes, 4
            )
            for kind in PICKUP_TYPES
        }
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
            "mean_coins": round(total_coins / episodes, 3),
            "coins_per_100m": round(total_coins * 100.0 / total_distance, 3) if total_distance else 0.0,
            **pickup_totals,
            "greedy_deaths": greedy_deaths,
            "greedy_death_rate": round(greedy_deaths / episodes, 4),
            "total_revives": total_revives,
            "mean_revives": round(total_revives / episodes, 4),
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
             difficulty: str, checkpoints: dict[str, Path], force: bool = False,
             include_rule: bool = True, include_greedy_rule: bool = False,
             pickup_obs: bool = True) -> dict:
    if output.exists():
        if not force:
            raise FileExistsError(f"Output directory already exists: {output}")
        shutil.rmtree(output)

    records = {name: file_record(path) for name, path in checkpoints.items()}
    policies = {}
    if include_rule:
        policies["rule"] = mixed_rule_action
    if include_greedy_rule:
        policies["rule_greedy"] = greedy_rule_action
    policies.update({name: load_policy(path) for name, path in checkpoints.items()})
    policy_order = list(policies.keys())

    replays_dir = output / "replays"
    replays_dir.mkdir(parents=True, exist_ok=True)
    manifest = {
        "course": "ENDLESS",
        "difficulty": difficulty,
        "duration_seconds": duration_seconds,
        "seed_start": seed_start,
        "episodes": episodes,
        "pickup_obs": pickup_obs,
        "policies": policy_order,
        "checkpoints": records,
    }
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    episode_rows = []
    diagnosis_buckets: dict[str, dict[str, list[dict]]] = {
        name: defaultdict(list) for name in policy_order
    }
    lane_block_buckets: dict[str, dict[str, list[dict]]] = {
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
                    difficulty=difficulty, pickup_obs=pickup_obs, decision_trace=trace,
                )
                ticks = int(result["physicsTicks"])
                distance = float(result["distanceMeters"])
                outcome = "collision" if result["terminated"] else "timeout"
                collision_type = result.get("collisionType") or ""
                obs = result["observation"]
                coins_earned = int(result.get("runCoinsEarned", 0))
                pickups_map = result.get("pickups") or {}
                before = list(recent)
                greedy_death, greedy_reason = (
                    classify_greedy_death(before, ticks, pickups_map)
                    if result["terminated"] else (False, None)
                )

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
                    "coins": coins_earned,
                    "coins_per_100m": round(coins_earned * 100.0 / distance, 3) if distance > 0 else 0.0,
                    **{f"pickups_{kind.lower()}": int(pickups_map.get(kind, 0)) for kind in PICKUP_TYPES},
                    "greedy_deaths": int(greedy_death),
                    "revives": int(result.get("revives", 0)),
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

                if name not in ("rule", "rule_greedy"):
                    prev_best = best_dqn.get(name)
                    if prev_best is None or distance > prev_best[0]:
                        if replay_text is None:
                            replay_text = runner.replay()
                        best_dqn[name] = (distance, seed, replay_text)

                if result["terminated"]:
                    collision_counts[name][collision_type] += 1
                    jump_diag = None
                    lane_block_diag = None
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
                    elif collision_type in ("CHANGE_LANE", "CONTAINER"):
                        lane_block_diag = classify_lane_block_failure(
                            before, obs, collision_type=collision_type
                        )
                        lane_block_buckets[name][lane_block_diag["bucket"]].append({
                            "seed": seed,
                            "ticks": ticks,
                            "elapsed_seconds": row["elapsed_seconds"],
                            "distance_m": row["distance_m"],
                            "end_speed_mps": row["end_speed_mps"],
                            **lane_block_diag,
                            "tail_steps": before[-5:],
                        })

                    decisions_file.write(json.dumps({
                        "seed": seed,
                        "policy": name,
                        "distance_m": row["distance_m"],
                        "physics_ticks": ticks,
                        "elapsed_seconds": row["elapsed_seconds"],
                        "collision_type": collision_type,
                        "greedy_death": greedy_death,
                        "greedy_death_reason": greedy_reason,
                        "jump_diagnosis": jump_diag,
                        "lane_block_diagnosis": lane_block_diag,
                        "terminal_observation": obs,
                        "before_collision": before,
                    }, separators=(",", ":")) + "\n")

                    if name not in ("rule", "rule_greedy"):
                        bucket = (
                            jump_diag["bucket"] if jump_diag is not None
                            else (lane_block_diag["bucket"] if lane_block_diag is not None else None)
                        )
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
        lb_buckets = lane_block_buckets[name]
        lb_total = sum(len(items) for items in lb_buckets.values())
        lb_summary = {}
        for bucket, items in lb_buckets.items():
            entry = {
                "count": len(items),
                "by_collision_type": dict(Counter(item["collision_type"] for item in items)),
            }
            if any("all_three_lanes_blocked" in item for item in items):
                entry["all_three_lanes_blocked_count"] = sum(1 for item in items if item.get("all_three_lanes_blocked"))
            if any("attempted_switch" in item for item in items):
                entry["attempted_switch_count"] = sum(1 for item in items if item.get("attempted_switch"))
            entry["samples"] = [
                {k: v for k, v in item.items() if k != "tail_steps"}
                for item in items[:8]
            ]
            lb_summary[bucket] = entry
        diagnosis["policies"][name] = {
            "collision_counts": dict(collision_counts[name]),
            "jump_collision_total": jump_total,
            "jump_buckets": bucket_summary,
            "lane_block_collision_total": lb_total,
            "lane_block_buckets": lb_summary,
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
    parser.add_argument("--skip-current", action="store_true")
    parser.add_argument("--skip-candidate-a", action="store_true")
    parser.add_argument("--skip-rule", action="store_true")
    parser.add_argument("--include-greedy-rule", action="store_true")
    parser.add_argument("--no-pickup-obs", action="store_true")
    parser.add_argument("--extra-model", action="append", default=[], metavar="NAME=PATH")
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()

    checkpoints = {}
    if not args.skip_current:
        checkpoints["current_final"] = args.current_model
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
        include_rule=not args.skip_rule,
        include_greedy_rule=args.include_greedy_rule,
        pickup_obs=not args.no_pickup_obs,
    )


if __name__ == "__main__":
    main()
