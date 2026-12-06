import csv
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock

from runner import Runner, VERTICAL_EXECUTION_FIELDS, write_summary


class RunnerOptionsTest(unittest.TestCase):
    def test_reset_sends_only_explicit_options(self):
        runner = Runner.__new__(Runner)
        runner._request = Mock()
        runner.reset(17, "LANE_BLOCKS")
        runner._request.assert_called_once_with("reset", seed="17", course="LANE_BLOCKS")
        runner._request.reset_mock()
        runner.reset(18, "LANE_WEAVE", duration_seconds=120, five_actions=True)
        runner._request.assert_called_once_with(
            "reset", seed="18", course="LANE_WEAVE", durationSeconds=120, fiveActions=True
        )

    def test_reset_sends_training_speed_offset(self):
        runner = Runner.__new__(Runner)
        runner._request = Mock()
        runner.reset(19, "MIXED_ACTIONS", five_actions=True, start_speed_seconds=45)
        runner._request.assert_called_once_with(
            "reset", seed="19", course="MIXED_ACTIONS", fiveActions=True, startSpeedSeconds=45
        )

    def test_reset_sends_extended_obs_and_ticks_per_action_when_requested(self):
        runner = Runner.__new__(Runner)
        runner._request = Mock()
        runner.reset(20, "ENDLESS", extended_obs=True, ticks_per_action=3)
        runner._request.assert_called_once_with(
            "reset", seed="20", course="ENDLESS", extendedObs=True, ticksPerAction=3
        )

    def test_action_rate_uses_total_survived_time(self):
        metrics = dict.fromkeys(VERTICAL_EXECUTION_FIELDS, 0) | {
            "lane_changes": 0, "ignored_edge_actions": 0, "jump_actions": 0, "slide_actions": 0,
        }
        runs = [
            metrics | {"distance_m": 1000, "physics_ticks": 3600, "total_actions": 120, "outcome": "timeout"},
            metrics | {"distance_m": 500, "physics_ticks": 1800, "total_actions": 30, "outcome": "collision"},
        ]
        with TemporaryDirectory() as directory:
            output = Path(directory)
            write_summary(2, output, {"dqn": runs})
            with (output / "summary.csv").open() as report:
                row = next(csv.DictReader(report))
        self.assertEqual(float(row["actions_per_minute"]), 100.0)
