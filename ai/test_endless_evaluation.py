import unittest

from evaluate_endless import classify_jump_failure, summarize_episodes
from runner import JUMP, KEEP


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
