"""Start the Java training environment and compare runner policies."""

import argparse
import csv
import json
import os
import random
import statistics
import subprocess
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
KEEP, LEFT, RIGHT, JUMP, SLIDE = range(5)
BASELINE_SEED_START = 10_000
TEST_SEED_START = 30_000
WEAVE_TEST_SEED_START = 52_000
MIXED_TEST_SEED_START = 72_000
COURSES = ("LANE_BLOCKS", "LANE_WEAVE", "MIXED_ACTIONS")
PHYSICS_TICKS_PER_SECOND = 60
MAX_DURATION_SECONDS = 600
VERTICAL_EXECUTION_FIELDS = ("jump_starts", "slide_starts", "slide_extensions",
                             "unconsumed_jump_actions", "unconsumed_slide_actions")


def java_command(main_class="com.ycom.training.TrainingServer"):
    classpath_file = ROOT / "target" / "runner-ai-classpath.txt"
    wrapper = "mvnw.cmd" if os.name == "nt" else "mvnw"
    subprocess.run(
        [
            str(ROOT / wrapper), "-q", "-DskipTests", "compile",
            "org.apache.maven.plugins:maven-dependency-plugin:3.7.1:build-classpath",
            f"-Dmdep.outputFile={classpath_file}",
        ],
        cwd=ROOT,
        check=True,
    )
    java_name = "java.exe" if os.name == "nt" else "java"
    java_home = os.environ.get("JAVA_HOME")
    java = str(Path(java_home) / "bin" / java_name) if java_home else java_name
    classpath = os.pathsep.join((str(ROOT / "target" / "classes"), classpath_file.read_text().strip()))
    return [java, "--enable-native-access=ALL-UNNAMED", "-cp", classpath, main_class]


class Runner:
    def __init__(self, command):
        self.process = subprocess.Popen(
            command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, encoding="utf-8", cwd=ROOT
        )

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()

    def close(self):
        try:
            self.process.stdin.close()
            self.process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        finally:
            self.process.stdout.close()

    def _request(self, command, **fields):
        self.process.stdin.write(json.dumps({"command": command, **fields}) + "\n")
        self.process.stdin.flush()
        line = self.process.stdout.readline()
        if not line:
            raise RuntimeError("Java training process closed its output.")
        response = json.loads(line)
        if "error" in response:
            raise ValueError(response["error"])
        return response

    def reset(self, seed, course="LANE_BLOCKS", *, duration_seconds=None, five_actions=False,
              start_speed_seconds=None, difficulty=None, pickup_obs=False, auto_capsule_revive=False,
              extended_obs=False, ticks_per_action=None,
              use_theme_kits=False, theme=None, obstacle_kit=None):
        fields = {"seed": str(seed), "course": course}
        if duration_seconds is not None:
            fields["durationSeconds"] = duration_seconds
        if five_actions:
            fields["fiveActions"] = True
        if start_speed_seconds is not None:
            fields["startSpeedSeconds"] = start_speed_seconds
        if difficulty is not None:
            fields["difficulty"] = difficulty
        if pickup_obs:
            fields["pickupObs"] = True
        if auto_capsule_revive:
            fields["autoCapsuleRevive"] = True
        if extended_obs:
            fields["extendedObs"] = True
        if ticks_per_action is not None:
            fields["ticksPerAction"] = ticks_per_action
        if use_theme_kits:
            fields["useThemeKits"] = True
        if theme is not None:
            fields["theme"] = theme
        if obstacle_kit is not None:
            fields["obstacleKit"] = obstacle_kit
        return self._request("reset", **fields)

    def step(self, action):
        return self._request("step", action=action)

    def replay(self):
        return self._request("replay")["replay"]


def rule_action(observation):
    distances = observation["obstacleDistances"]
    current = observation["lane"] + 1
    speed = observation["speed"]
    lane_center = observation["lane"] * 4.0
    remaining_lane_widths = abs(lane_center - observation["x"]) / 4.0
    if distances[current] > speed * (0.55 + 0.10 * remaining_lane_widths):
        return KEEP

    targets = sorted(range(3), key=lambda lane: (-distances[lane], abs(lane - current)))
    for target in targets:
        turns = abs(target - current)
        if turns == 0 or distances[target] <= speed * (0.25 + 0.12 * turns):
            continue
        if turns == 2 and distances[1] <= speed * 0.25:
            continue
        return LEFT if target < current else RIGHT
    return KEEP


