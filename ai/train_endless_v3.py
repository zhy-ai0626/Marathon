"""Train a Dueling N-step Double DQN agent with calibrated DQfD pretraining for Endless Mode (P3)."""

import argparse
import csv
import json
import random
import shutil
import time
from collections import Counter, deque
from pathlib import Path
from statistics import mean, median

import numpy as np
import torch
from torch import nn

from dqn import (
    CHECKPOINT_VERSION,
    COURSE_SEEDS,
    ENDLESS_V3_INPUT_SIZE,
    JUMP,
    LEFT,
    MIXED_ACTION_COUNT,
    OBS_VERSION_V3,
    RIGHT,
    SLIDE,
    NStepReplayBuffer,
    encode_observation_v3,
    greedy_policy,
    make_network,
    mask_valid_actions,
    network_shape,
    optimize,
)
from evaluate_endless import (
    SURVIVAL_30S_TICKS,
    TARGET_DISTANCE_M,
    TRACE_WINDOW,
    classify_greedy_death,
)
from runner import (
    PHYSICS_TICKS_PER_SECOND,
    Runner,
    java_command,
    run_episode,
    v3_rule_action,
)


ARTIFACTS = Path(__file__).resolve().parent.parent / "ai" / "artifacts"
DEFAULT_OUTPUT = ARTIFACTS / "endless-v3"
DEFAULT_STEPS = 1_500_000
DEFAULT_DEMO_STEPS = 150_000
DEFAULT_PRETRAIN_EPOCHS = 25
DEFAULT_SEED = 84
DEFAULT_TICKS_PER_ACTION = 3
VALIDATION_INTERVAL = 100_000
FIRST_VALIDATION_STEP = 100_000
GAMMA = 0.995
N_STEP = 6
UPDATE_INTERVAL = 4
TAU = 0.005
REPLAY_CAPACITY = 300_000
BATCH_SIZE = 128
PRETRAIN_BATCH_SIZE = 256
PRETRAIN_LR = 1e-3
PRETRAIN_MARGIN = 0.8
PRETRAIN_MARGIN_WEIGHT = 10.0
PRETRAIN_ACTION_WEIGHT = 5.0
LR_START = 1e-4
LR_END = 2e-5
EPSILON_START = 0.15
EPSILON_END = 0.02
EPSILON_DECAY_FRACTION = 0.60

ENDLESS_SHARE = 0.90
MIXED_SHARE = 0.05
WEAVE_SHARE = 0.03
LANE_BLOCKS_SHARE = 0.02

ENDLESS_TRAIN_SEEDS = (*range(81_000, 82_000), *range(84_000, 85_000))
ENDLESS_VAL_SEEDS = range(85_000, 85_050)
ENDLESS_SPEED_OFFSETS = (0, 0, 20, 45, 75, 110)
EXTENDED_ENDLESS_SPEED_OFFSETS = (0, 0, 25, 55, 90, 130)
MIXED_SPEED_OFFSETS = (0, 15, 30, 45, 60)
ENDLESS_TRAIN_DURATION_SECONDS = 120
ENDLESS_VAL_DURATION_SECONDS = 120
ENDLESS_DIFFICULTY = "MEDIUM"

EXTRA_CRASH_PENALTY = 5.0   # Java already applies -1.0 -> total -6.0 on crash
EXTRA_REVIVE_PENALTY = 1.0  # Java already applies -1.0 -> total -2.0 on capsule revive
LANE_CHANGE_COST = 0.04
JUMP_COST = 0.03
SLIDE_COST = 0.03
COIN_REWARD = 0.02
ITEM_PICKUP_BONUSES = {
    "ENERGY_DRINK": 0.35,
    "MAGNET": 0.35,
    "REVIVAL_CAPSULE": 0.35,
    "TREADMILL": 0.15,
    "RANDOM_ITEM": 0.15,
}
MAX_APM_GUARD = 150.0
MAX_GREEDY_DEATH_RATE_GUARD = 0.08


