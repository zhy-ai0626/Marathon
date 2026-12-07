"""Train a DQN policy in the same Java environment as the baseline policies."""

import argparse
import csv
from math import isfinite
import random
import statistics
from collections import deque
from pathlib import Path

import numpy as np
import torch
from torch import nn

from runner import JUMP, LEFT, RIGHT, ROOT, SLIDE, Runner, java_command, run_episode


COURSE_SEEDS = {
    "LANE_BLOCKS": (range(10_000), range(20_000, 20_050)),
    "LANE_WEAVE": (range(41_000, 51_000), range(51_000, 51_050)),
    "MIXED_ACTIONS": (range(61_000, 71_000), range(71_000, 71_050)),
}
INPUT_SIZE = 8
ACTION_COUNT = 3
MIXED_INPUT_SIZE = 25
MIXED_ACTION_COUNT = 5
PICKUP_ITEM_TYPES = ("MAGNET", "ENERGY_DRINK", "TREADMILL", "REVIVAL_CAPSULE", "RANDOM_ITEM")
PICKUP_EXTRA_INPUT_SIZE = 32
ENDLESS_PICKUP_INPUT_SIZE = MIXED_INPUT_SIZE + PICKUP_EXTRA_INPUT_SIZE
ENDLESS_PICKUP_HIDDEN_SIZE = 128
ENDLESS_V3_INPUT_SIZE = 122
ENDLESS_V3_HIDDEN_SIZE = 256
MAGNET_DURATION_SECONDS = 10.0
BOOST_DURATION_SECONDS = 3.0
MULTIPLIER_DURATION_SECONDS = 10.0
OBS_VERSION_V1 = 1
OBS_VERSION_V2 = 2
OBS_VERSION_V3 = 3
OBSTACLE_TYPES = ("NONE", "LANE_BLOCK", "JUMP_OBSTACLE", "SLIDE_OBSTACLE")
LEFT_LANE_FEATURE = 1
RIGHT_LANE_FEATURE = 3
Y_NORM_FEATURE = 6
VEL_Y_NORM_FEATURE = 7
FLOOR_Y_NORM_FEATURE = 8
ON_ELEVATED_FEATURE = 12
ROOF_CLEARANCE_HEIGHT_M = 0.15
DISCOUNT = 0.99
BATCH_SIZE = 64
REPLAY_SIZE = 50_000
WARMUP_STEPS = 1_000
UPDATE_INTERVAL = 4
TARGET_INTERVAL = 1_000
CHECKPOINT_VERSION = 1
VERTICAL_VALIDATION_MIN_COMPLETION_PERCENT = 98


def encode_observation(observation, course="LANE_BLOCKS", *, pickups=False):
    lane = observation["lane"]
    speed = observation["speed"]
    distances = observation["obstacleDistances"]
    use_pickups = pickups or course == "ENDLESS_PICKUP"
    features = [
        observation["x"] / 4.0,
        float(lane == -1),
        float(lane == 0),
        float(lane == 1),
        speed / 30.0,
        *(distance / 60.0 for distance in distances),
    ]
    if course == "MIXED_ACTIONS" or use_pickups:
        # A separate short-horizon scale retains precision in the timing window.
        reaction_distance = max(speed * 0.55, 1.0)
        features.extend(min(distance / reaction_distance, 1.0) for distance in distances)
        features.extend((observation["y"] / 3.3, float(observation["sliding"])))
        for obstacle in observation["obstacleTypes"]:
            features.extend(float(obstacle == category) for category in OBSTACLE_TYPES)
    if use_pickups:
        p = observation.get("pickups")
        if p is None:
            features.extend((1.0, 1.0, 1.0))
            features.extend((0.0, 0.0, 0.0))
            features.extend((0.0, 0.0, 0.0))
            features.extend((1.0, 1.0, 1.0))
            features.extend([0.0] * (3 * len(PICKUP_ITEM_TYPES)))
            features.extend((0.0, 0.0, 0.0))
            features.append(speed / 30.0)
            features.append(0.0)
        else:
            features.extend(min(float(d) / 60.0, 1.0) for d in p["coinDistances"])
            features.extend(min(float(c) / 10.0, 1.0) for c in p["coinCounts30m"])
            features.extend(float(bool(h)) for h in p["coinHigh"])
            features.extend(min(float(d) / 60.0, 1.0) for d in p["itemDistances"])
            for item_type in p["itemTypes"]:
                features.extend(float(item_type == category) for category in PICKUP_ITEM_TYPES)
            features.extend((
                min(float(p["magnetRemaining"]) / MAGNET_DURATION_SECONDS, 1.0),
                min(float(p["boostRemaining"]) / BOOST_DURATION_SECONDS, 1.0),
                min(float(p["multiplierRemaining"]) / MULTIPLIER_DURATION_SECONDS, 1.0),
                float(p["baseSpeed"]) / 30.0,
                min(float(p["capsules"]), 1.0),
            ))
    return np.asarray(features, dtype=np.float32)


