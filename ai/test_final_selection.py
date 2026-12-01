import unittest

from select_final import validation_rank


class FinalSelectionTest(unittest.TestCase):
    def test_prefers_acceptance_then_fewer_actions(self):
        passed = {"all_goals_met": True, "total_actions": 31, "lane_changes": 15}
        missed = {"all_goals_met": False, "completed": 50, "worst_relative_overage": 0.01, "total_actions": 20}
        self.assertGreater(validation_rank(passed), validation_rank(missed))
        self.assertGreater(validation_rank(passed | {"total_actions": 30}), validation_rank(passed))

    def test_fallback_prioritizes_completion_then_smallest_overage(self):
        complete = {"all_goals_met": False, "completed": 50, "worst_relative_overage": 0.13, "total_actions": 35}
        fewer_runs = complete | {"completed": 49, "worst_relative_overage": 0.0, "total_actions": 24}
        fewer_actions = complete | {"worst_relative_overage": 0.18, "total_actions": 27}
        self.assertGreater(validation_rank(complete), validation_rank(fewer_runs))
        self.assertGreater(validation_rank(complete), validation_rank(fewer_actions))