def valid_exploration_actions(observation, *, mask_roof_sidestep=False):
    lane = int(observation["lane"])
    ext = observation.get("extended") or {}
    y = float(observation.get("y", 0.0))
    vy = float(ext.get("velocityY", 0.0))
    floor_y = float(ext.get("floorY", 0.0))
    airborne_unbufferable = (vy > 0.1) or ((y - floor_y) > 1.2)
    lock_lateral = mask_roof_sidestep and (floor_y > 0.05) and ((y - floor_y) <= 0.15)
    actions = []
    for a in range(MIXED_ACTION_COUNT):
        if a == LEFT and (lane == -1 or lock_lateral):
            continue
        if a == RIGHT and (lane == 1 or lock_lateral):
            continue
        if airborne_unbufferable and a in (JUMP, SLIDE):
            continue
        actions.append(a)
    return tuple(actions)


def compute_v3_reward(result, action, prev_lane, next_lane, prev_coins, prev_pickups, prev_revives,
                      *, coin_reward=COIN_REWARD, item_bonus_scale=1.0):
    reward = float(result["reward"])
    if result["terminated"]:
        reward -= EXTRA_CRASH_PENALTY
    cur_revives = int(result.get("revives", 0))
    if cur_revives > prev_revives:
        reward -= EXTRA_REVIVE_PENALTY
    if next_lane != prev_lane:
        reward -= LANE_CHANGE_COST
    if action == JUMP:
        reward -= JUMP_COST
    elif action == SLIDE:
        reward -= SLIDE_COST

    cur_coins = int(result.get("runCoinsEarned", 0))
    delta_coins = max(0, cur_coins - prev_coins)
    reward += coin_reward * delta_coins

    cur_pickups = result.get("pickups") or {}
    for kind, bonus in ITEM_PICKUP_BONUSES.items():
        delta = max(0, int(cur_pickups.get(kind, 0)) - int(prev_pickups.get(kind, 0)))
        if delta:
            reward += (bonus * item_bonus_scale) * delta
    return reward, cur_coins, dict(cur_pickups), cur_revives


def soft_update(target: nn.Module, online: nn.Module, tau: float):
    with torch.no_grad():
        for tp, op in zip(target.parameters(), online.parameters()):
            tp.lerp_(op, tau)


def make_curriculum(seed: int, ticks_per_action: int, *, use_theme_kits: bool = False,
                    speed_offsets=ENDLESS_SPEED_OFFSETS):
    course_rng = random.Random(seed ^ 0x4300)
    speed_rng = random.Random(seed ^ 0x5EED)
    seed_rng = {
        "ENDLESS": random.Random(seed ^ 0xE1D1),
        "MIXED_ACTIONS": random.Random(seed),
        "LANE_WEAVE": random.Random(seed ^ 0x57EA),
        "LANE_BLOCKS": random.Random(seed ^ 0xB10C),
    }
    starts = Counter()

    def reset(runner):
        roll = course_rng.random()
        if roll < ENDLESS_SHARE:
            course = "ENDLESS"
            offset = speed_rng.choice(speed_offsets)
            ep_seed = seed_rng["ENDLESS"].choice(ENDLESS_TRAIN_SEEDS)
            res = runner.reset(
                ep_seed, "ENDLESS",
                difficulty=ENDLESS_DIFFICULTY,
                duration_seconds=ENDLESS_TRAIN_DURATION_SECONDS,
                start_speed_seconds=offset,
                pickup_obs=True,
                auto_capsule_revive=True,
                extended_obs=True,
                ticks_per_action=ticks_per_action,
                use_theme_kits=use_theme_kits,
            )
        elif roll < ENDLESS_SHARE + MIXED_SHARE:
            course = "MIXED_ACTIONS"
            offset = speed_rng.choice(MIXED_SPEED_OFFSETS)
            ep_seed = seed_rng["MIXED_ACTIONS"].choice(COURSE_SEEDS["MIXED_ACTIONS"][0])
            res = runner.reset(
                ep_seed, "MIXED_ACTIONS",
                five_actions=True,
                start_speed_seconds=offset,
                extended_obs=True,
                ticks_per_action=ticks_per_action,
            )
        elif roll < ENDLESS_SHARE + MIXED_SHARE + WEAVE_SHARE:
            course = "LANE_WEAVE"
            ep_seed = seed_rng["LANE_WEAVE"].choice(COURSE_SEEDS["LANE_WEAVE"][0])
            res = runner.reset(
                ep_seed, "LANE_WEAVE",
                five_actions=True,
                extended_obs=True,
                ticks_per_action=ticks_per_action,
            )
        else:
            course = "LANE_BLOCKS"
            ep_seed = seed_rng["LANE_BLOCKS"].choice(COURSE_SEEDS["LANE_BLOCKS"][0])
            res = runner.reset(
                ep_seed, "LANE_BLOCKS",
                five_actions=True,
                extended_obs=True,
                ticks_per_action=ticks_per_action,
            )
        obs = res["observation"]
        starts[f"{course}@{obs['speed']:.2f}mps"] += 1
        return res

    return reset, starts