def encode_observation_v3(observation, prev_action=0):
    """Encode extended v3 observation with Top-2 obstacles, vertical physics, ego slots, and prev_action."""
    lane = int(observation["lane"])
    speed = float(observation["speed"])
    distances = observation["obstacleDistances"]
    obs_types = observation.get("obstacleTypes") or ["NONE", "NONE", "NONE"]
    y = float(observation.get("y", 0.0))
    sliding = bool(observation.get("sliding", False))
    ext = observation.get("extended") or {}
    tails = ext.get("obstacleTailDistances") or [0.0, 0.0, 0.0]
    dists2 = ext.get("secondObstacleDistances") or [60.0, 60.0, 60.0]
    types2 = ext.get("secondObstacleTypes") or ["NONE", "NONE", "NONE"]
    vel_y = float(ext.get("velocityY", 0.0))
    slide_rem = float(ext.get("slideRemaining", 0.0))
    floor_y = float(ext.get("floorY", 0.0))
    p = observation.get("pickups")
    base_speed = float(p["baseSpeed"]) if p is not None else speed
    grounded = abs(y - floor_y) <= 0.05
    on_elevated = floor_y > 0.05
    ttc_window = max(speed * 0.60, 1.0)

    # 1. Global player state + prev_action (18 dims)
    features = [
        float(observation["x"]) / 4.0,
        float(lane == -1),
        float(lane == 0),
        float(lane == 1),
        speed / 35.0,
        base_speed / 35.0,
        y / 3.3,
        vel_y / 20.0,
        floor_y / 3.3,
        float(grounded),
        float(sliding),
        min(slide_rem / 0.75, 1.0),
        float(on_elevated),
    ]
    features.extend(float(prev_action == a) for a in range(MIXED_ACTION_COUNT))

    # 2. Absolute 3-lane Top-1 & Top-2 obstacle block (3 * 13 = 39 dims)
    for i in range(3):
        d1 = float(distances[i])
        d2 = float(dists2[i])
        t1 = obs_types[i]
        t2 = types2[i]
        features.extend((
            min(d1 / 60.0, 1.0),
            min(d1 / 15.0, 1.0),
            min(d1 / ttc_window, 1.0),
            min(float(tails[i]) / 15.0, 1.0),
        ))
        features.extend(float(t1 == cat) for cat in OBSTACLE_TYPES)
        features.append(min(d2 / 60.0, 1.0))
        features.extend(float(t2 == cat) for cat in OBSTACLE_TYPES)

    # 3. Ego-centric relative 3-slot summary: current (0), left (-1), right (+1) (3 * 11 = 33 dims)
    cur_idx = lane + 1
    for offset in (0, -1, 1):
        target = cur_idx + offset
        if 0 <= target < 3:
            d1 = float(distances[target])
            d2 = float(dists2[target])
            t1 = obs_types[target]
            t2 = types2[target]
            features.extend((
                1.0,
                min(d1 / 15.0, 1.0),
                min(d1 / ttc_window, 1.0),
                min(float(tails[target]) / 15.0, 1.0),
            ))
            features.extend(float(t1 == cat) for cat in OBSTACLE_TYPES)
            features.extend((
                min(d2 / 30.0, 1.0),
                float(t2 == "LANE_BLOCK"),
                float(t2 in ("JUMP_OBSTACLE", "SLIDE_OBSTACLE")),
            ))
        else:
            features.extend((0.0, 0.0, 0.0, 1.0))
            features.extend((0.0, 1.0, 0.0, 0.0))  # out-of-bounds wall = LANE_BLOCK
            features.extend((0.0, 1.0, 0.0))

    # 4. Pickup & active effect block (32 dims)
    if p is None:
        features.extend((1.0, 1.0, 1.0))
        features.extend((0.0, 0.0, 0.0))
        features.extend((0.0, 0.0, 0.0))
        features.extend((1.0, 1.0, 1.0))
        features.extend([0.0] * (3 * len(PICKUP_ITEM_TYPES)))
        features.extend((0.0, 0.0, 0.0))
        features.append(speed / 30.0)
        features.append(0.0)
    else:
        features.extend(min(float(d) / 60.0, 1.0) for d in p["coinDistances"])
        features.extend(min(float(c) / 10.0, 1.0) for c in p["coinCounts30m"])
        features.extend(float(bool(h)) for h in p["coinHigh"])
        features.extend(min(float(d) / 60.0, 1.0) for d in p["itemDistances"])
        for item_type in p["itemTypes"]:
            features.extend(float(item_type == category) for category in PICKUP_ITEM_TYPES)
        features.extend((
            min(float(p["magnetRemaining"]) / MAGNET_DURATION_SECONDS, 1.0),
            min(float(p["boostRemaining"]) / BOOST_DURATION_SECONDS, 1.0),
            min(float(p["multiplierRemaining"]) / MULTIPLIER_DURATION_SECONDS, 1.0),
            float(p["baseSpeed"]) / 30.0,
            min(float(p["capsules"]), 1.0),
        ))
    return np.asarray(features, dtype=np.float32)


