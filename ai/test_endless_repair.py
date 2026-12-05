import unittest

from train_endless_repair import (
    ENDLESS_TRAIN_SEEDS,
    ENDLESS_VAL_SEEDS,
    endless_validation_rank,
)


def _fixed_summary(m30=50, m120=50, blocks=50, actions=36.0):
    return {
        "mixed_30": {
            "completed": m30, "episodes": 50, "stability_required": 50,
            "stability_pass": m30 >= 50, "mean_total_actions": actions,
        },
        "mixed_120": {
            "completed": m120, "episodes": 50, "stability_required": 48,
            "stability_pass": m120 >= 48, "mean_total_actions": 150.0,
        },
        "lane_blocks": {
            "completed": blocks, "episodes": 50, "stability_required": 45,
            "stability_pass": blocks >= 45, "mean_total_actions": 40.0,
        },
    }


class EndlessRepairTest(unittest.TestCase):
    def test_validation_rank_prefers_fixed_pass_and_efficiency_then_endless_distance(self):
        passing_eff = endless_validation_rank(
            _fixed_summary(50, 49, 46, actions=42.0),
            {"mean_distance_m": 420.0, "reached_800m": 5, "survived_30s": 12},
        )
        passing_eff_better = endless_validation_rank(
            _fixed_summary(50, 48, 45, actions=48.0),
            {"mean_distance_m": 510.0, "reached_800m": 7, "survived_30s": 16},
        )
        passing_ineff = endless_validation_rank(
            _fixed_summary(50, 50, 50, actions=62.0),
            {"mean_distance_m": 900.0, "reached_800m": 20, "survived_30s": 30},
        )
        failing_fixed = endless_validation_rank(
            _fixed_summary(49, 50, 50, actions=35.0),
            {"mean_distance_m": 1200.0, "reached_800m": 40, "survived_30s": 45},
        )
        self.assertGreater(passing_eff_better, passing_eff)
        self.assertGreater(passing_eff, passing_ineff)
        self.assertGreater(passing_ineff, failing_fixed)

    def test_endless_seed_splits_are_disjoint(self):
        baseline = set(range(80_000, 80_100))
        train = set(ENDLESS_TRAIN_SEEDS)
        val = set(ENDLESS_VAL_SEEDS)
        holdout = set(range(83_000, 83_100))
        self.assertTrue(baseline.isdisjoint(train))
        self.assertTrue(baseline.isdisjoint(val))
        self.assertTrue(baseline.isdisjoint(holdout))
        self.assertTrue(train.isdisjoint(val))
        self.assertTrue(train.isdisjoint(holdout))
        self.assertTrue(val.isdisjoint(holdout))
