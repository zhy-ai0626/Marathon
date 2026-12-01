import unittest
from unittest.mock import Mock, call, patch

from diagnose_robustness import capture_episode
from runner import KEEP, LEFT, SLIDE, run_episode


class RunnerDiagnosticsTest(unittest.TestCase):
    def test_decision_trace_uses_observations_before_and_after_each_action(self):
        opening = {"lane": 0, "x": 0.0, "speed": 24.0, "obstacleDistances": [60, 2, 60]}
        approach = {"lane": -1, "x": -0.7, "speed": 24.1, "obstacleDistances": [60, 0.8, 60]}
        collision = {"lane": -1, "x": -0.9, "speed": 24.2, "obstacleDistances": [60, 0, 60]}
        runner = Mock()
        runner.reset.return_value = {
            "observation": opening, "physicsTicks": 0, "terminated": False, "truncated": False,
        }
        runner.step.side_effect = [
            {"observation": approach, "physicsTicks": 6, "terminated": False, "truncated": False},
            {"observation": collision, "physicsTicks": 9, "terminated": True, "truncated": False,
             "collisionType": "CHANGE_LANE"},
        ]
        policy = Mock(side_effect=(LEFT, KEEP))
        trace = []

        result = run_episode(runner, 79500, policy, decision_trace=trace.append)

        self.assertEqual(policy.call_args_list, [call(opening), call(approach)])
        self.assertEqual(runner.step.call_args_list, [call(LEFT), call(KEEP)])
        self.assertEqual(trace, [
            {"tick": 0, "observation": opening, "action": LEFT,
             "next_tick": 6, "next_observation": approach},
            {"tick": 6, "observation": approach, "action": KEEP,
             "next_tick": 9, "next_observation": collision},
        ])
        self.assertEqual(result["physicsTicks"], 9)
        self.assertEqual(result["observation"]["speed"], 24.2)
        self.assertEqual(result["collisionType"], "CHANGE_LANE")
        self.assertEqual(result["lane_changes"], 1)

    @patch("diagnose_robustness.run_episode")
    def test_failure_snapshot_keeps_frozen_observation_separate_from_speed_probe(self, run):
        opening = {"speed": 20.0}
        approach = {"speed": 32.0}
        collision = {"speed": 32.0125}

        def episode(runner, seed, policy, course, *, duration_seconds, five_actions, decision_trace):
            for tick, before, after in ((0, opening, opening), (2880, approach, collision)):
                decision_trace({"tick": tick, "observation": before, "action": policy(before),
                                "next_tick": tick + 3, "next_observation": after})
            return {"physicsTicks": 2883, "distanceMeters": 1280.0, "observation": collision,
                    "terminated": True, "collisionType": "SLIDE"}

        run.side_effect = episode
        policies = {"rule": lambda _: KEEP, "final": lambda obs: SLIDE if obs["speed"] >= 30 else KEEP}
        row, details = capture_episode(Mock(), "MIXED_ACTIONS", 120, 79000, "final", policies)

        self.assertEqual(row["speed_mps"], 32.0125)
        self.assertEqual(row["elapsed_seconds"], 48.05)
        self.assertEqual([step["tick"] for step in details["opening"]], [0])
        failure = details["before_collision"][-1]
        self.assertEqual(failure["observation"], {"speed": 32.0})
        self.assertEqual(failure["same_observation_actions"], {"rule": KEEP, "final": SLIDE})
        self.assertEqual(failure["capped_observation_actions"], {"final": KEEP})