def collect_demonstrations(runner, replay: NStepReplayBuffer, demo_steps: int,
                           seed: int, ticks_per_action: int) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Collect training-seed rollouts with v3_rule_action, populate replay, and compute MC returns."""
    demo_reset, _ = make_curriculum(seed ^ 0xDE00, ticks_per_action)
    all_states = []
    all_actions = []
    all_returns = []

    collected = 0
    demo_episodes = 0
    while collected < demo_steps:
        res = demo_reset(runner)
        obs = res["observation"]
        prev_action = 0
        prev_coins = 0
        prev_pickups = {}
        prev_revives = 0
        state = encode_observation_v3(obs, prev_action)
        ep_states = []
        ep_actions = []
        ep_rewards = []
        truncated = False

        while True:
            action = v3_rule_action(obs)
            next_res = runner.step(action)
            next_obs = next_res["observation"]
            next_state = encode_observation_v3(next_obs, action)
            terminated = bool(next_res["terminated"])
            truncated = bool(next_res["truncated"])
            done = terminated or truncated
            reward, prev_coins, prev_pickups, prev_revives = compute_v3_reward(
                next_res, action, obs["lane"], next_obs["lane"],
                prev_coins, prev_pickups, prev_revives,
            )
            replay.add_step(state, action, reward, next_state, terminated, done)
            ep_states.append(state)
            ep_actions.append(action)
            ep_rewards.append(reward)
            collected += 1
            if done:
                break
            obs, state, prev_action = next_obs, next_state, action

        # Exact backward Monte-Carlo returns (bootstrap steady-state tail if truncated).
        g = (mean(ep_rewards[-10:]) / (1.0 - GAMMA)) if (truncated and ep_rewards) else 0.0
        ep_returns = np.empty(len(ep_rewards), dtype=np.float32)
        for i in range(len(ep_rewards) - 1, -1, -1):
            g = ep_rewards[i] + GAMMA * g
            ep_returns[i] = g
        all_states.extend(ep_states)
        all_actions.extend(ep_actions)
        all_returns.append(ep_returns)
        demo_episodes += 1

    states_arr = np.stack(all_states).astype(np.float32)
    actions_arr = np.asarray(all_actions, dtype=np.int64)
    returns_arr = np.concatenate(all_returns).astype(np.float32)
    print(
        f"[pretrain] collected {len(states_arr)} demo steps across {demo_episodes} episodes | "
        f"mean G_0={returns_arr.mean():.2f}",
        flush=True,
    )
    return states_arr, actions_arr, returns_arr


def pretrain_dqfd(online: nn.Module, states_arr: np.ndarray, actions_arr: np.ndarray,
                  returns_arr: np.ndarray, epochs: int, seed: int):
    optimizer = torch.optim.Adam(online.parameters(), lr=PRETRAIN_LR)
    rng = np.random.default_rng(seed ^ 0xBADC)
    n = len(states_arr)
    online.train()
    for epoch in range(1, epochs + 1):
        perm = rng.permutation(n)
        total_loss = 0.0
        total_td = 0.0
        total_margin = 0.0
        batches = 0
        for start in range(0, n, PRETRAIN_BATCH_SIZE):
            idx = perm[start:start + PRETRAIN_BATCH_SIZE]
            st = torch.from_numpy(states_arr[idx])
            act = torch.from_numpy(actions_arr[idx])
            ret = torch.from_numpy(returns_arr[idx])

            q_all = online(st)
            q_demo = q_all.gather(1, act[:, None]).squeeze(1)
            td_loss = nn.functional.smooth_l1_loss(q_demo, ret)

            # Large-margin loss over valid non-demo actions, upweighting rare non-KEEP decisions.
            q_masked = mask_valid_actions(q_all, st, mask_edge_actions=True, mask_airborne=True)
            q_with_margin = q_masked + PRETRAIN_MARGIN
            q_with_margin.scatter_(1, act[:, None], -torch.inf)
            max_other = q_with_margin.max(dim=1).values
            valid_other = torch.isfinite(max_other)
            if valid_other.any():
                sample_w = torch.where(act[valid_other] != 0, PRETRAIN_ACTION_WEIGHT, 1.0)
                margin_loss = (sample_w * torch.relu(max_other[valid_other] - q_demo[valid_other])).mean()
            else:
                margin_loss = q_demo.new_tensor(0.0)

            loss = td_loss + PRETRAIN_MARGIN_WEIGHT * margin_loss
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(online.parameters(), 10.0)
            optimizer.step()

            total_loss += float(loss.item())
            total_td += float(td_loss.item())
            total_margin += float(margin_loss.item())
            batches += 1
        print(
            f"[pretrain] epoch {epoch:>2}/{epochs} | loss={total_loss/batches:.4f} "
            f"(mc_value={total_td/batches:.4f}, margin={total_margin/batches:.4f})",
            flush=True,
        )


def evaluate_val(runner, policy, ticks_per_action: int, *, use_theme_kits: bool = False) -> dict:
    rows = []
    for seed in ENDLESS_VAL_SEEDS:
        recent = deque(maxlen=TRACE_WINDOW)
        result = run_episode(
            runner, seed, policy, course="ENDLESS",
            duration_seconds=ENDLESS_VAL_DURATION_SECONDS,
            five_actions=True,
            difficulty=ENDLESS_DIFFICULTY,
            pickup_obs=True,
            auto_capsule_revive=True,
            extended_obs=True,
            ticks_per_action=ticks_per_action,
            use_theme_kits=use_theme_kits,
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
        })
    episodes = len(rows)
    total_dist = sum(r["distance_m"] for r in rows)
    total_coins = sum(r["coins"] for r in rows)
    total_actions = sum(r["total_actions"] for r in rows)
    total_minutes = sum(r["physics_ticks"] for r in rows) / (60 * PHYSICS_TICKS_PER_SECOND)
    apm = total_actions / total_minutes if total_minutes else 0.0
    greedy_rate = sum(r["greedy_deaths"] for r in rows) / episodes
    cols = Counter(r["collision_type"] for r in rows if not r["completed"])
    return {
        "episodes": episodes,
        "mean_distance_m": round(total_dist / episodes, 3),
        "median_distance_m": round(median(r["distance_m"] for r in rows), 3),
        "max_distance_m": round(max(r["distance_m"] for r in rows), 3),
        "mean_coins": round(total_coins / episodes, 3),
        "coins_per_100m": round(total_coins * 100.0 / total_dist, 3) if total_dist else 0.0,
        "mean_score": round(mean(r["score"] for r in rows), 2),
        "greedy_deaths": sum(r["greedy_deaths"] for r in rows),
        "greedy_death_rate": round(greedy_rate, 4),
        "survived_30s": sum(r["survived_30s"] for r in rows),
        "reached_800m": sum(r["reached_800m"] for r in rows),
        "completed_full": sum(r["completed"] for r in rows),
        "actions_per_minute": round(apm, 3),
        "cols_jump": cols["JUMP"],
        "cols_slide": cols["SLIDE"],
        "cols_lane": cols["CHANGE_LANE"],
        "cols_container": cols["CONTAINER"],
    }


def validation_rank(summary: dict) -> tuple:
    apm_ok = summary["actions_per_minute"] <= MAX_APM_GUARD
    greedy_ok = summary["greedy_death_rate"] <= MAX_GREEDY_DEATH_RATE_GUARD
    return (
        int(apm_ok and greedy_ok),
        int(apm_ok),
        summary["mean_distance_m"],
        summary["reached_800m"],
        summary["survived_30s"],
    )


def save_checkpoint(path: Path, online: nn.Module, seed: int, step: int,
                    ticks_per_action: int, val_summary: dict, *, mask_roof_sidestep: bool = False):
    path.parent.mkdir(parents=True, exist_ok=True)
    torch.save(
        {
            "format_version": CHECKPOINT_VERSION,
            "obs_version": OBS_VERSION_V3,
            "course": "ENDLESS_V3",
            "architecture": "dueling",
            "network_shape": network_shape("ENDLESS_V3"),
            "model_state": online.state_dict(),
            "training_seed": seed,
            "step": step,
            "mask_edge_actions": True,
            "mask_airborne": True,
            "mask_roof_sidestep": bool(mask_roof_sidestep),
            "ticks_per_action": ticks_per_action,
            "gamma": GAMMA,
            "n_step": N_STEP,
            "validation_summary": val_summary,
        },
        path,
    )


def train_v3(output: Path, steps: int, demo_steps: int, pretrain_epochs: int,
             seed: int, ticks_per_action: int,
             validation_interval: int, first_validation_step: int, force: bool = False,
             *, initial_checkpoint: Path | None = None, use_theme_kits: bool = False,
             mask_roof_sidestep: bool = False, extended_speed_offsets: bool = False,
             coin_reward: float = COIN_REWARD, item_bonus_scale: float = 1.0,
             lr_start: float = LR_START, lr_end: float = LR_END,
             epsilon_start: float = EPSILON_START, epsilon_end: float = EPSILON_END,
             replay_warmup: int | None = None):
    if output.exists():
        if not force:
            raise FileExistsError(f"Output directory already exists: {output}")
        shutil.rmtree(output)
    output.mkdir(parents=True)
    ckpt_dir = output / "checkpoints"
    ckpt_dir.mkdir(parents=True)

    torch.set_num_threads(1)
    torch.manual_seed(seed)
    torch.use_deterministic_algorithms(True)
    explore_rng = random.Random(seed ^ 0x52A8)

    online = make_network("ENDLESS_V3", architecture="dueling")
    if initial_checkpoint is not None:
        ckpt = torch.load(initial_checkpoint, map_location="cpu", weights_only=True)
        if ckpt.get("course") != "ENDLESS_V3" or tuple(ckpt.get("network_shape", ())) != network_shape("ENDLESS_V3"):
            raise ValueError(f"Incompatible initial checkpoint for ENDLESS_V3: {initial_checkpoint}")
        online.load_state_dict(ckpt["model_state"])
    target = make_network("ENDLESS_V3", architecture="dueling")
    replay = NStepReplayBuffer(seed, ENDLESS_V3_INPUT_SIZE, capacity=REPLAY_CAPACITY,
                               batch_size=BATCH_SIZE, n_step=N_STEP, gamma=GAMMA)
    policy = greedy_policy(
        online, mask_edge_actions=True, course="ENDLESS_V3",
        pickups=True, obs_version=OBS_VERSION_V3, mask_airborne=True,
        mask_roof_sidestep=mask_roof_sidestep,
        ticks_per_action=ticks_per_action,
    )

    speed_offsets = EXTENDED_ENDLESS_SPEED_OFFSETS if extended_speed_offsets else ENDLESS_SPEED_OFFSETS
    reset_fn, starts = make_curriculum(
        seed, ticks_per_action, use_theme_kits=use_theme_kits, speed_offsets=speed_offsets
    )
    recent_losses = deque(maxlen=1_000)
    recent_distances = deque(maxlen=100)
    episodes = 0
    best_rank = None
    best_step = None
    best_summary = None
    t_start = time.monotonic()

    command = java_command()
    with (
        Runner(command) as runner,
        Runner(command) as validator,
        (output / "training.csv").open("w", newline="", encoding="utf-8") as log_file,
    ):
        writer = None

        def run_validation(step: int, epsilon: float, lr_val: float):
            nonlocal best_rank, best_step, best_summary, writer
            summary = evaluate_val(validator, policy, ticks_per_action, use_theme_kits=use_theme_kits)
            rank = validation_rank(summary)
            improved = best_rank is None or rank > best_rank
            save_checkpoint(
                ckpt_dir / f"step-{step}.pt", online, seed, step, ticks_per_action, summary,
                mask_roof_sidestep=mask_roof_sidestep,
            )
            if improved:
                best_rank = rank
                best_step = step
                best_summary = summary
                save_checkpoint(
                    output / "model.pt", online, seed, step, ticks_per_action, summary,
                    mask_roof_sidestep=mask_roof_sidestep,
                )
            row = {
                "step": step,
                "episodes": episodes,
                "epsilon": f"{epsilon:.4f}",
                "lr": f"{lr_val:.6f}",
                "mean_td_loss": f"{mean(recent_losses):.6f}" if recent_losses else "",
                "train_mean_distance_m": f"{mean(recent_distances):.2f}" if recent_distances else "",
                "elapsed_s": f"{time.monotonic() - t_start:.1f}",
                **summary,
                "checkpoint": "best" if improved else "",
            }
            if writer is None:
                writer = csv.DictWriter(log_file, fieldnames=list(row.keys()))
                writer.writeheader()
            writer.writerow(row)
            log_file.flush()
            print(
                f"[v3] step {step:>7}/{steps} ({row['elapsed_s']}s) | "
                f"val mean={summary['mean_distance_m']:7.2f}m med={summary['median_distance_m']:6.1f}m "
                f"30s={summary['survived_30s']}/50 800m={summary['reached_800m']}/50 full={summary['completed_full']}/50 "
                f"coins={summary['mean_coins']:.1f} apm={summary['actions_per_minute']:.1f} "
                f"cols(J/S/L/C)={summary['cols_jump']}/{summary['cols_slide']}/{summary['cols_lane']}/{summary['cols_container']}"
                f"{' | BEST' if improved else ''}",
                flush=True,
            )

        # Stage 1: Calibrated DQfD pretraining on training-seed v3_rule rollouts
        if demo_steps > 0 and pretrain_epochs > 0:
            states_arr, actions_arr, returns_arr = collect_demonstrations(
                runner, replay, demo_steps, seed, ticks_per_action
            )
            pretrain_dqfd(online, states_arr, actions_arr, returns_arr, pretrain_epochs, seed)
        target.load_state_dict(online.state_dict())
        target.eval()
        run_validation(0, epsilon_start, PRETRAIN_LR if demo_steps > 0 else lr_start)

        # Stage 2: Pure Dueling N-step DDQN RL fine-tuning
        optimizer = torch.optim.Adam(online.parameters(), lr=lr_start)
        if replay_warmup is not None:
            warmup_needed = int(replay_warmup)
        elif initial_checkpoint is not None and demo_steps == 0:
            warmup_needed = 20_000
        elif replay.count >= BATCH_SIZE:
            warmup_needed = 0
        else:
            warmup_needed = 2_000
        total_updates = max(1, max(0, steps - warmup_needed) // UPDATE_INTERVAL)
        scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=total_updates, eta_min=lr_end)

        res = reset_fn(runner)
        obs = res["observation"]
        prev_action = 0
        prev_coins = 0
        prev_pickups = {}
        prev_revives = 0
        state = encode_observation_v3(obs, prev_action)
        decay_steps = max(1, int(steps * EPSILON_DECAY_FRACTION))

        for step in range(1, steps + 1):
            epsilon = epsilon_start - (epsilon_start - epsilon_end) * min(1.0, (step - 1) / decay_steps)
            if initial_checkpoint is not None and step < warmup_needed:
                epsilon = min(epsilon, 0.02)
            if explore_rng.random() < epsilon:
                action = explore_rng.choice(valid_exploration_actions(obs, mask_roof_sidestep=mask_roof_sidestep))
            else:
                with torch.inference_mode():
                    st = torch.from_numpy(state)
                    vals = online(st.unsqueeze(0)).squeeze(0)
                    vals = mask_valid_actions(
                        vals, st, mask_edge_actions=True, mask_airborne=True,
                        mask_roof_sidestep=mask_roof_sidestep,
                    )
                    action = int(vals.argmax().item())

            next_res = runner.step(action)
            next_obs = next_res["observation"]
            next_state = encode_observation_v3(next_obs, action)
            done = bool(next_res["terminated"] or next_res["truncated"])
            reward, prev_coins, prev_pickups, prev_revives = compute_v3_reward(
                next_res, action, obs["lane"], next_obs["lane"],
                prev_coins, prev_pickups, prev_revives,
                coin_reward=coin_reward, item_bonus_scale=item_bonus_scale,
            )
            replay.add_step(state, action, reward, next_state, next_res["terminated"], done)

            if step >= warmup_needed and step % UPDATE_INTERVAL == 0:
                loss = optimize(
                    online, target, optimizer, replay,
                    mask_edge_actions=True, mask_airborne=True,
                    mask_roof_sidestep=mask_roof_sidestep, device="cpu",
                )
                recent_losses.append(loss)
                scheduler.step()
                soft_update(target, online, TAU)

            if done:
                episodes += 1
                recent_distances.append(next_res["distanceMeters"])
                res = reset_fn(runner)
                obs = res["observation"]
                prev_action = 0
                prev_coins = 0
                prev_pickups = {}
                prev_revives = 0
                state = encode_observation_v3(obs, prev_action)
            else:
                obs, state, prev_action = next_obs, next_state, action

            if (step >= first_validation_step and step % validation_interval == 0) or step == steps:
                run_validation(step, epsilon, optimizer.param_groups[0]["lr"])

    meta = {
        "steps": steps,
        "demo_steps": demo_steps,
        "pretrain_epochs": pretrain_epochs,
        "seed": seed,
        "ticks_per_action": ticks_per_action,
        "initial_checkpoint": str(initial_checkpoint) if initial_checkpoint is not None else None,
        "use_theme_kits": use_theme_kits,
        "mask_roof_sidestep": mask_roof_sidestep,
        "extended_speed_offsets": extended_speed_offsets,
        "speed_offsets": list(speed_offsets),
        "replay_warmup": warmup_needed,
        "gamma": GAMMA,
        "n_step": N_STEP,
        "lr_start": lr_start,
        "lr_end": lr_end,
        "epsilon_start": epsilon_start,
        "epsilon_end": epsilon_end,
        "elapsed_seconds": round(time.monotonic() - t_start, 2),
        "selected_step": best_step,
        "best_validation": best_summary,
        "start_counts": dict(starts),
        "rewards": {
            "crash_total": -1.0 - EXTRA_CRASH_PENALTY,
            "revive_total": -1.0 - EXTRA_REVIVE_PENALTY,
            "lane_change_cost": LANE_CHANGE_COST,
            "jump_cost": JUMP_COST,
            "slide_cost": SLIDE_COST,
            "coin_reward": coin_reward,
            "item_bonus_scale": item_bonus_scale,
            "item_bonuses": {k: round(v * item_bonus_scale, 4) for k, v in ITEM_PICKUP_BONUSES.items()},
        },
    }
    (output / "curriculum.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    print(f"Best model: {(output / 'model.pt').resolve()} (step={best_step})", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--steps", type=int, default=DEFAULT_STEPS)
    parser.add_argument("--demo-steps", type=int, default=DEFAULT_DEMO_STEPS)
    parser.add_argument("--pretrain-epochs", type=int, default=DEFAULT_PRETRAIN_EPOCHS)
    parser.add_argument("--seed", type=int, default=DEFAULT_SEED)
    parser.add_argument("--ticks-per-action", type=int, default=DEFAULT_TICKS_PER_ACTION)
    parser.add_argument("--validation-interval", type=int, default=VALIDATION_INTERVAL)
    parser.add_argument("--first-validation-step", type=int, default=FIRST_VALIDATION_STEP)
    parser.add_argument("--initial-checkpoint", type=Path, default=None)
    parser.add_argument("--use-theme-kits", action="store_true")
    parser.add_argument("--mask-roof-sidestep", action="store_true")
    parser.add_argument("--extended-speed-offsets", action="store_true")
    parser.add_argument("--coin-reward", type=float, default=COIN_REWARD)
    parser.add_argument("--item-bonus-scale", type=float, default=1.0)
    parser.add_argument("--lr-start", type=float, default=LR_START)
    parser.add_argument("--lr-end", type=float, default=LR_END)
    parser.add_argument("--epsilon-start", type=float, default=EPSILON_START)
    parser.add_argument("--epsilon-end", type=float, default=EPSILON_END)
    parser.add_argument("--replay-warmup", type=int, default=None)
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()
    train_v3(
        args.output, args.steps, args.demo_steps, args.pretrain_epochs,
        args.seed, args.ticks_per_action,
        args.validation_interval, args.first_validation_step, force=args.force,
        initial_checkpoint=args.initial_checkpoint,
        use_theme_kits=args.use_theme_kits,
        mask_roof_sidestep=args.mask_roof_sidestep,
        extended_speed_offsets=args.extended_speed_offsets,
        coin_reward=args.coin_reward,
        item_bonus_scale=args.item_bonus_scale,
        lr_start=args.lr_start,
        lr_end=args.lr_end,
        epsilon_start=args.epsilon_start,
        epsilon_end=args.epsilon_end,
        replay_warmup=args.replay_warmup,
    )


if __name__ == "__main__":
    main()