ITEM_GREEDY_WEIGHTS = {
    "ENERGY_DRINK": 8.0,
    "MAGNET": 8.0,
    "REVIVAL_CAPSULE": 5.0,
    "TREADMILL": 3.0,
    "RANDOM_ITEM": 2.0,
}


def mixed_rule_action(observation):
    lane_index = observation["lane"] + 1
    obstacle_type = observation["obstacleTypes"][lane_index]
    gap = observation["obstacleDistances"][lane_index]
    if obstacle_type in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE"):
        if gap <= 0 or observation["y"] > 1e-6 or observation["sliding"]:
            return KEEP
        if obstacle_type == "JUMP_OBSTACLE":
            # Ground clearance takes time, so jump before reaching the barrier.
            return JUMP if gap <= 6.0 else KEEP
        # A late slide has enough duration left to clear the second overhead barrier.
        return SLIDE if gap <= 4.4 else KEEP
    return rule_action(observation)


def greedy_rule_action(observation):
    """Rule baseline that prioritizes safety first, then coins and high-value items."""
    current = observation["lane"] + 1
    types = observation["obstacleTypes"]
    dists = observation["obstacleDistances"]
    speed = observation["speed"]
    obstacle_type = types[current]
    gap = dists[current]

    if obstacle_type in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE"):
        if gap <= 0 or observation["y"] > 1e-6 or observation["sliding"]:
            return KEEP
        if obstacle_type == "JUMP_OBSTACLE" and gap <= 6.0:
            return JUMP
        if obstacle_type == "SLIDE_OBSTACLE" and gap <= 4.4:
            return SLIDE

    lane_center = observation["lane"] * 4.0
    remaining_lane_widths = abs(lane_center - observation["x"]) / 4.0
    if dists[current] <= speed * (0.55 + 0.10 * remaining_lane_widths):
        return rule_action(observation)

    pickups = observation.get("pickups")
    if pickups is None:
        return KEEP

    def is_safe_lane(target):
        turns = abs(target - current)
        t_type = types[target]
        t_dist = dists[target]
        if t_type == "LANE_BLOCK":
            if t_dist <= speed * (0.65 + 0.18 * turns):
                return False
        elif t_type in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE"):
            if t_dist <= speed * (0.45 + 0.15 * turns):
                return False
        if turns == 2 and types[1] != "NONE" and dists[1] <= speed * 0.40:
            return False
        return True

    safe_lanes = [lane for lane in range(3) if is_safe_lane(lane)]
    magnet_active = pickups["magnetRemaining"] > 0.5
    if safe_lanes:
        def lane_score(lane):
            coin_score = 0.0
            if not magnet_active:
                cdist = pickups["coinDistances"][lane]
                coin_bonus = max(0.0, (30.0 - cdist) / 30.0) if cdist < 30.0 else 0.0
                coin_score = float(pickups["coinCounts30m"][lane]) + coin_bonus
            idist = pickups["itemDistances"][lane]
            itype = pickups["itemTypes"][lane]
            item_score = (
                ITEM_GREEDY_WEIGHTS.get(itype, 0.0) * (1.0 + max(0.0, (35.0 - idist) / 35.0))
                if idist <= 35.0 else 0.0
            )
            stay_bonus = 0.5 if lane == current else 0.0
            return coin_score + item_score + stay_bonus

        best = max(safe_lanes, key=lambda lane: (lane_score(lane), lane == current))
    else:
        best = current

    if best != current and observation["y"] <= 1e-6 and not observation["sliding"]:
        return LEFT if best < current else RIGHT

    if (
        pickups["coinHigh"][current]
        and 0.5 < pickups["coinDistances"][current] <= 6.0
        and pickups["magnetRemaining"] <= 0.1
        and observation["y"] <= 1e-6
        and not observation["sliding"]
    ):
        if obstacle_type == "NONE" or gap > speed * 0.75:
            return JUMP

    return KEEP


