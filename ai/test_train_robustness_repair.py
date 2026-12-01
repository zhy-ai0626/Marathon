from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

from train_robustness_repair import FULL_COST, LANE_BLOCKS_SHARE, run, training_curriculum


def fake_observation(seed, course, *, five_actions, start_speed_seconds):
    return {"observation": {"speed": 20 + 0.25 * start_speed_seconds, "obstacleDistances": [60, 22, 60]}}


class RepairTrainingTest(unittest.TestCase):
    def test_mixed_curriculum_covers_each_speed_and_only_uses_training_seeds(self):
        runner = Mock()
        runner.reset.side_effect = fake_observation
        reset, counts = training_curriculum(84, 0)
        for _ in range(100):
            reset(runner)
        self.assertEqual(set(counts), {f"MIXED_ACTIONS@{speed:.2f}mps" for speed in (20, 23.75, 27.5, 31.25, 35)})
        for call in runner.reset.call_args_list:
            seed, course = call.args
            self.assertEqual(course, "MIXED_ACTIONS")
            self.assertIn(seed, range(61000, 71000))
            self.assertTrue(call.kwargs["five_actions"])

    def test_lane_mix_retains_the_same_mixed_stream_and_uses_natural_lane_speed(self):
        runner = Mock()
        runner.reset.side_effect = fake_observation
        reset, counts = training_curriculum(84, LANE_BLOCKS_SHARE)
        for _ in range(100):
            reset(runner)
        mixed, _ = training_curriculum(84, 0)
        reference = Mock()
        reference.reset.side_effect = fake_observation
        mixed_calls = [call for call in runner.reset.call_args_list if call.args[1] == "MIXED_ACTIONS"]
        for _ in mixed_calls:
            mixed(reference)
        self.assertEqual(mixed_calls, reference.reset.call_args_list)
        self.assertGreater(counts["LANE_BLOCKS@20.00mps"], 0)
        self.assertEqual(counts["LANE_BLOCKS@20.00mps"], counts["lane_blocks_center_only_opening"])
        for call in runner.reset.call_args_list:
            seed, course = call.args
            if course == "LANE_BLOCKS":
                self.assertIn(seed, range(10000))
                self.assertEqual(call.kwargs["start_speed_seconds"], 0)
                self.assertTrue(call.kwargs["five_actions"])

    def test_third_candidate_requires_both_initial_candidates_to_miss_stability(self):
        for (a_pass, b_pass), expected in (((True, False), ["A", "B"]), ((False, True), ["A", "B"]),
                                            ((False, False), ["A", "B", "C"])):
            with self.subTest(a_pass=a_pass, b_pass=b_pass), TemporaryDirectory() as directory:
                root = Path(directory)
                anchor = root / "model.pt"
                anchor.write_bytes(b"fixed model")
                with (patch("train_robustness_repair.train_candidate") as candidate,
                      patch("train_robustness_repair.passes_stability", side_effect=(a_pass, b_pass)),
                      patch("train_robustness_repair.select") as select):
                    run(root / "out", anchor)
                self.assertEqual([call.args[2] for call in candidate.call_args_list], expected)
                self.assertEqual([call.args[4] for call in candidate.call_args_list[:2]], [FULL_COST, FULL_COST])
                if "C" in expected:
                    self.assertEqual(candidate.call_args.args[3:], (LANE_BLOCKS_SHARE, (0.12, 0.04, 0.12)))
                select.assert_called_once_with(root / "out" / "validation")
