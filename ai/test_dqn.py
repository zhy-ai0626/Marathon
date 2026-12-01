import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import torch
from torch import nn

import dqn


class DqnTest(unittest.TestCase):
    def test_double_dqn_bootstraps_at_timeout_but_not_at_collision(self):
        online = nn.Linear(dqn.INPUT_SIZE, dqn.ACTION_COUNT)
        target = nn.Linear(dqn.INPUT_SIZE, dqn.ACTION_COUNT)
        with torch.no_grad():
            online.weight.zero_()
            target.weight.zero_()
            online.bias.copy_(torch.tensor([1.0, 3.0, 2.0]))
            target.bias.copy_(torch.tensor([10.0, 20.0, 80.0]))

        states = torch.zeros((2, dqn.INPUT_SIZE))
        replay = Mock()
        replay.sample.return_value = (
            states, torch.tensor([0, 0]), torch.tensor([-1.0, 0.25]), states, torch.tensor([True, False])
        )
        optimizer = torch.optim.SGD(online.parameters(), lr=0.01)
        with patch.object(nn.functional, "smooth_l1_loss", wraps=nn.functional.smooth_l1_loss) as loss:
            dqn.optimize(online, target, optimizer, replay)

        targets = loss.call_args.args[1]
        torch.testing.assert_close(targets, torch.tensor([-1.0, 0.25 + dqn.DISCOUNT * 20.0]))

    def test_checkpoint_preserves_policy_for_java_observation(self):
        network = dqn.make_network()
        observation = {"x": -1.5, "lane": -1, "speed": 21.0, "obstacleDistances": [60.0, 0.0, 28.0]}
        expected = dqn.greedy_policy(network)(observation)
        with tempfile.TemporaryDirectory() as directory:
            checkpoint = Path(directory) / "model.pt"
            torch.save({"format_version": dqn.CHECKPOINT_VERSION, "model_state": network.state_dict()}, checkpoint)
            actual = dqn.load_policy(checkpoint)(observation)
        self.assertEqual(actual, expected)

    def test_edge_mask_applies_to_policy_and_next_action_selection(self):
        observation = {"x": -4.0, "lane": -1, "speed": 21.0, "obstacleDistances": [60.0, 0.0, 28.0]}
        state = torch.from_numpy(dqn.encode_observation(observation)).unsqueeze(0)
        online = nn.Linear(dqn.INPUT_SIZE, dqn.ACTION_COUNT)
        target = nn.Linear(dqn.INPUT_SIZE, dqn.ACTION_COUNT)
        with torch.no_grad():
            online.weight.zero_()
            target.weight.zero_()
            online.bias.copy_(torch.tensor([2.0, 10.0, 3.0]))
            target.bias.copy_(torch.tensor([1.0, 80.0, 7.0]))

        self.assertEqual(dqn.greedy_policy(online)(observation), 1)
        self.assertEqual(dqn.greedy_policy(online, mask_edge_actions=True)(observation), 2)
        replay = Mock()
        replay.sample.return_value = (state, torch.tensor([0]), torch.tensor([0.25]), state, torch.tensor([False]))
        optimizer = torch.optim.SGD(online.parameters(), lr=0.01)
        with patch.object(nn.functional, "smooth_l1_loss", wraps=nn.functional.smooth_l1_loss) as loss:
            dqn.optimize(online, target, optimizer, replay, mask_edge_actions=True)
        torch.testing.assert_close(loss.call_args.args[1], torch.tensor([0.25 + dqn.DISCOUNT * 7.0]))

    def test_mixed_checkpoint_keeps_vertical_actions_available_at_track_edge(self):
        course = "MIXED_ACTIONS"
        observation = {
            "x": -4.0, "lane": -1, "speed": 22.0, "y": 0.0, "sliding": False,
            "obstacleDistances": [5.0, 5.0, 5.0],
            "obstacleTypes": ["JUMP_OBSTACLE", "JUMP_OBSTACLE", "JUMP_OBSTACLE"],
        }
        model = dqn.make_network(course=course)
        encoded = torch.from_numpy(dqn.encode_observation(observation, course=course))
        with torch.no_grad():
            model[-1].weight.zero_()
            model[-1].bias.copy_(torch.tensor([1.0, 10.0, 2.0, 9.0, 8.0]))
        self.assertEqual(model(encoded).shape, (5,))

        with tempfile.TemporaryDirectory() as directory:
            checkpoint = Path(directory) / "model.pt"
            torch.save({
                "format_version": dqn.CHECKPOINT_VERSION, "course": course,
                "model_state": model.state_dict(), "mask_edge_actions": True,
            }, checkpoint)
            self.assertEqual(dqn.load_policy(checkpoint)(observation), 3)