def v3_rule_action(observation):
    """Rule policy using v3 Top-2 obstacles, tail distances, floorY, and speed-aware timing."""
    current = observation["lane"] + 1
    types = observation["obstacleTypes"]
    dists = observation["obstacleDistances"]
    speed = observation["speed"]
    y = observation["y"]
    sliding = observation["sliding"]
    ext = observation.get("extended") or {}
    tails = ext.get("obstacleTailDistances") or [0.0, 0.0, 0.0]
    types2 = ext.get("secondObstacleTypes") or ["NONE", "NONE", "NONE"]
    dists2 = ext.get("secondObstacleDistances") or [60.0, 60.0, 60.0]
    floor_y = float(ext.get("floorY", 0.0))
    slide_rem = float(ext.get("slideRemaining", 0.0))
    grounded = abs(y - floor_y) <= 0.05

    obs_type = types[current]
    gap = dists[current]
    obs_type2 = types2[current]
    gap2 = dists2[current]

    def can_cross_center(target):
        if abs(target - current) != 2:
            return True
        if dists[1] == 0.0 and tails[1] > 0.0:
            return False
        if types[1] == "LANE_BLOCK" and dists[1] <= speed * 0.25:
            return False
        return dists[1] > speed * 0.20

    def lane_safety_score(target):
        turns = abs(target - current)
        if target != current and not can_cross_center(target):
            return -1e6
        if target != current and dists[target] == 0.0 and tails[target] > 0.0:
            return -1e5 - tails[target]
        t1, d1 = types[target], dists[target]
        t2, d2 = types2[target], dists2[target]
        # Effective clear distance before hitting an impassable barrier or bad combo.
        if t1 == "LANE_BLOCK":
            horizon = d1
        elif t1 in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE"):
            horizon = d2 if t2 == "LANE_BLOCK" else 60.0
            # Avoid jumping straight into a follow-up SLIDE obstacle in the target lane.
            if t1 == "JUMP_OBSTACLE" and t2 == "SLIDE_OBSTACLE" and d2 - d1 < 13.5:
                horizon = min(horizon, d1)
        else:
            horizon = 60.0
        # Require minimum arrival margin when switching lanes.
        min_margin = speed * (0.14 + 0.10 * turns)
        if target != current and t1 == "LANE_BLOCK" and d1 <= min_margin:
            return -1e4 + d1
        if target != current and t1 in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE") and d1 <= speed * (0.10 + 0.08 * turns):
            return -5e3 + d1
        return horizon - 0.5 * turns

    # On a ramp or container roof: hold lane so we never step off the roof edge at 1.2 < |dx| < 1.825.
    if floor_y > 0.05:
        if obs_type == "LANE_BLOCK" and gap <= speed * 0.45:
            best = max((l for l in range(3) if l != current), key=lane_safety_score)
            if lane_safety_score(best) > lane_safety_score(current):
                return LEFT if best < current else RIGHT
        return KEEP

    # Vertical obstacles in current lane.
    if obs_type == "JUMP_OBSTACLE":
        jump_into_slide = (obs_type2 == "SLIDE_OBSTACLE" and gap2 - gap < 13.5)
        if jump_into_slide and grounded:
            best = max(range(3), key=lane_safety_score)
            if best != current and lane_safety_score(best) > gap + 3.0:
                return LEFT if best < current else RIGHT
        if grounded and 0.5 <= gap <= 9.5:
            return JUMP
        if not grounded and not (y > 0.2):
            return KEEP

    if obs_type == "SLIDE_OBSTACLE":
        if grounded and not sliding and gap <= max(4.6, speed * 0.28):
            return SLIDE
        if sliding and slide_rem < 0.28 and gap <= speed * 0.25:
            return SLIDE

    # Lane block ahead (or airborne/blocked over an action obstacle we cannot clear in-lane).
    lane_center = observation["lane"] * 4.0
    remaining_widths = abs(lane_center - observation["x"]) / 4.0
    evade_dist = speed * (0.50 + 0.10 * remaining_widths)
    need_evade = (obs_type == "LANE_BLOCK" and gap <= evade_dist)
    if not grounded and obs_type in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE") and gap <= speed * 0.30:
        # Airborne and heading into a slide/jump barrier: switch out if a safe lane exists.
        if obs_type == "SLIDE_OBSTACLE" or y < 0.5:
            need_evade = True

    if need_evade:
        best = max(range(3), key=lane_safety_score)
        if best != current and lane_safety_score(best) > -1e4:
            return LEFT if best < current else RIGHT
        return KEEP

    # Opportunistic pickup collection in demonstrably safe lanes.
    pickups = observation.get("pickups")
    if pickups is None or not grounded or sliding:
        return KEEP

    def is_safe_for_greed(target):
        if target != current and not can_cross_center(target):
            return False
        if target != current and dists[target] == 0.0 and tails[target] > 0.0:
            return False
        turns = abs(target - current)
        t1, d1 = types[target], dists[target]
        t2, d2 = types2[target], dists2[target]
        if t1 == "LANE_BLOCK" and d1 <= speed * (0.70 + 0.18 * turns):
            return False
        if t1 in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE") and d1 <= speed * (0.50 + 0.15 * turns):
            return False
        if t2 == "LANE_BLOCK" and d2 <= speed * (0.75 + 0.18 * turns):
            return False
        return True

    safe_lanes = [lane for lane in range(3) if is_safe_for_greed(lane)]
    magnet_active = pickups["magnetRemaining"] > 0.5
    if safe_lanes:
        def greed_score(lane):
            coin_score = 0.0
            if not magnet_active:
                cdist = pickups["coinDistances"][lane]
                coin_bonus = max(0.0, (30.0 - cdist) / 30.0) if cdist < 30.0 else 0.0
                coin_score = float(pickups["coinCounts30m"][lane]) + coin_bonus
            idist = pickups["itemDistances"][lane]
            itype = pickups["itemTypes"][lane]
            item_score = (
                ITEM_GREEDY_WEIGHTS.get(itype, 0.0) * (1.0 + max(0.0, (35.0 - idist) / 35.0))
                if idist <= 35.0 else 0.0
            )
            stay_bonus = 0.5 if lane == current else 0.0
            return coin_score + item_score + stay_bonus

        best = max(safe_lanes, key=lambda lane: (greed_score(lane), lane == current))
        if best != current:
            return LEFT if best < current else RIGHT

    if (
        pickups["coinHigh"][current]
        and 0.5 < pickups["coinDistances"][current] <= 6.0
        and pickups["magnetRemaining"] <= 0.1
    ):
        has_close_slide = (
            (obs_type == "SLIDE_OBSTACLE" and gap < 17.0)
            or (obs_type2 == "SLIDE_OBSTACLE" and gap2 < 17.0)
        )
        if not has_close_slide and (obs_type == "NONE" or gap > speed * 0.75):
            return JUMP

    return KEEP


