import unittest

from evaluate_endless import classify_jump_failure, classify_lane_block_failure, summarize_episodes
from runner import JUMP, KEEP, LEFT, RIGHT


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
