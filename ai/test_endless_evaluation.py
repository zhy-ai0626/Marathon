import unittest

from evaluate_endless import (
    ItemDiagnosticsTracker,
    classify_greedy_death,
    classify_jump_failure,
    classify_lane_block_failure,
    summarize_episodes,
)
from runner import JUMP, KEEP, LEFT, RIGHT, greedy_rule_action


class EndlessEvaluationTest(unittest.TestCase):
    def test_classify_jump_failure_covers_all_four_buckets(self):
        unseen = classify_jump_failure(
            before_collision=[{
                "tick": 120,
                "action": KEEP,
                "observation": {
                    "lane": 0, "x": 0.0, "y": 0.0, "speed": 22.0, "sliding": False,
                    "obstacleDistances": [60.0, 12.0, 60.0],
                    "obstacleTypes": ["NONE", "SLIDE_OBSTACLE", "NONE"],
                },
            }],
            terminal_observation={"lane": 0, "y": 0.0},
        )
        self.assertEqual(unseen["bucket"], "unseen_obstacle")

        no_jump = classify_jump_failure(
            before_collision=[{
                "tick": 180,
                "action": KEEP,
                "observation": {
                    "lane": 0, "x": 0.0, "y": 0.0, "speed": 23.0, "sliding": False,
                    "obstacleDistances": [60.0, 6.5, 60.0],
                    "obstacleTypes": ["NONE", "JUMP_OBSTACLE", "NONE"],
                },
            }],
            terminal_observation={"lane": 0, "y": 0.0},
        )
        self.assertEqual(no_jump["bucket"], "no_jump_command")

        late_jump = classify_jump_failure(
            before_collision=[{
                "tick": 240,
                "action": JUMP,
                "observation": {
                    "lane": 1, "x": 4.0, "y": 0.0, "speed": 25.0, "sliding": False,
                    "obstacleDistances": [60.0, 60.0, 2.2],
                    "obstacleTypes": ["NONE", "NONE", "JUMP_OBSTACLE"],
                },
            }],
            terminal_observation={"lane": 1, "y": 0.35},
            unconsumed_jump_actions=0,
        )
        self.assertEqual(late_jump["bucket"], "late_jump_or_unconsumed")
        self.assertEqual(late_jump["gap_at_jump"], 2.2)

        midair = classify_jump_failure(
            before_collision=[{
                "tick": 300,
                "action": KEEP,
                "observation": {
                    "lane": -1, "x": -4.0, "y": 1.2, "speed": 24.0, "sliding": False,
                    "obstacleDistances": [5.0, 60.0, 60.0],
                    "obstacleTypes": ["JUMP_OBSTACLE", "NONE", "NONE"],
                },
            }],
            terminal_observation={"lane": -1, "y": 0.6},
        )
        self.assertEqual(midair["bucket"], "midair_or_landing")

    def test_summarize_episodes_computes_survival_distance_and_collision_counts(self):
        rows = [
            {
                "policy": "rule", "distance_m": 900.0, "score": 1100, "physics_ticks": 2400,
                "survived_30s": 1, "reached_800m": 1, "outcome": "collision",
                "collision_type": "JUMP", "total_actions": 40,
            },
            {
                "policy": "rule", "distance_m": 400.0, "score": 500, "physics_ticks": 1200,
                "survived_30s": 0, "reached_800m": 0, "outcome": "collision",
                "collision_type": "CHANGE_LANE", "total_actions": 20,
            },
        ]
        summary = summarize_episodes(rows, ["rule"])
        self.assertEqual(len(summary), 1)
        row = summary[0]
        self.assertEqual(row["mean_distance_m"], 650.0)
        self.assertEqual(row["survived_30s"], 1)
        self.assertEqual(row["survived_30s_rate"], 0.5)
        self.assertEqual(row["reached_800m"], 1)
        self.assertEqual(row["reached_800m_rate"], 0.5)
        self.assertEqual(row["collision_jump"], 1)
        self.assertEqual(row["collision_change_lane"], 1)

    def test_classify_lane_block_failure_covers_all_four_buckets(self):
        def step(tick, action, lane, types, dists, next_lane=None, speed=24.0):
            nl = lane if next_lane is None else next_lane
            return {
                "tick": tick,
                "action": action,
                "observation": {
                    "lane": lane,
                    "x": lane * 4.0,
                    "y": 0.0,
                    "speed": speed,
                    "sliding": False,
                    "obstacleDistances": dists,
                    "obstacleTypes": types,
                },
                "next_observation": {
                    "lane": nl,
                    "x": nl * 4.0,
                    "y": 0.0,
                    "speed": speed,
                    "sliding": False,
                    "obstacleDistances": dists,
                    "obstacleTypes": types,
                },
            }

        unseen = classify_lane_block_failure(
            before_collision=[
                step(100, KEEP, 0, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0]),
                step(106, KEEP, 0, ["NONE", "JUMP_OBSTACLE", "NONE"], [60.0, 10.0, 60.0]),
            ],
            terminal_observation={
                "lane": 0, "x": 0.0, "speed": 24.0,
                "obstacleTypes": ["NONE", "LANE_BLOCK", "NONE"],
                "obstacleDistances": [60.0, 0.0, 60.0],
            },
        )
        self.assertEqual(unseen["bucket"], "unseen_block")
        self.assertTrue(unseen["seen_at_terminal"])

        oscillation = classify_lane_block_failure(
            before_collision=[
                step(200, RIGHT, 0, ["NONE", "LANE_BLOCK", "NONE"], [60.0, 18.0, 60.0], next_lane=1),
                step(206, KEEP, 1, ["NONE", "LANE_BLOCK", "LANE_BLOCK"], [60.0, 15.0, 14.0]),
                step(212, LEFT, 1, ["NONE", "LANE_BLOCK", "LANE_BLOCK"], [60.0, 12.0, 11.0], next_lane=0),
                step(218, KEEP, 0, ["NONE", "LANE_BLOCK", "LANE_BLOCK"], [60.0, 5.0, 8.0]),
            ],
            terminal_observation={"lane": 0, "x": 0.0, "speed": 24.0},
        )
        self.assertEqual(oscillation["bucket"], "oscillation")
        self.assertEqual(oscillation["deltas"], [1, -1])
        self.assertEqual(oscillation["lane_sequence"], [0, 1, 0])

        switched_into = classify_lane_block_failure(
            before_collision=[
                step(300, KEEP, 0, ["NONE", "NONE", "LANE_BLOCK"], [60.0, 40.0, 12.0]),
                step(306, RIGHT, 0, ["NONE", "NONE", "LANE_BLOCK"], [60.0, 40.0, 8.0], next_lane=1),
                step(312, KEEP, 1, ["NONE", "NONE", "LANE_BLOCK"], [60.0, 40.0, 2.0]),
            ],
            terminal_observation={"lane": 1, "x": 4.0, "speed": 24.0},
        )
        self.assertEqual(switched_into["bucket"], "switched_into_block")
        self.assertEqual(switched_into["from_lane"], 0)
        self.assertEqual(switched_into["to_lane"], 1)
        self.assertEqual(switched_into["target_gap_at_switch"], 8.0)

        late_no_switch = classify_lane_block_failure(
            before_collision=[
                step(400, KEEP, 0, ["NONE", "LANE_BLOCK", "NONE"], [60.0, 8.0, 60.0]),
                step(406, KEEP, 0, ["NONE", "LANE_BLOCK", "NONE"], [60.0, 4.0, 60.0]),
            ],
            terminal_observation={"lane": 0, "x": 0.0, "speed": 24.0},
        )
        self.assertEqual(late_no_switch["bucket"], "late_or_no_switch")
        self.assertEqual(late_no_switch["last_seen_gap"], 4.0)
        self.assertFalse(late_no_switch["attempted_switch"])
        self.assertFalse(late_no_switch["all_three_lanes_blocked"])

        late_attempted_all_blocked = classify_lane_block_failure(
            before_collision=[
                step(500, LEFT, 0, ["LANE_BLOCK", "LANE_BLOCK", "LANE_BLOCK"], [10.0, 4.0, 12.0], next_lane=0),
            ],
            terminal_observation={"lane": 0, "x": 0.0, "speed": 24.0},
            collision_type="CONTAINER",
        )
        self.assertEqual(late_attempted_all_blocked["bucket"], "late_or_no_switch")
        self.assertEqual(late_attempted_all_blocked["collision_type"], "CONTAINER")
        self.assertTrue(late_attempted_all_blocked["attempted_switch"])
        self.assertTrue(late_attempted_all_blocked["all_three_lanes_blocked"])

    def test_classify_greedy_death_and_coin_summary_fields(self):
        empty_pickups = {k: 0 for k in ("MAGNET", "ENERGY_DRINK", "TREADMILL", "REVIVAL_CAPSULE", "RANDOM_ITEM")}
        picked = {**empty_pickups, "MAGNET": 1}

        greedy_pickup, reason_pickup = classify_greedy_death(
            before_collision=[
                {"tick": 100, "next_tick": 106, "action": KEEP, "pickups": empty_pickups,
                 "observation": {"lane": 0, "speed": 22.0, "obstacleDistances": [60.0, 60.0, 60.0]},
                 "next_observation": {"lane": 0}},
                {"tick": 130, "next_tick": 136, "action": KEEP, "pickups": picked,
                 "observation": {"lane": 0, "speed": 22.0, "obstacleDistances": [60.0, 5.0, 60.0]},
                 "next_observation": {"lane": 0}},
            ],
            collision_tick=140,
            terminal_pickups=picked,
        )
        self.assertTrue(greedy_pickup)
        self.assertEqual(reason_pickup, "picked_up_item_within_1s")

        greedy_switch, reason_switch = classify_greedy_death(
            before_collision=[
                {"tick": 200, "next_tick": 206, "action": RIGHT, "pickups": empty_pickups,
                 "observation": {
                     "lane": 0, "speed": 22.0, "obstacleDistances": [60.0, 40.0, 8.0],
                     "pickups": {
                         "coinCounts30m": [0, 0, 5], "coinDistances": [60.0, 60.0, 4.0],
                         "itemDistances": [60.0, 60.0, 60.0],
                     },
                 },
                 "next_observation": {"lane": 1}},
            ],
            collision_tick=230,
            terminal_pickups=empty_pickups,
        )
        self.assertTrue(greedy_switch)
        self.assertEqual(reason_switch, "switched_for_coin_or_item")

        survival_escape, reason_escape = classify_greedy_death(
            before_collision=[
                {"tick": 300, "next_tick": 306, "action": RIGHT, "pickups": empty_pickups,
                 "observation": {
                     "lane": 0, "speed": 22.0, "obstacleDistances": [60.0, 5.0, 12.0],
                     "pickups": {
                         "coinCounts30m": [0, 0, 5], "coinDistances": [60.0, 60.0, 4.0],
                         "itemDistances": [60.0, 60.0, 60.0],
                     },
                 },
                 "next_observation": {"lane": 1}},
            ],
            collision_tick=330,
            terminal_pickups=empty_pickups,
        )
        self.assertFalse(survival_escape)
        self.assertIsNone(reason_escape)

        rows = [
            {
                "policy": "rule", "distance_m": 200.0, "score": 300, "physics_ticks": 600,
                "coins": 20, "pickups_magnet": 1, "pickups_energy_drink": 0,
                "pickups_treadmill": 0, "pickups_revival_capsule": 0, "pickups_random_item": 0,
                "greedy_deaths": 1, "revives": 0,
                "survived_30s": 0, "reached_800m": 0, "outcome": "collision",
                "collision_type": "CHANGE_LANE", "total_actions": 10,
            },
            {
                "policy": "rule", "distance_m": 300.0, "score": 450, "physics_ticks": 900,
                "coins": 30, "pickups_magnet": 0, "pickups_energy_drink": 1,
                "pickups_treadmill": 0, "pickups_revival_capsule": 1, "pickups_random_item": 0,
                "greedy_deaths": 0, "revives": 1,
                "survived_30s": 0, "reached_800m": 0, "outcome": "collision",
                "collision_type": "JUMP", "total_actions": 15,
            },
        ]
        summary = summarize_episodes(rows, ["rule"])[0]
        self.assertEqual(summary["mean_coins"], 25.0)
        self.assertEqual(summary["coins_per_100m"], 10.0)
        self.assertEqual(summary["mean_pickups_magnet"], 0.5)
        self.assertEqual(summary["mean_pickups_revival_capsule"], 0.5)
        self.assertEqual(summary["greedy_deaths"], 1)
        self.assertEqual(summary["greedy_death_rate"], 0.5)
        self.assertEqual(summary["total_revives"], 1)

    def test_greedy_rule_action_respects_safety_and_pickup_priorities(self):
        base_obs = {
            "x": 0.0, "lane": 0, "speed": 22.0, "y": 0.0, "sliding": False,
            "obstacleDistances": [60.0, 60.0, 60.0],
            "obstacleTypes": ["NONE", "NONE", "NONE"],
            "pickups": {
                "coinDistances": [60.0, 60.0, 60.0],
                "coinCounts30m": [0, 0, 0],
                "coinHigh": [False, False, False],
                "itemDistances": [60.0, 60.0, 60.0],
                "itemTypes": ["NONE", "NONE", "NONE"],
                "magnetRemaining": 0.0,
                "boostRemaining": 0.0,
                "multiplierRemaining": 0.0,
                "baseSpeed": 22.0,
                "capsules": 0,
            },
        }

        # 1. Imminent LANE_BLOCK in current lane forces escape even when current lane has coins & item.
        blocked = {
            **base_obs,
            "obstacleDistances": [60.0, 5.0, 60.0],
            "obstacleTypes": ["NONE", "LANE_BLOCK", "NONE"],
            "pickups": {
                **base_obs["pickups"],
                "coinDistances": [60.0, 3.0, 60.0],
                "coinCounts30m": [0, 8, 0],
                "itemDistances": [60.0, 4.0, 60.0],
                "itemTypes": ["NONE", "ENERGY_DRINK", "NONE"],
            },
        }
        self.assertIn(greedy_rule_action(blocked), (LEFT, RIGHT))

        # 2. Safe ENERGY_DRINK/MAGNET in lane -1 beats TREADMILL + coins in lane +1.
        item_choice = {
            **base_obs,
            "pickups": {
                **base_obs["pickups"],
                "coinCounts30m": [0, 0, 3],
                "coinDistances": [60.0, 60.0, 10.0],
                "itemDistances": [12.0, 60.0, 12.0],
                "itemTypes": ["ENERGY_DRINK", "NONE", "TREADMILL"],
            },
        }
        self.assertEqual(greedy_rule_action(item_choice), LEFT)

        # 3. High coin jumps only when lane is safe, not ahead of close SLIDE_OBSTACLE.
        safe_high_coin = {
            **base_obs,
            "pickups": {
                **base_obs["pickups"],
                "coinDistances": [60.0, 4.0, 60.0],
                "coinHigh": [False, True, False],
            },
        }
        self.assertEqual(greedy_rule_action(safe_high_coin), JUMP)

        unsafe_high_coin = {
            **safe_high_coin,
            "obstacleDistances": [60.0, 10.0, 60.0],
            "obstacleTypes": ["NONE", "SLIDE_OBSTACLE", "NONE"],
        }
        self.assertNotEqual(greedy_rule_action(unsafe_high_coin), JUMP)

        # 4. When magnet is active, bare coins in side lane do not trigger unnecessary lane switches.
        magnet_on = {
            **base_obs,
            "pickups": {
                **base_obs["pickups"],
                "coinCounts30m": [5, 0, 0],
                "coinDistances": [6.0, 60.0, 60.0],
                "magnetRemaining": 4.0,
            },
        }
        self.assertEqual(greedy_rule_action(magnet_on), KEEP)

    def test_item_diagnostics_tracker_measures_detour_boost_magnet_and_capsule_risk(self):
        empty = {k: 0 for k in ("MAGNET", "ENERGY_DRINK", "TREADMILL", "REVIVAL_CAPSULE", "RANDOM_ITEM")}

        def mk_obs(lane, item_types, item_dists, magnet=0.0, boost=0.0, capsules=0):
            return {
                "lane": lane, "x": lane * 4.0, "speed": 24.0,
                "obstacleDistances": [60.0, 60.0, 60.0],
                "pickups": {
                    "coinCounts30m": [0, 0, 0],
                    "coinDistances": [60.0, 60.0, 60.0],
                    "itemTypes": item_types,
                    "itemDistances": item_dists,
                    "magnetRemaining": magnet,
                    "boostRemaining": boost,
                    "multiplierRemaining": 0.0,
                    "baseSpeed": 24.0,
                    "capsules": capsules,
                },
            }

        tracker = ItemDiagnosticsTracker()
        # Step 1: Magnet off-lane in +1, switch right to take it; Treadmill off-lane in -1 ignored.
        tracker.observe_step({
            "tick": 0, "next_tick": 6, "action": RIGHT,
            "observation": mk_obs(0, ["TREADMILL", "NONE", "MAGNET"], [20.0, 60.0, 18.0]),
            "next_observation": mk_obs(1, ["TREADMILL", "NONE", "MAGNET"], [17.0, 60.0, 15.0]),
            "pickups": empty, "revives": 0,
        })
        picked_mag = {**empty, "MAGNET": 1}
        # Step 2: Picked up Magnet, now magnet=9.5, stay in lane +1 for 60 ticks.
        tracker.observe_step({
            "tick": 6, "next_tick": 66, "action": KEEP,
            "observation": mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], magnet=9.5),
            "next_observation": mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], magnet=8.5),
            "pickups": picked_mag, "revives": 0,
        })
        # Step 3: Collect EnergyDrink -> boost activates and ends, then crash within 1s while holding capsule!
        tracker.observe_step({
            "tick": 66, "next_tick": 72, "action": KEEP,
            "observation": mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], magnet=0.0, boost=0.0, capsules=1),
            "next_observation": mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], magnet=0.0, boost=3.0, capsules=1),
            "pickups": {**picked_mag, "ENERGY_DRINK": 1}, "revives": 0,
        })
        tracker.observe_step({
            "tick": 240, "next_tick": 246, "action": KEEP,
            "observation": mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], magnet=0.0, boost=0.1, capsules=1),
            "next_observation": mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], magnet=0.0, boost=0.0, capsules=1),
            "pickups": {**picked_mag, "ENERGY_DRINK": 1}, "revives": 1,
        })
        tracker.finish_episode(
            terminated=True, terminal_tick=270,
            terminal_observation=mk_obs(1, ["NONE", "NONE", "NONE"], [60.0, 60.0, 60.0], capsules=0),
            terminal_pickups={**picked_mag, "ENERGY_DRINK": 1},
        )
        s = tracker.summary()
        self.assertEqual(s["item_detour_rate"]["MAGNET"]["taken"], 1)
        self.assertEqual(s["item_detour_rate"]["TREADMILL"]["taken"], 0)
        self.assertEqual(s["item_detour_rate"]["TREADMILL"]["opportunities"], 1)
        self.assertEqual(s["boost_collision_diagnostics"]["boost_activations"], 1)
        self.assertEqual(s["boost_collision_diagnostics"]["collisions_within_1s_after_boost"], 1)
        self.assertEqual(s["magnet_lane_change_diagnostics"]["magnet_lane_changes"], 0)
        self.assertEqual(s["magnet_lane_change_diagnostics"]["non_magnet_lane_changes"], 1)
        self.assertEqual(s["capsule_risk_diagnostics"]["hits_with_capsule"], 2)
        self.assertEqual(s["capsule_risk_diagnostics"]["hits_without_capsule"], 0)