def run_episode(runner, seed, policy, course="LANE_BLOCKS", *, duration_seconds=None,
                five_actions=False, difficulty=None, pickup_obs=False, auto_capsule_revive=False,
                extended_obs=False, ticks_per_action=None,
                use_theme_kits=False, theme=None, obstacle_kit=None, decision_trace=None):
    reset_options = {}
    if duration_seconds is not None:
        reset_options["duration_seconds"] = duration_seconds
    if five_actions:
        reset_options["five_actions"] = True
    if difficulty is not None:
        reset_options["difficulty"] = difficulty
    if pickup_obs:
        reset_options["pickup_obs"] = True
    if auto_capsule_revive:
        reset_options["auto_capsule_revive"] = True
    if extended_obs:
        reset_options["extended_obs"] = True
    if ticks_per_action is not None:
        reset_options["ticks_per_action"] = ticks_per_action
    if use_theme_kits:
        reset_options["use_theme_kits"] = True
    if theme is not None:
        reset_options["theme"] = theme
    if obstacle_kit is not None:
        reset_options["obstacle_kit"] = obstacle_kit
    result = runner.reset(seed, course, **reset_options)
    if hasattr(policy, "reset"):
        policy.reset()
    lane_changes = ignored_edge_actions = 0
    jump_actions = slide_actions = 0
    while not result["terminated"] and not result["truncated"]:
        observation = result["observation"]
        lane = observation["lane"]
        action = policy(observation)
        next_result = runner.step(action)
        if decision_trace is not None:
            step_record = {
                "tick": result["physicsTicks"],
                "observation": observation,
                "action": action,
                "next_tick": next_result["physicsTicks"],
                "next_observation": next_result["observation"],
            }
            if pickup_obs or "pickups" in next_result:
                step_record["coins"] = next_result.get("runCoinsEarned", 0)
                step_record["pickups"] = next_result.get("pickups")
                step_record["revives"] = next_result.get("revives", 0)
            decision_trace(step_record)
        result = next_result
        jump_actions += action == JUMP
        slide_actions += action == SLIDE
        changed_lanes = result["observation"]["lane"] != lane
        lane_changes += changed_lanes
        ignored_edge_actions += not changed_lanes and (
            (lane == -1 and action == LEFT) or (lane == 1 and action == RIGHT)
        )
    jump_starts = slide_starts = slide_extensions = 0
    if course in ("MIXED_ACTIONS", "ENDLESS") or five_actions:
        execution = result["verticalActions"]
        jump_starts = execution["jumpStarts"]
        slide_starts = execution["slideStarts"]
        slide_extensions = execution["slideExtensions"]
    # A press still buffered when the episode ends is also unconsumed.
    return {**result, "lane_changes": lane_changes, "ignored_edge_actions": ignored_edge_actions,
            "jump_actions": jump_actions, "slide_actions": slide_actions,
            "total_actions": lane_changes + jump_actions + slide_actions,
            "jump_starts": jump_starts, "slide_starts": slide_starts, "slide_extensions": slide_extensions,
            "unconsumed_jump_actions": jump_actions - jump_starts,
            "unconsumed_slide_actions": slide_actions - slide_starts - slide_extensions}


