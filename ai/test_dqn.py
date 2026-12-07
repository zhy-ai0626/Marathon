import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import torch
from torch import nn

import dqn


class DqnTest(unittest.TestCase):
    def test_split_slide_reward_preserves_jump_and_effective_lane_costs(self):
        reward = dqn.shaped_reward
        cases = (
            (dqn.JUMP, False, None, 0.92),
            (dqn.SLIDE, False, None, 0.92),
            (dqn.JUMP, False, 0.16, 0.92),
            (dqn.SLIDE, False, 0.16, 0.84),
            (dqn.SLIDE, False, 0.0, 1.0),
            (dqn.LEFT, True, 0.16, 0.76),
            (dqn.LEFT, False, 0.16, 1.0),
        )
        for action, changed_lane, slide_cost, expected in cases:
            with self.subTest(action=action, changed_lane=changed_lane, slide_cost=slide_cost):
                self.assertAlmostEqual(reward(1.0, changed_lane, action, 0.24, 0.08, slide_cost), expected)

    def test_joint_action_checkpoint_prioritizes_completions_then_action_limits(self):
        rank = dqn.joint_action_validation_rank
        limits = (21.49, 9.064, 8.217)
        self.assertGreater(rank(50, 50, 712.5, (25, 7, 7), limits),
                           rank(49, 50, 705.0, (8, 7, 7), limits))
        self.assertGreater(rank(50, 50, 712.5, (14, 8, 8), limits),
                           rank(50, 50, 712.5, (6, 10, 7), limits))
        self.assertGreater(rank(50, 50, 712.5, (7, 8, 8), limits),
                           rank(50, 50, 712.5, (14, 8, 8), limits))

    def test_joint_action_checkpoint_fallback_uses_normalized_violations(self):
        rank = dqn.joint_action_validation_rank
        limits = (20, 8, 8)
        self.assertGreater(rank(50, 50, 712.5, (22, 8, 8), limits),
                           rank(50, 50, 712.5, (10, 10, 6), limits))
        self.assertGreater(rank(50, 50, 712.5, (10, 8, 0), (20, 8, 0)),
                           rank(50, 50, 712.5, (8, 7, 1), (20, 8, 0)))

    def test_vertical_cost_checkpoint_prioritizes_survival_floor_then_action_count(self):
        rank = dqn.vertical_validation_rank
        self.assertGreater(rank(49, 50, 705.0, 10, 12), rank(48, 50, 710.0, 8, 8))
        self.assertGreater(rank(49, 50, 705.0, 10, 12), rank(50, 50, 712.5, 12, 14))
        self.assertGreater(rank(50, 50, 712.5, 11, 11), rank(50, 50, 712.5, 8, 14))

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

    def test_pickup_encoding_and_v2_checkpoint_compatibility(self):
        self.assertEqual(dqn.network_shape("ENDLESS_PICKUP"), (57, 128, 5))
        obs = {
            "x": 0.0, "lane": 0, "speed": 36.0, "y": 0.0, "sliding": False,
            "obstacleDistances": [60.0, 30.0, 15.0],
            "obstacleTypes": ["NONE", "NONE", "JUMP_OBSTACLE"],
            "pickups": {
                "coinDistances": [6.0, 12.0, 60.0],
                "coinCounts30m": [15, 3, 0],
                "coinHigh": [True, False, False],
                "itemDistances": [18.0, 60.0, 30.0],
                "itemTypes": ["ENERGY_DRINK", "NONE", "MAGNET"],
                "magnetRemaining": 5.0,
                "boostRemaining": 1.5,
                "multiplierRemaining": 10.0,
                "baseSpeed": 24.0,
                "capsules": 2,
            },
        }
        vec = dqn.encode_observation(obs, pickups=True)
        self.assertEqual(vec.shape, (57,))
        # coinDistances/60, coinCounts30m clipped /10, coinHigh, itemDistances/60
        self.assertAlmostEqual(float(vec[25]), 0.1, places=5)
        self.assertAlmostEqual(float(vec[28]), 1.0, places=5)
        self.assertAlmostEqual(float(vec[29]), 0.3, places=5)
        self.assertAlmostEqual(float(vec[31]), 1.0, places=5)
        self.assertAlmostEqual(float(vec[34]), 0.3, places=5)
        # lane -1 itemType = ENERGY_DRINK -> index 1 in PICKUP_ITEM_TYPES -> 37 + 1 = 38
        self.assertAlmostEqual(float(vec[38]), 1.0, places=5)
        # lane 1 itemType = MAGNET -> index 0 in lane 2 -> 37 + 10 = 47
        self.assertAlmostEqual(float(vec[47]), 1.0, places=5)
        # magnet=0.5, boost=0.5, mult=1.0, baseSpeed=24/30=0.8, capsules=1.0
        self.assertAlmostEqual(float(vec[52]), 0.5, places=5)
        self.assertAlmostEqual(float(vec[53]), 0.5, places=5)
        self.assertAlmostEqual(float(vec[54]), 1.0, places=5)
        self.assertAlmostEqual(float(vec[55]), 0.8, places=5)
        self.assertAlmostEqual(float(vec[56]), 1.0, places=5)

        # Without pickups dict (fixed course compatibility), encodes neutral 57-dim vector.
        obs_no_pickups = {k: v for k, v in obs.items() if k != "pickups"}
        vec_fallback = dqn.encode_observation(obs_no_pickups, course="ENDLESS_PICKUP")
        self.assertEqual(vec_fallback.shape, (57,))
        self.assertAlmostEqual(float(vec_fallback[55]), 36.0 / 30.0, places=5)

        model_v2 = dqn.make_network("ENDLESS_PICKUP")
        with torch.no_grad():
            model_v2[-1].weight.zero_()
            model_v2[-1].bias.copy_(torch.tensor([0.0, 0.0, 5.0, 0.0, 0.0]))
        with tempfile.TemporaryDirectory() as directory:
            v2_path = Path(directory) / "v2.pt"
            torch.save({
                "format_version": dqn.CHECKPOINT_VERSION,
                "obs_version": dqn.OBS_VERSION_V2,
                "course": "ENDLESS_PICKUP",
                "network_shape": dqn.network_shape("ENDLESS_PICKUP"),
                "model_state": model_v2.state_dict(),
                "mask_edge_actions": True,
            }, v2_path)
            self.assertEqual(dqn.load_policy(v2_path)(obs), 2)
            self.assertEqual(dqn.load_policy(v2_path)(obs_no_pickups), 2)

    def test_v3_encoding_shape_and_airborne_action_mask(self):
        self.assertEqual(dqn.network_shape("ENDLESS_V3"), (122, 256, 5))
        obs = {
            "x": -4.0, "lane": -1, "speed": 28.0, "y": 2.4, "sliding": False,
            "obstacleDistances": [0.0, 12.0, 60.0],
            "obstacleTypes": ["LANE_BLOCK", "JUMP_OBSTACLE", "NONE"],
            "extended": {
                "obstacleTailDistances": [5.5, 13.2, 0.0],
                "secondObstacleDistances": [18.0, 30.0, 60.0],
                "secondObstacleTypes": ["SLIDE_OBSTACLE", "NONE", "NONE"],
                "velocityY": 8.0,
                "slideRemaining": 0.0,
                "floorY": 0.0,
            },
        }
        vec = dqn.encode_observation_v3(obs, prev_action=dqn.JUMP)
        self.assertEqual(vec.shape, (dqn.ENDLESS_V3_INPUT_SIZE,))
        self.assertAlmostEqual(float(vec[dqn.Y_NORM_FEATURE]), 2.4 / 3.3, places=5)
        self.assertAlmostEqual(float(vec[dqn.VEL_Y_NORM_FEATURE]), 8.0 / 20.0, places=5)
        self.assertAlmostEqual(float(vec[13 + dqn.JUMP]), 1.0, places=5)

        values = torch.tensor([[1.0, 9.0, 2.0, 8.0, 7.0]])
        masked = dqn.mask_valid_actions(values, torch.from_numpy(vec).unsqueeze(0),
                                        mask_edge_actions=True, mask_airborne=True)
        # lane == -1 masks LEFT; vy > 0.1 masks JUMP and SLIDE -> RIGHT(2) wins over KEEP(0).
        self.assertEqual(int(masked.argmax(dim=1).item()), dqn.RIGHT)

        # Descending close to ground (vy <= 0.1, y - floorY <= 1.2) keeps JUMP/SLIDE unmasked for buffer.
        obs["y"] = 0.6
        obs["extended"]["velocityY"] = -6.0
        vec_desc = torch.from_numpy(dqn.encode_observation_v3(obs)).unsqueeze(0)
        masked_desc = dqn.mask_valid_actions(values, vec_desc, mask_edge_actions=True, mask_airborne=True)
        self.assertEqual(int(masked_desc.argmax(dim=1).item()), dqn.JUMP)

    def test_dueling_network_nstep_buffer_and_v3_checkpoint_roundtrip(self):
        net = dqn.make_network("ENDLESS_V3", architecture="dueling")
        self.assertIsInstance(net, dqn.DuelingQNetwork)
        x = torch.zeros((2, dqn.ENDLESS_V3_INPUT_SIZE))
        out = net(x)
        self.assertEqual(out.shape, (2, 5))

        buf = dqn.NStepReplayBuffer(seed=42, input_size=4, capacity=64, batch_size=2, n_step=3, gamma=0.5)
        s0 = dqn.np.zeros(4, dtype=dqn.np.float32)
        s1 = dqn.np.ones(4, dtype=dqn.np.float32)
        s2 = dqn.np.full(4, 2.0, dtype=dqn.np.float32)
        s3 = dqn.np.full(4, 3.0, dtype=dqn.np.float32)
        buf.add_step(s0, 1, 1.0, s1, False, False)
        buf.add_step(s1, 2, 2.0, s2, False, False)
        buf.add_step(s2, 3, 4.0, s3, True, True)
        self.assertEqual(buf.count, 3)
        # First committed transition: 1 + 0.5*2 + 0.25*4 = 3.0, next=s3, term=True, discount=0.125.
        self.assertAlmostEqual(float(buf.rewards[0]), 3.0, places=5)
        self.assertTrue(bool(buf.terminated[0]))
        self.assertAlmostEqual(float(buf.discounts[0]), 0.125, places=5)

        with tempfile.TemporaryDirectory() as directory:
            ckpt = Path(directory) / "v3.pt"
            torch.save({
                "format_version": dqn.CHECKPOINT_VERSION,
                "obs_version": dqn.OBS_VERSION_V3,
                "course": "ENDLESS_V3",
                "architecture": "dueling",
                "network_shape": dqn.network_shape("ENDLESS_V3"),
                "model_state": net.state_dict(),
                "mask_edge_actions": True,
                "mask_airborne": True,
                "ticks_per_action": 3,
            }, ckpt)
            policy = dqn.load_policy(ckpt)
            self.assertTrue(policy.extended_obs)
            self.assertEqual(policy.ticks_per_action, 3)
            action = policy({
                "x": 0.0, "lane": 0, "speed": 20.0, "y": 0.0, "sliding": False,
                "obstacleDistances": [60.0, 60.0, 60.0],
                "obstacleTypes": ["NONE", "NONE", "NONE"],
            })
            self.assertIn(action, range(5))

    def test_v3_reward_and_valid_exploration_actions(self):
        import runner
        import train_endless_v3 as tv3
        obs_air = {
            "lane": -1, "y": 2.0,
            "extended": {"velocityY": 5.0, "floorY": 0.0},
        }
        self.assertEqual(tv3.valid_exploration_actions(obs_air), (runner.KEEP, dqn.RIGHT))

        res_crash = {"reward": 0.5, "terminated": True, "revives": 0, "runCoinsEarned": 2, "pickups": {"MAGNET": 1}}
        r, coins, pickups, revives = tv3.compute_v3_reward(res_crash, dqn.JUMP, 0, 1, 0, {}, 0)
        # 0.5 - 5.0(crash) - 0.04(lane) - 0.03(jump) + 0.04(2 coins) + 0.35(magnet) = -4.18
        self.assertAlmostEqual(r, -4.18, places=5)
        self.assertEqual(coins, 2)
        self.assertEqual(pickups["MAGNET"], 1)
        self.assertEqual(revives, 0)

        # Roof-safe exploration action filtering & scaled coin/item bonuses for V3.5
        obs_roof = {"lane": 0, "y": 3.0, "extended": {"velocityY": 0.0, "floorY": 3.0}}
        self.assertEqual(
            tv3.valid_exploration_actions(obs_roof, mask_roof_sidestep=True),
            (runner.KEEP, dqn.JUMP, dqn.SLIDE),
        )
        r_v35, _, _, _ = tv3.compute_v3_reward(
            res_crash, dqn.JUMP, 0, 1, 0, {}, 0, coin_reward=0.01, item_bonus_scale=0.45
        )
        # 0.5 - 5.0 - 0.04 - 0.03 + 0.02 + 0.35*0.45 = -4.3925
        self.assertAlmostEqual(r_v35, -4.3925, places=5)

    def test_roof_sidestep_mask_blocks_lateral_on_roof_unless_airborne_above_roof(self):
        base_obs = {
            "x": 0.0, "lane": 0, "speed": 30.0, "y": 3.0, "sliding": False,
            "obstacleDistances": [60.0, 8.0, 60.0],
            "obstacleTypes": ["NONE", "LANE_BLOCK", "NONE"],
            "extended": {
                "obstacleTailDistances": [0.0, 10.0, 0.0],
                "secondObstacleDistances": [60.0, 60.0, 60.0],
                "secondObstacleTypes": ["NONE", "NONE", "NONE"],
                "velocityY": 0.0,
                "slideRemaining": 0.0,
                "floorY": 3.0,
            },
        }
        values = torch.tensor([[1.0, 9.0, 8.0, 5.0, 4.0]])

        # Elevated (floorY == 3.0, y == 3.0) even with close LANE_BLOCK -> LEFT/RIGHT masked, JUMP wins.
        vec_safe = torch.from_numpy(dqn.encode_observation_v3(base_obs)).unsqueeze(0)
        masked_safe = dqn.mask_valid_actions(
            values, vec_safe, mask_edge_actions=True, mask_airborne=True, mask_roof_sidestep=True
        )
        self.assertEqual(int(masked_safe.argmax(dim=1).item()), dqn.JUMP)

        # Jumped cleanly above container roof (floorY == 3.0, y == 3.5 -> clearance > 0.15 m) -> LEFT/RIGHT unmasked.
        obs_jumped = {**base_obs, "y": 3.5}
        vec_jumped = torch.from_numpy(dqn.encode_observation_v3(obs_jumped)).unsqueeze(0)
        masked_jumped = dqn.mask_valid_actions(
            values, vec_jumped, mask_edge_actions=True, mask_airborne=True, mask_roof_sidestep=True
        )
        self.assertEqual(int(masked_jumped.argmax(dim=1).item()), dqn.LEFT)

        # Grounded (floorY == 0.0, y == 0.0) -> LEFT/RIGHT unmasked.
        obs_ground = {
            **base_obs,
            "y": 0.0,
            "extended": {**base_obs["extended"], "floorY": 0.0},
        }
        vec_ground = torch.from_numpy(dqn.encode_observation_v3(obs_ground)).unsqueeze(0)
        masked_ground = dqn.mask_valid_actions(
            values, vec_ground, mask_edge_actions=True, mask_airborne=True, mask_roof_sidestep=True
        )
        self.assertEqual(int(masked_ground.argmax(dim=1).item()), dqn.LEFT)