def network_shape(course):
    if course == "ENDLESS_V3":
        return ENDLESS_V3_INPUT_SIZE, ENDLESS_V3_HIDDEN_SIZE, MIXED_ACTION_COUNT
    if course == "ENDLESS_PICKUP":
        return ENDLESS_PICKUP_INPUT_SIZE, ENDLESS_PICKUP_HIDDEN_SIZE, MIXED_ACTION_COUNT
    if course == "MIXED_ACTIONS":
        return MIXED_INPUT_SIZE, 96, MIXED_ACTION_COUNT
    return INPUT_SIZE, 64, ACTION_COUNT


class DuelingQNetwork(nn.Module):
    def __init__(self, input_size, hidden_size, action_count):
        super().__init__()
        self.trunk = nn.Sequential(
            nn.Linear(input_size, hidden_size),
            nn.LayerNorm(hidden_size),
            nn.ReLU(),
            nn.Linear(hidden_size, hidden_size),
            nn.ReLU(),
        )
        head_hidden = max(64, hidden_size // 2)
        self.value_head = nn.Sequential(
            nn.Linear(hidden_size, head_hidden),
            nn.ReLU(),
            nn.Linear(head_hidden, 1),
        )
        self.advantage_head = nn.Sequential(
            nn.Linear(hidden_size, head_hidden),
            nn.ReLU(),
            nn.Linear(head_hidden, action_count),
        )

    def forward(self, x):
        feat = self.trunk(x)
        val = self.value_head(feat)
        adv = self.advantage_head(feat)
        return val + adv - adv.mean(dim=-1, keepdim=True)


def make_network(course="LANE_BLOCKS", architecture=None):
    input_size, hidden_size, action_count = network_shape(course)
    arch = architecture or ("dueling" if course == "ENDLESS_V3" else "mlp")
    if arch == "dueling":
        return DuelingQNetwork(input_size, hidden_size, action_count)
    return nn.Sequential(
        nn.Linear(input_size, hidden_size),
        nn.ReLU(),
        nn.Linear(hidden_size, hidden_size),
        nn.ReLU(),
        nn.Linear(hidden_size, action_count),
    )


def available_actions(lane, action_count=ACTION_COUNT):
    blocked = LEFT if lane == -1 else RIGHT if lane == 1 else None
    return tuple(action for action in range(action_count) if action != blocked)


def mask_edge_values(values, states):
    blocked = torch.zeros_like(values, dtype=torch.bool)
    blocked[..., LEFT] = states[..., LEFT_LANE_FEATURE].bool()
    blocked[..., RIGHT] = states[..., RIGHT_LANE_FEATURE].bool()
    return values.masked_fill(blocked, -torch.inf)


def mask_valid_actions(values, states, *, mask_edge_actions=True, mask_airborne=False,
                       mask_roof_sidestep=False):
    blocked = torch.zeros_like(values, dtype=torch.bool)
    if mask_edge_actions:
        blocked[..., LEFT] = states[..., LEFT_LANE_FEATURE].bool()
        blocked[..., RIGHT] = states[..., RIGHT_LANE_FEATURE].bool()
    if mask_airborne:
        height_above_floor = (states[..., Y_NORM_FEATURE] - states[..., FLOOR_Y_NORM_FEATURE]) * 3.3
        vy = states[..., VEL_Y_NORM_FEATURE] * 20.0
        airborne_unbufferable = (vy > 0.1) | (height_above_floor > 1.2)
        blocked[..., JUMP] = airborne_unbufferable
        blocked[..., SLIDE] = airborne_unbufferable
    if mask_roof_sidestep and states.shape[-1] >= ENDLESS_V3_INPUT_SIZE:
        on_elevated = states[..., ON_ELEVATED_FEATURE] > 0.5
        height_above_floor = (states[..., Y_NORM_FEATURE] - states[..., FLOOR_Y_NORM_FEATURE]) * 3.3
        lock_lateral = on_elevated & (height_above_floor <= ROOF_CLEARANCE_HEIGHT_M)
        blocked[..., LEFT] = blocked[..., LEFT] | lock_lateral
        blocked[..., RIGHT] = blocked[..., RIGHT] | lock_lateral
    return values.masked_fill(blocked, -torch.inf)


def greedy_policy(network, mask_edge_actions=False, course="LANE_BLOCKS", *, pickups=False,
                  obs_version=None, mask_airborne=False, mask_roof_sidestep=False,
                  ticks_per_action=6, device="cpu"):
    network.eval()
    resolved_obs = (
        int(obs_version) if obs_version is not None
        else (OBS_VERSION_V3 if course == "ENDLESS_V3"
              else (OBS_VERSION_V2 if (pickups or course == "ENDLESS_PICKUP") else OBS_VERSION_V1))
    )
    use_pickups = pickups or resolved_obs >= OBS_VERSION_V2
    prev_action = 0

    def reset():
        nonlocal prev_action
        prev_action = 0

    @torch.inference_mode()
    def choose(observation):
        nonlocal prev_action
        if resolved_obs >= OBS_VERSION_V3:
            vec = encode_observation_v3(observation, prev_action=prev_action)
        else:
            vec = encode_observation(observation, course, pickups=use_pickups)
        state = torch.from_numpy(vec).to(device)
        values = network(state.unsqueeze(0)).squeeze(0)
        if mask_edge_actions or mask_airborne or mask_roof_sidestep:
            values = mask_valid_actions(
                values, state,
                mask_edge_actions=mask_edge_actions,
                mask_airborne=mask_airborne,
                mask_roof_sidestep=mask_roof_sidestep,
            )
        action = int(values.argmax().item())
        prev_action = action
        return action

    choose.reset = reset
    choose.obs_version = resolved_obs
    choose.extended_obs = resolved_obs >= OBS_VERSION_V3
    choose.pickup_obs = use_pickups
    choose.ticks_per_action = int(ticks_per_action)
    return choose


def load_policy(model_path, *, mask_roof_sidestep=None):
    """Load a portable checkpoint and return a greedy observation-to-action policy."""
    torch.set_num_threads(1)
    checkpoint = torch.load(model_path, map_location="cpu", weights_only=True)
    if checkpoint["format_version"] != CHECKPOINT_VERSION:
        raise ValueError("Unsupported DQN checkpoint format")
    course = checkpoint.get("course", "LANE_BLOCKS")
    if course not in (*COURSE_SEEDS, "ENDLESS_PICKUP", "ENDLESS_V3"):
        raise ValueError(f"Unsupported DQN course in checkpoint: {course}")
    expected_shape = network_shape(course)
    if tuple(checkpoint.get("network_shape", expected_shape)) != expected_shape:
        raise ValueError(f"Unsupported DQN architecture for {course}")
    obs_version = int(checkpoint.get("obs_version", OBS_VERSION_V1))
    use_pickups = obs_version >= OBS_VERSION_V2 or course in ("ENDLESS_PICKUP", "ENDLESS_V3")
    architecture = checkpoint.get("architecture", "dueling" if course == "ENDLESS_V3" else "mlp")
    network = make_network(course, architecture=architecture)
    network.load_state_dict(checkpoint["model_state"])
    effective_roof_mask = (
        bool(checkpoint.get("mask_roof_sidestep", False))
        if mask_roof_sidestep is None else bool(mask_roof_sidestep)
    )
    return greedy_policy(
        network,
        checkpoint.get("mask_edge_actions", False),
        course,
        pickups=use_pickups,
        obs_version=obs_version,
        mask_airborne=bool(checkpoint.get("mask_airborne", False)),
        mask_roof_sidestep=effective_roof_mask,
        ticks_per_action=int(checkpoint.get("ticks_per_action", 6)),
    )


class ReplayBuffer:
    def __init__(self, seed, input_size=INPUT_SIZE, capacity=REPLAY_SIZE, batch_size=BATCH_SIZE):
        self.capacity = capacity
        self.batch_size = batch_size
        self.states = np.empty((capacity, input_size), dtype=np.float32)
        self.next_states = np.empty_like(self.states)
        self.actions = np.empty(capacity, dtype=np.int64)
        self.rewards = np.empty(capacity, dtype=np.float32)
        self.terminated = np.empty(capacity, dtype=np.bool_)
        self.discounts = np.full(capacity, DISCOUNT, dtype=np.float32)
        self.count = 0
        self.rng = np.random.default_rng(seed)

    def add(self, state, action, reward, next_state, terminated, discount=DISCOUNT):
        index = self.count % self.capacity
        self.states[index] = state
        self.next_states[index] = next_state
        self.actions[index] = action
        self.rewards[index] = reward
        self.terminated[index] = terminated
        self.discounts[index] = discount
        self.count += 1

    def sample(self):
        rows = self.rng.integers(min(self.count, self.capacity), size=self.batch_size)
        return (
            torch.from_numpy(self.states[rows]),
            torch.from_numpy(self.actions[rows]),
            torch.from_numpy(self.rewards[rows]),
            torch.from_numpy(self.next_states[rows]),
            torch.from_numpy(self.terminated[rows]),
            torch.from_numpy(self.discounts[rows]),
        )


class NStepReplayBuffer(ReplayBuffer):
    """Replay buffer accumulating n-step discounted returns per episode."""

    def __init__(self, seed, input_size, capacity=300_000, batch_size=128, n_step=3, gamma=DISCOUNT):
        super().__init__(seed, input_size, capacity, batch_size=batch_size)
        self.n_step = int(n_step)
        self.gamma = float(gamma)
        self._window = deque()

    def add_step(self, state, action, reward, next_state, terminated, episode_done):
        self._window.append((state, action, float(reward), next_state, bool(terminated)))
        if len(self._window) == self.n_step:
            self._commit_front()
        if episode_done:
            while self._window:
                self._commit_front()

    def _commit_front(self):
        total_reward = 0.0
        power = 1.0
        for _, _, r, _, _ in self._window:
            total_reward += power * r
            power *= self.gamma
        s0, a0, _, _, _ = self._window[0]
        _, _, _, s_last, term_last = self._window[-1]
        super().add(s0, a0, total_reward, s_last, term_last, discount=power)
        self._window.popleft()


def optimize(online, target, optimizer, replay, mask_edge_actions=False, *,
             mask_airborne=False, mask_roof_sidestep=False, device="cpu"):
    batch = replay.sample()
    if len(batch) == 5:
        states, actions, rewards, next_states, terminated = batch
        discounts = torch.full_like(rewards, DISCOUNT)
    else:
        states, actions, rewards, next_states, terminated, discounts = batch
    if device != "cpu":
        states = states.to(device)
        actions = actions.to(device)
        rewards = rewards.to(device)
        next_states = next_states.to(device)
        terminated = terminated.to(device)
        discounts = discounts.to(device)
    chosen_values = online(states).gather(1, actions[:, None]).squeeze(1)
    with torch.no_grad():
        # Double DQN chooses with the current network and values with the target.
        next_online_values = online(next_states)
        if mask_edge_actions or mask_airborne or mask_roof_sidestep:
            next_online_values = mask_valid_actions(
                next_online_values, next_states,
                mask_edge_actions=mask_edge_actions,
                mask_airborne=mask_airborne,
                mask_roof_sidestep=mask_roof_sidestep,
            )
        next_actions = next_online_values.argmax(dim=1, keepdim=True)
        next_values = target(next_states).gather(1, next_actions).squeeze(1)
        # Timeouts retain the last physical observation and still bootstrap.
        expected = rewards + discounts * next_values * (~terminated)
    loss = nn.functional.smooth_l1_loss(chosen_values, expected)
    optimizer.zero_grad(set_to_none=True)
    loss.backward()
    nn.utils.clip_grad_norm_(online.parameters(), 10.0)
    optimizer.step()
    return loss.item()


def vertical_validation_rank(timeouts, episodes, mean_distance, jump_actions, slide_actions):
    vertical_actions = jump_actions + slide_actions
    if timeouts * 100 >= episodes * VERTICAL_VALIDATION_MIN_COMPLETION_PERCENT:
        return (1, -vertical_actions, -max(jump_actions, slide_actions), timeouts, mean_distance)
    return (0, timeouts, mean_distance, -vertical_actions)


def joint_action_validation_rank(timeouts, episodes, mean_distance, action_counts, action_limits):
    violations = [
        max(0.0, count - limit) / (limit if limit > 0 else 1.0)
        for count, limit in zip(action_counts, action_limits, strict=True)
    ]
    return (
        timeouts == episodes, timeouts, not any(violations),
        -max(violations), -sum(violations), -sum(action_counts), mean_distance,
    )


def shaped_reward(reward, changed_lane, action, lane_change_cost, vertical_action_cost, slide_action_cost=None):
    vertical_cost = slide_action_cost if action == SLIDE and slide_action_cost is not None else vertical_action_cost
    return reward - lane_change_cost * changed_lane - vertical_cost * (action in (JUMP, SLIDE))


def train(steps, seed, output, validation_interval, course="LANE_BLOCKS", lane_change_cost=0.0,
          mask_edge_actions=False, vertical_action_cost=0.0, validation_action_limits=None, slide_action_cost=None,
          *, initial_checkpoint=None, training_reset=None, checkpoint_validator=None, first_validation_step=0,
          coin_reward=0.0):
    torch.set_num_threads(1)
    torch.manual_seed(seed)
    torch.use_deterministic_algorithms(True)
    course_rng = random.Random(seed)
    explore_rng = random.Random(seed ^ 0x52A8)
    if course in COURSE_SEEDS:
        train_seeds, validation_seeds = COURSE_SEEDS[course]
    else:
        if training_reset is None or checkpoint_validator is None:
            raise ValueError(f"Course {course} requires custom training_reset and checkpoint_validator.")
        train_seeds, validation_seeds = (), ()
    input_size, _, action_count = network_shape(course)
    obs_version = OBS_VERSION_V2 if course == "ENDLESS_PICKUP" else OBS_VERSION_V1
    rank_by_efficiency = course != "LANE_BLOCKS" or lane_change_cost > 0 or mask_edge_actions
    online = make_network(course)
    if initial_checkpoint is not None:
        checkpoint = torch.load(initial_checkpoint, map_location="cpu", weights_only=True)
        if (checkpoint.get("format_version") != CHECKPOINT_VERSION or checkpoint.get("course") != course
                or tuple(checkpoint.get("network_shape")) != network_shape(course)):
            raise ValueError(f"Training checkpoint does not match the {course} network.")
        online.load_state_dict(checkpoint["model_state"])
    target = make_network(course)
    target.load_state_dict(online.state_dict())
    target.eval()
    policy = greedy_policy(online, mask_edge_actions, course, pickups=(obs_version >= OBS_VERSION_V2))
    optimizer = torch.optim.Adam(online.parameters(), lr=3e-4)
    replay_capacity = 100_000 if course in ("MIXED_ACTIONS", "ENDLESS_PICKUP") else REPLAY_SIZE
    replay = ReplayBuffer(seed, input_size, replay_capacity)
    recent_losses = deque(maxlen=1_000)
    recent_distances = deque(maxlen=100)
    episodes = 0
    output.mkdir(parents=True, exist_ok=True)
    command = java_command()
    fields = (
        "step", "episodes", "epsilon", "mean_td_loss", "train_mean_distance_m",
        "validation_mean_distance_m", "validation_median_distance_m",
        "validation_timeouts", "validation_episodes", "validation_mean_lane_changes",
        "validation_mean_ignored_edge_actions", "validation_mean_jump_actions", "validation_mean_slide_actions",
        "course", "lane_change_cost", "vertical_action_cost", "mask_edge_actions", "checkpoint",
    )
    if validation_action_limits is not None:
        fields += ("validation_action_limits",)
    if slide_action_cost is not None:
        fields += ("slide_action_cost",)

    def reset(runner):
        if training_reset is not None:
            return training_reset(runner)
        return runner.reset(course_rng.choice(train_seeds), course=course)["observation"]

    with (
        Runner(command) as runner,
        Runner(command) as validator,
        (output / "training.csv").open("w", newline="", encoding="utf-8") as log,
    ):
        writer = csv.DictWriter(log, fieldnames=fields)
        writer.writeheader()
        best = None

        def validate(step, epsilon):
            nonlocal best
            if checkpoint_validator is None:
                results = [run_episode(validator, course_seed, policy, course=course) for course_seed in validation_seeds]
            else:
                results, rank = checkpoint_validator(validator, policy, step)
            distances = [result["distanceMeters"] for result in results]
            mean = statistics.mean(distances)
            timeouts = sum(result["truncated"] for result in results)
            lane_changes = statistics.mean(result["lane_changes"] for result in results)
            ignored_actions = statistics.mean(result["ignored_edge_actions"] for result in results)
            jump_actions = statistics.mean(result.get("jump_actions", 0) for result in results)
            slide_actions = statistics.mean(result.get("slide_actions", 0) for result in results)
            if checkpoint_validator is None:
                if validation_action_limits is not None:
                    rank = joint_action_validation_rank(
                        timeouts, len(results), mean, (lane_changes, jump_actions, slide_actions),
                        validation_action_limits,
                    )
                elif vertical_action_cost > 0 or (slide_action_cost is not None and slide_action_cost > 0):
                    rank = vertical_validation_rank(timeouts, len(results), mean, jump_actions, slide_actions)
                else:
                    rank = (mean, -lane_changes, -ignored_actions, timeouts) if rank_by_efficiency else (mean, timeouts)
            improved = best is None or rank > best
            if improved:
                best = rank
                torch.save(
                    {
                        "format_version": CHECKPOINT_VERSION,
                        "obs_version": obs_version,
                        "model_state": online.state_dict(),
                        "training_seed": seed,
                        "step": step,
                        "course": course,
                        "network_shape": network_shape(course),
                        "lane_change_cost": lane_change_cost,
                        "vertical_action_cost": vertical_action_cost,
                        "mask_edge_actions": mask_edge_actions,
                        "validation_mean_distance_m": mean,
                        "validation_timeouts": timeouts,
                        "validation_mean_lane_changes": lane_changes,
                        "validation_mean_ignored_edge_actions": ignored_actions,
                        "validation_mean_jump_actions": jump_actions,
                        "validation_mean_slide_actions": slide_actions,
                        **({"validation_action_limits": tuple(validation_action_limits)}
                           if validation_action_limits is not None else {}),
                        **({"slide_action_cost": slide_action_cost} if slide_action_cost is not None else {}),
                        **({"coin_reward": coin_reward} if coin_reward > 0 or course == "ENDLESS_PICKUP" else {}),
                    },
                    output / "model.pt",
                )
            writer.writerow(
                {
                    "step": step,
                    "episodes": episodes,
                    "epsilon": f"{epsilon:.4f}",
                    "mean_td_loss": f"{statistics.mean(recent_losses):.6f}" if recent_losses else "",
                    "train_mean_distance_m": f"{statistics.mean(recent_distances):.3f}" if recent_distances else "",
                    "validation_mean_distance_m": f"{mean:.3f}",
                    "validation_median_distance_m": f"{statistics.median(distances):.3f}",
                    "validation_timeouts": timeouts,
                    "validation_episodes": len(results),
                    "validation_mean_lane_changes": f"{lane_changes:.3f}",
                    "validation_mean_ignored_edge_actions": f"{ignored_actions:.3f}",
                    "validation_mean_jump_actions": f"{jump_actions:.3f}",
                    "validation_mean_slide_actions": f"{slide_actions:.3f}",
                    "course": course,
                    "lane_change_cost": lane_change_cost,
                    "vertical_action_cost": vertical_action_cost,
                    "mask_edge_actions": mask_edge_actions,
                    "checkpoint": "best" if improved else "",
                    **({"validation_action_limits": " ".join(map(str, validation_action_limits))}
                       if validation_action_limits is not None else {}),
                    **({"slide_action_cost": slide_action_cost} if slide_action_cost is not None else {}),
                }
            )
            log.flush()
            print(
                f"step {step:>7} | validation mean {mean:7.2f} m | "
                f"timeouts {timeouts}/{len(results)} | lane changes {lane_changes:.1f} | "
                f"ignored edge {ignored_actions:.1f} | jumps {jump_actions:.1f} | "
                f"slides {slide_actions:.1f}{' | saved' if improved else ''}",
                flush=True,
            )

        if first_validation_step == 0:
            validate(0, 1.0)
        observation = reset(runner)
        prev_coins = 0
        state = encode_observation(observation, course)
        decay_steps = max(1, int(steps * 0.70))
        for step in range(1, steps + 1):
            epsilon = 1.0 - 0.95 * min(1.0, (step - 1) / decay_steps)
            if explore_rng.random() < epsilon:
                action = (explore_rng.choice(available_actions(observation["lane"], action_count)) if mask_edge_actions
                          else explore_rng.randrange(action_count))
            else:
                action = policy(observation)
            result = runner.step(action)
            next_observation = result["observation"]
            next_state = encode_observation(next_observation, course)
            changed_lane = next_observation["lane"] != observation["lane"]
            current_coins = int(result.get("runCoinsEarned", 0))
            delta_coins = max(0, current_coins - prev_coins)
            prev_coins = current_coins
            reward = (
                shaped_reward(result["reward"], changed_lane, action,
                              lane_change_cost, vertical_action_cost, slide_action_cost)
                + coin_reward * delta_coins
            )
            replay.add(state, action, reward, next_state, result["terminated"])
            if step >= WARMUP_STEPS and step % UPDATE_INTERVAL == 0:
                recent_losses.append(optimize(online, target, optimizer, replay, mask_edge_actions))
            if step % TARGET_INTERVAL == 0:
                target.load_state_dict(online.state_dict())
            if result["terminated"] or result["truncated"]:
                episodes += 1
                recent_distances.append(result["distanceMeters"])
                observation = reset(runner)
                prev_coins = 0
                state = encode_observation(observation, course)
            else:
                observation, state = next_observation, next_state
            if (step >= first_validation_step and step % validation_interval == 0) or step == steps:
                validate(step, epsilon)
    print(f"Best validation checkpoint: {(output / 'model.pt').resolve()}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--steps", type=int, default=100_000)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--validation-interval", type=int, default=10_000)
    parser.add_argument("--course", choices=COURSE_SEEDS, default="LANE_BLOCKS")
    parser.add_argument("--lane-change-cost", type=float, default=0.0,
                        help="Reward deducted for each lane change that occurred.")
    parser.add_argument("--vertical-action-cost", type=float, default=0.0,
                        help="Reward deducted for each jump or slide command in MIXED_ACTIONS.")
    parser.add_argument("--slide-action-cost", type=float,
                        help="Override the cost of each issued slide command in MIXED_ACTIONS.")
    parser.add_argument("--mask-edge-actions", action="store_true",
                        help="Exclude outward moves at the edges during training and inference.")
    parser.add_argument("--validation-action-limits", nargs=3, type=float, metavar=("LANE", "JUMP", "SLIDE"),
                        help="Mean action limits for MIXED_ACTIONS checkpoint selection after completion count.")
    args = parser.parse_args()
    if args.steps < 1 or args.validation_interval < 1:
        parser.error("--steps and --validation-interval must be positive")
    if not 0 <= args.seed < 2**32:
        parser.error("--seed must be an unsigned 32-bit integer")
    if not isfinite(args.lane_change_cost) or args.lane_change_cost < 0:
        parser.error("--lane-change-cost must be finite and nonnegative")
    if not isfinite(args.vertical_action_cost) or args.vertical_action_cost < 0:
        parser.error("--vertical-action-cost must be finite and nonnegative")
    if args.vertical_action_cost > 0 and args.course != "MIXED_ACTIONS":
        parser.error("--vertical-action-cost requires --course MIXED_ACTIONS")
    if args.slide_action_cost is not None:
        if not isfinite(args.slide_action_cost) or args.slide_action_cost < 0:
            parser.error("--slide-action-cost must be finite and nonnegative")
        if args.course != "MIXED_ACTIONS":
            parser.error("--slide-action-cost requires --course MIXED_ACTIONS")
    if args.validation_action_limits is not None:
        if args.course != "MIXED_ACTIONS":
            parser.error("--validation-action-limits requires --course MIXED_ACTIONS")
        if any(not isfinite(limit) or limit < 0 for limit in args.validation_action_limits):
            parser.error("--validation-action-limits must be finite and nonnegative")
    default_dir = {
        "LANE_BLOCKS": "runner-ai-dqn",
        "LANE_WEAVE": "runner-ai-weave",
        "MIXED_ACTIONS": "runner-ai-mixed",
    }[args.course]
    if args.lane_change_cost > 0 or args.mask_edge_actions:
        default_dir += "-efficient"
    if args.vertical_action_cost > 0:
        default_dir += f"-vertical-{args.vertical_action_cost}"
    if args.slide_action_cost is not None:
        default_dir += f"-slide-{args.slide_action_cost}"
    output = args.output if args.output is not None else ROOT / "target" / default_dir
    train(args.steps, args.seed, output, args.validation_interval, args.course,
          args.lane_change_cost, args.mask_edge_actions, args.vertical_action_cost, args.validation_action_limits,
          args.slide_action_cost)


if __name__ == "__main__":
    main()