def collect_failure(failures, limit, row, observation, runner, recording):
    if len(failures) == limit:
        collision_types = [metadata["collision_type"] for metadata, _ in failures]
        if row["collision_type"] in collision_types:
            return
        duplicate = next((i for i, kind in enumerate(collision_types) if collision_types.count(kind) > 1), None)
        if duplicate is None:
            return
        failures.pop(duplicate)
    metadata = {
        "seed": row["seed"],
        "course": row["course"],
        "collision_type": row["collision_type"],
        "distance_m": row["distance_m"],
        "physics_ticks": row["physics_ticks"],
        "elapsed_seconds": round(row["physics_ticks"] / PHYSICS_TICKS_PER_SECOND, 3),
        "lane": observation["lane"],
        "x": observation.get("x"),
        "y": observation.get("y"),
        "sliding": observation.get("sliding"),
        "replay": f"{row['seed']}-dqn-failure.replay.json",
    }
    failures.append((metadata, recording if recording is not None else runner.replay()))


def benchmark(episodes, seed_start, output, dqn_policy=None, *, course="LANE_BLOCKS",
              reference_policy=None, current_policy=None, replay_seed=None, skip_random=False,
              duration_seconds=None, five_actions=False, failure_replays=0, skip_paired_replays=False):
    output.mkdir(parents=True, exist_ok=True)
    replay_seed = seed_start if replay_seed is None else replay_seed
    mixed_actions = course == "MIXED_ACTIONS"
    fixed_policies = {"rule": mixed_rule_action if mixed_actions else rule_action}
    random_action_count = 5 if mixed_actions or five_actions else 3
    if reference_policy is not None:
        fixed_policies["dqn_reference"] = reference_policy
    if current_policy is not None:
        fixed_policies["dqn_current"] = current_policy
    if dqn_policy is not None:
        fixed_policies["dqn"] = dqn_policy
    policy_names = fixed_policies if skip_random else ("random", *fixed_policies)
    results = {name: [] for name in policy_names}
    failures = []
    columns = ("seed", "policy", "distance_m", "physics_ticks", "outcome",
               "lane_changes", "ignored_edge_actions", "course", "jump_actions", "slide_actions",
               *VERTICAL_EXECUTION_FIELDS, "total_actions", "collision_type")
    with Runner(java_command()) as runner, (output / "results.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=columns)
        writer.writeheader()
        for seed in range(seed_start, seed_start + episodes):
            policies = fixed_policies
            if not skip_random:
                rng = random.Random(seed ^ 0x52A8)
                policies = {"random": lambda _: rng.randrange(random_action_count), **fixed_policies}
            for name, policy in policies.items():
                result = run_episode(runner, seed, policy, course=course,
                                     duration_seconds=duration_seconds, five_actions=five_actions)
                row = {
                    "seed": seed,
                    "policy": name,
                    "distance_m": round(result["distanceMeters"], 3),
                    "physics_ticks": result["physicsTicks"],
                    "outcome": "timeout" if result["truncated"] else "collision",
                    "lane_changes": result["lane_changes"],
                    "ignored_edge_actions": result["ignored_edge_actions"],
                    "course": course,
                    "jump_actions": result["jump_actions"],
                    "slide_actions": result["slide_actions"],
                    **{field: result[field] for field in VERTICAL_EXECUTION_FIELDS},
                    "total_actions": result["total_actions"],
                    "collision_type": result.get("collisionType"),
                }
                results[name].append(row)
                writer.writerow(row)
                recording = None
                if not skip_paired_replays and seed == replay_seed:
                    recording = runner.replay()
                    (output / f"{seed}-{name}.replay.json").write_text(recording + "\n", encoding="utf-8")
                if failure_replays and name == "dqn" and result["terminated"]:
                    collect_failure(failures, failure_replays, row, result["observation"], runner, recording)

    if failure_replays:
        for metadata, recording in failures:
            (output / metadata["replay"]).write_text(recording + "\n", encoding="utf-8")
        (output / "failures.json").write_text(
            json.dumps([metadata for metadata, _ in failures], indent=2) + "\n", encoding="utf-8"
        )
    write_summary(episodes, output, results)
    print(f"Results and paired replay files: {output.resolve()}")


def write_summary(episodes, output, results):
    columns = ("policy", "episodes", "mean_distance_m", "median_distance_m", "timeouts",
               "mean_lane_changes", "mean_ignored_edge_actions",
               "lane_changes_per_100_m", "ignored_edge_actions_per_100_m",
               "mean_jump_actions", "mean_slide_actions", *(f"mean_{field}" for field in VERTICAL_EXECUTION_FIELDS),
               "mean_total_actions", "actions_per_minute")
    with (output / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.writer(file)
        writer.writerow(columns)
        for name, runs in results.items():
            distances = [row["distance_m"] for row in runs]
            mean = statistics.mean(distances)
            median = statistics.median(distances)
            timeouts = sum(row["outcome"] == "timeout" for row in runs)
            mean_changes = statistics.mean(row["lane_changes"] for row in runs)
            mean_ignored = statistics.mean(row["ignored_edge_actions"] for row in runs)
            mean_jumps = statistics.mean(row["jump_actions"] for row in runs)
            mean_slides = statistics.mean(row["slide_actions"] for row in runs)
            mean_total = statistics.mean(row["total_actions"] for row in runs)
            simulated_minutes = sum(row["physics_ticks"] for row in runs) / (60 * PHYSICS_TICKS_PER_SECOND)
            actions_per_minute = sum(row["total_actions"] for row in runs) / simulated_minutes if simulated_minutes else 0.0
            execution_means = [statistics.mean(row[field] for row in runs) for field in VERTICAL_EXECUTION_FIELDS]
            changes_rate = mean_changes * 100 / mean if mean else 0.0
            ignored_rate = mean_ignored * 100 / mean if mean else 0.0
            writer.writerow((name, episodes, f"{mean:.3f}", f"{median:.3f}", timeouts,
                             f"{mean_changes:.3f}", f"{mean_ignored:.3f}",
                             f"{changes_rate:.3f}", f"{ignored_rate:.3f}",
                             f"{mean_jumps:.3f}", f"{mean_slides:.3f}",
                             *(f"{value:.3f}" for value in execution_means), f"{mean_total:.3f}",
                             f"{actions_per_minute:.3f}"))
            print(f"{name:13s} mean={mean:7.2f} m  median={median:7.2f} m  timeouts={timeouts}/{episodes}"
                  f"  mean lane changes={mean_changes:.2f}  mean ignored edge={mean_ignored:.2f}"
                  f"  mean jumps={mean_jumps:.2f}  mean slides={mean_slides:.2f}  mean total={mean_total:.2f}"
                  f"  actions/min={actions_per_minute:.2f}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--view", type=Path, metavar="REPLAY")
    parser.add_argument("--course", choices=COURSES, default="LANE_BLOCKS")
    parser.add_argument("--model", type=Path, metavar="CHECKPOINT",
                        help="Include a DQN checkpoint in the comparison.")
    parser.add_argument("--reference-model", type=Path, metavar="CHECKPOINT",
                        help="Include a reference checkpoint as the dqn_reference policy.")
    parser.add_argument("--current-model", type=Path, metavar="CHECKPOINT",
                        help="Include the previous optimized checkpoint as the dqn_current policy.")
    parser.add_argument("--skip-random", action="store_true", help="Omit the random policy from the comparison.")
    parser.add_argument("--duration-seconds", type=int,
                        help="Maximum simulated seconds per episode (default: 30).")
    parser.add_argument("--five-actions", action="store_true",
                        help="Expose all five actions and mixed-model observations on lane-only courses.")
    parser.add_argument("--failure-replays", type=int, default=0,
                        help="Save up to this many additional collision replays from --model.")
    parser.add_argument("--episodes", type=int, default=100)
    parser.add_argument("--seed-start", type=int,
                        help="Override the first seed (72000 for MIXED_ACTIONS, 52000 for LANE_WEAVE,"
                        " 30000 for LANE_BLOCKS model evaluation).")
    parser.add_argument("--replay-seed", type=int,
                        help="Save the paired replays for this seed instead of the first evaluated seed.")
    parser.add_argument("--skip-paired-replays", action="store_true",
                        help="Omit ordinary paired replays while retaining any requested failure replays.")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.view is not None:
        subprocess.run(
            [*java_command("Launcher"), "--training-replay", str(args.view.resolve(strict=True))],
            cwd=ROOT,
            check=True,
        )
        return
    if args.episodes < 1:
        parser.error("--episodes must be positive")
    if args.duration_seconds is not None and not 1 <= args.duration_seconds <= MAX_DURATION_SECONDS:
        parser.error(f"--duration-seconds must be between 1 and {MAX_DURATION_SECONDS}")
    if args.failure_replays < 0 or (args.failure_replays and args.model is None):
        parser.error("--failure-replays must be nonnegative and requires --model when positive")
    model_paths = (args.model, args.reference_model, args.current_model)
    has_models = any(path is not None for path in model_paths)
    seed_start = args.seed_start
    if seed_start is None:
        seed_start = {
            "MIXED_ACTIONS": MIXED_TEST_SEED_START,
            "LANE_WEAVE": WEAVE_TEST_SEED_START,
            "LANE_BLOCKS": TEST_SEED_START if has_models else BASELINE_SEED_START,
        }[args.course]
    if not -(2 ** 63) <= seed_start <= seed_start + args.episodes - 1 < 2 ** 63:
        parser.error("Seeds must fit a signed 64-bit integer")
    if args.replay_seed is not None and not seed_start <= args.replay_seed < seed_start + args.episodes:
        parser.error("--replay-seed must be in the evaluated seed range")

    dqn_policy = None
    reference_policy = None
    current_policy = None
    if has_models:
        for path in model_paths:
            if path is not None and not path.is_file():
                parser.error(f"Model checkpoint does not exist: {path}")
        from dqn import load_policy

        dqn_policy = load_policy(args.model) if args.model is not None else None
        reference_policy = load_policy(args.reference_model) if args.reference_model is not None else None
        current_policy = load_policy(args.current_model) if args.current_model is not None else None
    if args.course == "MIXED_ACTIONS":
        default_output = ROOT / "target" / "runner-ai-mixed" / "evaluation"
    elif args.course == "LANE_WEAVE":
        default_output = ROOT / "target" / "runner-ai-weave" / "evaluation"
    elif has_models:
        default_output = ROOT / "target" / "runner-ai-dqn" / "evaluation"
    else:
        default_output = ROOT / "target" / "runner-ai"
    benchmark(args.episodes, seed_start, args.output or default_output, dqn_policy, course=args.course,
              reference_policy=reference_policy, current_policy=current_policy, replay_seed=args.replay_seed,
              skip_random=args.skip_random, duration_seconds=args.duration_seconds,
              five_actions=args.five_actions, failure_replays=args.failure_replays,
              skip_paired_replays=args.skip_paired_replays)


if __name__ == "__main__":
    main()
