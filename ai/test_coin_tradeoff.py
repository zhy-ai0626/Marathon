import tempfile
import unittest
from pathlib import Path

import torch

import dqn
from build_coin_tradeoff_showcase import (
    find_boost_smash_events,
    find_trap_avoid_events,
    select_capsule_revive_seeds,
    select_coin_sweep_seeds,
)
from evaluate_robustness_repair import Condition
from train_coin_tradeoff import (
    BASE_V2_MODEL,
    ENDLESS_TRAIN_SEEDS,
    ENDLESS_VAL_SEEDS,
    coin_tradeoff_rank,
    expand_v1_to_v2,
)


class CoinTradeoffTest(unittest.TestCase):
    def _sample_observations(self):
        rng_obs = []
        types_cycle = ("NONE", "LANE_BLOCK", "JUMP_OBSTACLE", "SLIDE_OBSTACLE")
        item_cycle = ("NONE", "MAGNET", "ENERGY_DRINK", "TREADMILL", "REVIVAL_CAPSULE", "RANDOM_ITEM")
        for i in range(50):
            lane = (i % 3) - 1
            obs = {
                "x": lane * 4.0 + ((i % 5) - 2) * 0.25,
                "lane": lane,
                "speed": 20.0 + (i % 15) * 0.9,
                "y": 0.0 if i % 4 else 1.8,
                "sliding": (i % 7 == 0),
                "obstacleDistances": [
                    float((i * 7 + 5) % 60),
                    float((i * 11 + 13) % 60),
                    float((i * 17 + 21) % 60),
                ],
                "obstacleTypes": [
                    types_cycle[i % 4],
                    types_cycle[(i + 1) % 4],
                    types_cycle[(i + 2) % 4],
                ],
            }
            if i % 2 == 0:
                obs["pickups"] = {
                    "coinDistances": [float((i * 3) % 55), float((i * 5 + 2) % 55), 60.0],
                    "coinCounts30m": [i % 11, (i * 2) % 9, (i * 3) % 7],
                    "coinHigh": [i % 3 == 0, i % 5 == 0, i % 7 == 0],
                    "itemDistances": [12.0 + (i % 20), 60.0, 25.0],
                    "itemTypes": [item_cycle[i % 6], "NONE", item_cycle[(i + 3) % 6]],
                    "magnetRemaining": float(i % 10),
                    "boostRemaining": float(i % 4),
                    "multiplierRemaining": float(i % 8),
                    "baseSpeed": 20.0 + (i % 10),
                    "capsules": i % 2,
                }
            rng_obs.append(obs)
        return rng_obs

    def _assert_equivalent(self, v1_state: dict):
        v2_state = expand_v1_to_v2(v1_state, seed=84)
        self.assertTrue(torch.equal(v2_state["0.weight"][:96, 25:], torch.zeros(96, 32)))
        self.assertTrue(torch.equal(v2_state["2.weight"][:96, 96:], torch.zeros(96, 32)))
        self.assertTrue(torch.equal(v2_state["4.weight"][:, 96:], torch.zeros(5, 32)))
        self.assertGreater(float(v2_state["0.weight"][96:].abs().sum()), 0.0)
        self.assertGreater(float(v2_state["2.weight"][96:].abs().sum()), 0.0)

        net_v1 = dqn.make_network("MIXED_ACTIONS")
        net_v1.load_state_dict(v1_state)
        net_v1.eval()
        net_v2 = dqn.make_network("ENDLESS_PICKUP")
        net_v2.load_state_dict(v2_state)
        net_v2.eval()

        policy_v1 = dqn.greedy_policy(net_v1, mask_edge_actions=True, course="MIXED_ACTIONS")
        policy_v2 = dqn.greedy_policy(net_v2, mask_edge_actions=True, course="ENDLESS_PICKUP")

        for obs in self._sample_observations():
            x1 = torch.from_numpy(dqn.encode_observation(obs, "MIXED_ACTIONS"))
            x2 = torch.from_numpy(dqn.encode_observation(obs, "ENDLESS_PICKUP"))
            with torch.no_grad():
                q1 = net_v1(x1)
                q2 = net_v2(x2)
            torch.testing.assert_close(q2, q1, atol=1e-6, rtol=1e-6)
            self.assertEqual(policy_v2(obs), policy_v1(obs))

    def test_weight_surgery_matches_v1_policy_and_q_values_at_step_zero(self):
        torch.manual_seed(1234)
        random_v1 = dqn.make_network("MIXED_ACTIONS")
        self._assert_equivalent(random_v1.state_dict())

        if BASE_V2_MODEL.is_file():
            ckpt = torch.load(BASE_V2_MODEL, map_location="cpu", weights_only=True)
            self._assert_equivalent(ckpt["model_state"])

    def test_coin_tradeoff_rank_enforces_hard_constraints_and_tie_breakers(self):
        conds = (Condition("m30", "MIXED_ACTIONS", 30, 75000, 100, 100),)
        ok_fixed = {"m30": {"completed": 100, "episodes": 100}}
        bad_fixed = {"m30": {"completed": 98, "episodes": 100}}

        pass_low_coins = coin_tradeoff_rank(
            ok_fixed, conds, {"mean_distance_m": 290.0, "actions_per_minute": 100.0, "mean_coins": 25.0, "greedy_deaths": 5},
            300.0, 100.0,
        )
        pass_high_coins = coin_tradeoff_rank(
            ok_fixed, conds, {"mean_distance_m": 286.0, "actions_per_minute": 119.0, "mean_coins": 40.0, "greedy_deaths": 6},
            300.0, 100.0,
        )
        pass_tie_safer = coin_tradeoff_rank(
            ok_fixed, conds, {"mean_distance_m": 286.0, "actions_per_minute": 119.0, "mean_coins": 40.0, "greedy_deaths": 2},
            300.0, 100.0,
        )
        fail_dist = coin_tradeoff_rank(
            ok_fixed, conds, {"mean_distance_m": 250.0, "actions_per_minute": 90.0, "mean_coins": 80.0, "greedy_deaths": 0},
            300.0, 100.0,
        )
        fail_fixed = coin_tradeoff_rank(
            bad_fixed, conds, {"mean_distance_m": 320.0, "actions_per_minute": 90.0, "mean_coins": 80.0, "greedy_deaths": 0},
            300.0, 100.0,
        )
        self.assertGreater(pass_tie_safer, pass_high_coins)
        self.assertGreater(pass_high_coins, pass_low_coins)
        self.assertGreater(pass_low_coins, fail_fixed)
        self.assertGreater(fail_fixed, fail_dist)

    def test_p3_seed_splits_are_disjoint(self):
        splits = [
            set(range(80_000, 80_100)),
            set(range(81_000, 82_000)),
            set(range(82_000, 82_050)),
            set(range(83_000, 83_100)),
            set(ENDLESS_TRAIN_SEEDS),
            set(ENDLESS_VAL_SEEDS),
            set(range(86_000, 86_100)),
            set(range(87_000, 87_100)),
            set(range(89_000, 89_050)),
            set(range(89_500, 89_600)),
        ]
        for i, left in enumerate(splits):
            for right in splits[i + 1:]:
                self.assertTrue(left.isdisjoint(right))

    def test_showcase_trace_detectors_and_seed_selectors(self):
        trap_steps = [{
            "tick": 120,
            "action": 2,
            "observation": {
                "lane": -1,
                "y": 0.0,
                "sliding": False,
                "obstacleDistances": [12.0, 60.0, 60.0],
                "obstacleTypes": ["LANE_BLOCK", "NONE", "NONE"],
                "pickups": {
                    "coinCounts30m": [4, 0, 0],
                    "coinDistances": [6.0, 60.0, 60.0],
                    "boostRemaining": 0.0,
                },
            },
            "next_observation": {
                "lane": 0,
                "obstacleDistances": [9.0, 60.0, 60.0],
            },
        }]
        traps = find_trap_avoid_events(trap_steps)
        self.assertEqual(len(traps), 1)
        self.assertEqual(traps[0]["kind"], "leave")
        self.assertEqual(traps[0]["trap_lane"], -1)
        self.assertEqual(traps[0]["to_lane"], 0)

        smash_steps = [{
            "tick": 300,
            "action": 0,
            "coins": 12,
            "observation": {
                "lane": 0,
                "y": 0.0,
                "sliding": False,
                "obstacleDistances": [60.0, 2.5, 60.0],
                "obstacleTypes": ["NONE", "LANE_BLOCK", "NONE"],
                "pickups": {"boostRemaining": 1.4},
            },
            "next_observation": {
                "lane": 0,
                "obstacleDistances": [60.0, 25.0, 60.0],
            },
        }]
        smashes = find_boost_smash_events(smash_steps)
        self.assertEqual(len(smashes), 1)
        self.assertTrue(smashes[0]["grounded"])
        self.assertEqual(smashes[0]["obstacle_type"], "LANE_BLOCK")

        rows = [
            {
                "seed": "10", "policy": "coin_tradeoff", "distance_m": "900.0",
                "first_death_distance_m": "600.0", "coins": "90", "coins_per_100m": "10.0",
                "revives": "1", "collision_type": "JUMP",
            },
            {
                "seed": "10", "policy": "base_v2", "distance_m": "400.0",
                "first_death_distance_m": "400.0", "coins": "10", "coins_per_100m": "2.5",
                "revives": "0", "collision_type": "JUMP",
            },
            {
                "seed": "11", "policy": "coin_tradeoff", "distance_m": "750.0",
                "first_death_distance_m": "750.0", "coins": "110", "coins_per_100m": "14.6",
                "revives": "0", "collision_type": "SLIDE",
            },
            {
                "seed": "11", "policy": "base_v2", "distance_m": "300.0",
                "first_death_distance_m": "300.0", "coins": "8", "coins_per_100m": "2.67",
                "revives": "0", "collision_type": "JUMP",
            },
        ]
        revives = select_capsule_revive_seeds(rows, limit=2)
        self.assertEqual([item["seed"] for item in revives], [10])
        sweeps = select_coin_sweep_seeds(rows, limit=2, excluded_seeds={10})
        self.assertEqual([item["seed"] for item in sweeps], [11])
        self.assertEqual(sweeps[0]["coin_gain"], 102)
