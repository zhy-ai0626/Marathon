import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, call, patch

from evaluate_robustness_repair import (
    TEST_CONDITIONS,
    VALIDATION_CONDITIONS,
    Condition,
    evaluate_condition,
    passes_stability,
    record_candidate,
    select,
    summarize_condition,
    validation_rank,
)


def episode_rows(name, condition, completed, actions):
    return [
        {"condition": condition.key, "course": condition.course, "duration_seconds": condition.duration_seconds,
         "seed": seed, "policy": name, "completed": int(index < completed),
         "physics_ticks": 60 * condition.duration_seconds if index < completed else 60,
         "distance_m": 100.0, "collision_type": None if index < completed else "CHANGE_LANE",
         "lane_changes": actions, "jump_actions": 0, "slide_actions": 0, "total_actions": actions,
         "ignored_edge_actions": 0}
        for index, seed in enumerate(condition.seeds)
    ]


def group_rows(name, completions, actions):
    return [row for condition, completed in zip(VALIDATION_CONDITIONS, completions)
            for row in episode_rows(name, condition, completed, actions)]


def group(completions, actions):
    rows = group_rows("A", completions, actions)
    return {condition.key: summarize_condition(condition, rows, "A") for condition in VALIDATION_CONDITIONS}


class RobustnessRepairEvaluationTest(unittest.TestCase):
    def test_validation_and_test_floors_use_integer_completions(self):
        self.assertEqual([condition.required_completions for condition in VALIDATION_CONDITIONS], [50, 48, 45])
        self.assertEqual([condition.required_completions for condition in TEST_CONDITIONS], [100, 95, 90, None])
        self.assertTrue(passes_stability(group([50, 48, 45], 55)))
        for completions in ([49, 48, 45], [50, 47, 45], [50, 48, 44]):
            self.assertFalse(passes_stability(group(completions, 10)))

    def test_selection_prefers_stability_then_efficiency(self):
        self.assertGreater(validation_rank(group([50, 48, 45], 60)), validation_rank(group([49, 50, 50], 10)))
        self.assertGreater(validation_rank(group([50, 48, 45], 40)), validation_rank(group([50, 50, 50], 45)))
        self.assertGreater(validation_rank(group([49, 47, 44], 60)), validation_rank(group([48, 50, 50], 10)))

    @patch("evaluate_robustness_repair.run_episode")
    def test_evaluation_reads_paired_default_start_states_with_five_actions(self, run):
        run.return_value = {"truncated": True, "physicsTicks": 7200, "distanceMeters": 100,
                            "lane_changes": 0, "jump_actions": 0, "slide_actions": 0,
                            "total_actions": 0, "ignored_edge_actions": 0}
        runner, a, b = Mock(), Mock(), Mock()
        condition = Condition("mixed_120", "MIXED_ACTIONS", 120, 9000, 2)
        rows = evaluate_condition(runner, condition, {"A": a, "B": b})
        self.assertEqual(run.call_args_list, [
            call(runner, seed, policy, "MIXED_ACTIONS", duration_seconds=120, five_actions=True)
            for seed in (9000, 9001) for policy in (a, b)
        ])
        self.assertEqual([(row["seed"], row["policy"]) for row in rows],
                         [(9000, "A"), (9000, "B"), (9001, "A"), (9001, "B")])

    def test_efficiency_comparison_is_strict(self):
        condition = TEST_CONDITIONS[0]
        rows = episode_rows("new", condition, completed=100, actions=55)
        for row in rows[:87]:
            row["total_actions"] = 56
        self.assertFalse(summarize_condition(condition, rows, "new")["efficiency_pass"])
        rows[0]["total_actions"] = 55
        self.assertTrue(summarize_condition(condition, rows, "new")["efficiency_pass"])

    def test_conditional_c_uses_existing_rows_and_freezes_the_fallback(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            checkpoint = output / "placeholder.pt"
            checkpoint.write_bytes(b"checkpoint")
            record_candidate(output, "A", checkpoint, group_rows("A", [50, 48, 0], 40))
            record_candidate(output, "B", checkpoint, group_rows("B", [50, 47, 40], 50))
            self.assertIsNone(select(output))
            self.assertFalse((output / "selection.json").exists())
            record_candidate(output, "C", checkpoint, group_rows("C", [49, 48, 45], 60))
            self.assertEqual(select(output), "C")
            selection = json.loads((output / "selection.json").read_text())
            self.assertFalse(selection["validation_stability_pass"])
            self.assertEqual(selection["validation_results"]["mixed_30"]["completed"], 49)

    def test_c_is_rejected_if_either_candidate_passed(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            checkpoint = output / "placeholder.pt"
            checkpoint.write_bytes(b"checkpoint")
            record_candidate(output, "A", checkpoint, group_rows("A", [50, 48, 45], 60))
            record_candidate(output, "B", checkpoint, group_rows("B", [40, 30, 20], 10))
            with self.assertRaisesRegex(ValueError, "C is only eligible"):
                record_candidate(output, "C", checkpoint, group_rows("C", [50, 50, 50], 25))
            self.assertEqual(select(output), "A")


if __name__ == "__main__":
    unittest.main()
