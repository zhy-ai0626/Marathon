"""Export locked ENDLESS_V3 DuelingQNetwork weights to compact big-endian binary for Java."""

import argparse
import struct
from pathlib import Path

import numpy as np
import torch

import dqn


ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CHECKPOINT = ROOT / "ai" / "artifacts" / "endless-v3.5" / "model.pt"
DEFAULT_OUTPUT = ROOT / "src" / "main" / "resources" / "assets" / "ai" / "endless_v3_dueling.bin"
DEFAULT_GOLDEN = ROOT / "src" / "test" / "resources" / "ai" / "dueling_qnet_golden.txt"

MAGIC = b"YAI1"
FORMAT_VERSION = 1
TENSOR_KEYS = (
    ("trunk.0.weight", (256, 122)),
    ("trunk.0.bias", (256,)),
    ("trunk.1.weight", (256,)),
    ("trunk.1.bias", (256,)),
    ("trunk.3.weight", (256, 256)),
    ("trunk.3.bias", (256,)),
    ("value_head.0.weight", (128, 256)),
    ("value_head.0.bias", (128,)),
    ("value_head.2.weight", (1, 128)),
    ("value_head.2.bias", (1,)),
    ("advantage_head.0.weight", (128, 256)),
    ("advantage_head.0.bias", (128,)),
    ("advantage_head.2.weight", (5, 128)),
    ("advantage_head.2.bias", (5,)),
)


def build_golden_observations():
    return [
        (
            "center_grounded",
            {
                "x": 0.0, "lane": 0, "speed": 26.0, "y": 0.0, "sliding": False,
                "obstacleDistances": [24.0, 9.0, 60.0],
                "obstacleTypes": ["LANE_BLOCK", "JUMP_OBSTACLE", "NONE"],
                "extended": {
                    "obstacleTailDistances": [31.0, 10.2, 0.0],
                    "secondObstacleDistances": [60.0, 35.0, 60.0],
                    "secondObstacleTypes": ["NONE", "SLIDE_OBSTACLE", "NONE"],
                    "velocityY": 0.0, "slideRemaining": 0.0, "floorY": 0.0,
                },
                "pickups": {
                    "coinDistances": [60.0, 12.0, 20.0],
                    "coinCounts30m": [0, 5, 3],
                    "coinHigh": [False, True, False],
                    "itemDistances": [60.0, 60.0, 18.0],
                    "itemTypes": ["NONE", "NONE", "MAGNET"],
                    "magnetRemaining": 0.0, "boostRemaining": 0.0, "multiplierRemaining": 4.0,
                    "baseSpeed": 22.0, "capsules": 1,
                },
            },
            0,
        ),
        (
            "left_edge_lane",
            {
                "x": -4.0, "lane": -1, "speed": 31.5, "y": 0.0, "sliding": True,
                "obstacleDistances": [14.0, 4.0, 60.0],
                "obstacleTypes": ["LANE_BLOCK", "LANE_BLOCK", "NONE"],
                "extended": {
                    "obstacleTailDistances": [21.0, 11.0, 0.0],
                    "secondObstacleDistances": [60.0, 60.0, 60.0],
                    "secondObstacleTypes": ["NONE", "NONE", "NONE"],
                    "velocityY": 0.0, "slideRemaining": 0.35, "floorY": 0.0,
                },
                "pickups": {
                    "coinDistances": [5.0, 60.0, 60.0],
                    "coinCounts30m": [4, 0, 0],
                    "coinHigh": [False, False, False],
                    "itemDistances": [60.0, 60.0, 60.0],
                    "itemTypes": ["NONE", "NONE", "NONE"],
                    "magnetRemaining": 2.5, "boostRemaining": 0.0, "multiplierRemaining": 0.0,
                    "baseSpeed": 31.5, "capsules": 0,
                },
            },
            4,
        ),
        (
            "right_edge_lane",
            {
                "x": 4.0, "lane": 1, "speed": 35.0, "y": 0.0, "sliding": False,
                "obstacleDistances": [60.0, 16.0, 8.5],
                "obstacleTypes": ["NONE", "SLIDE_OBSTACLE", "LANE_BLOCK"],
                "extended": {
                    "obstacleTailDistances": [0.0, 17.5, 15.5],
                    "secondObstacleDistances": [60.0, 42.0, 60.0],
                    "secondObstacleTypes": ["NONE", "NONE", "NONE"],
                    "velocityY": 0.0, "slideRemaining": 0.0, "floorY": 0.0,
                },
            },
            2,
        ),
        (
            "airborne_ascending",
            {
                "x": -1.8, "lane": 0, "speed": 29.0, "y": 1.6, "sliding": False,
                "obstacleDistances": [60.0, 6.0, 18.0],
                "obstacleTypes": ["NONE", "JUMP_OBSTACLE", "LANE_BLOCK"],
                "extended": {
                    "obstacleTailDistances": [0.0, 7.2, 25.0],
                    "secondObstacleDistances": [60.0, 28.0, 60.0],
                    "secondObstacleTypes": ["NONE", "LANE_BLOCK", "NONE"],
                    "velocityY": 7.5, "slideRemaining": 0.0, "floorY": 0.0,
                },
            },
            3,
        ),
        (
            "elevated_roof_grounded",
            {
                "x": 0.0, "lane": 0, "speed": 33.0, "y": 3.0, "sliding": False,
                "obstacleDistances": [20.0, 8.0, 60.0],
                "obstacleTypes": ["LANE_BLOCK", "LANE_BLOCK", "NONE"],
                "extended": {
                    "obstacleTailDistances": [27.0, 15.0, 0.0],
                    "secondObstacleDistances": [60.0, 60.0, 60.0],
                    "secondObstacleTypes": ["NONE", "NONE", "NONE"],
                    "velocityY": 0.0, "slideRemaining": 0.0, "floorY": 3.0,
                },
            },
            0,
        ),
        (
            "elevated_roof_jumped_above",
            {
                "x": 0.0, "lane": 0, "speed": 33.0, "y": 3.5, "sliding": False,
                "obstacleDistances": [20.0, 8.0, 60.0],
                "obstacleTypes": ["LANE_BLOCK", "LANE_BLOCK", "NONE"],
                "extended": {
                    "obstacleTailDistances": [27.0, 15.0, 0.0],
                    "secondObstacleDistances": [60.0, 60.0, 60.0],
                    "secondObstacleTypes": ["NONE", "NONE", "NONE"],
                    "velocityY": -2.0, "slideRemaining": 0.0, "floorY": 3.0,
                },
            },
            3,
        ),
    ]


def export(checkpoint_path: Path, output_path: Path, golden_path: Path):
    ckpt = torch.load(checkpoint_path, map_location="cpu", weights_only=True)
    if ckpt.get("course") != "ENDLESS_V3" or ckpt.get("architecture") != "dueling":
        raise ValueError(f"Unsupported checkpoint for Java export: {checkpoint_path}")
    input_size, hidden_size, action_count = tuple(ckpt["network_shape"])
    head_hidden = max(64, hidden_size // 2)
    ticks_per_action = int(ckpt.get("ticks_per_action", 3))
    mask_edge = bool(ckpt.get("mask_edge_actions", True))
    mask_airborne = bool(ckpt.get("mask_airborne", True))
    mask_roof = bool(ckpt.get("mask_roof_sidestep", False))
    flags = (1 if mask_edge else 0) | (2 if mask_airborne else 0) | (4 if mask_roof else 0)

    net = dqn.make_network("ENDLESS_V3", architecture="dueling")
    net.load_state_dict(ckpt["model_state"])
    net.eval()
    ln_eps = float(net.trunk[1].eps)

    state_dict = net.state_dict()
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("wb") as f:
        f.write(MAGIC)
        f.write(struct.pack(
            ">iiiiiiBf",
            FORMAT_VERSION, input_size, hidden_size, head_hidden, action_count,
            ticks_per_action, flags, ln_eps,
        ))
        for key, expected_shape in TENSOR_KEYS:
            arr = state_dict[key].detach().cpu().contiguous().numpy()
            if tuple(arr.shape) != expected_shape:
                raise ValueError(f"Unexpected tensor shape for {key}: {arr.shape} vs {expected_shape}")
            f.write(arr.astype(">f4").tobytes())

    golden_path.parent.mkdir(parents=True, exist_ok=True)
    lines = []
    with torch.inference_mode():
        for name, obs, prev_action in build_golden_observations():
            vec = dqn.encode_observation_v3(obs, prev_action=prev_action)
            st = torch.from_numpy(vec)
            raw_q = net(st.unsqueeze(0)).squeeze(0)
            masked_q = dqn.mask_valid_actions(
                raw_q, st,
                mask_edge_actions=mask_edge,
                mask_airborne=mask_airborne,
                mask_roof_sidestep=mask_roof,
            )
            action = int(masked_q.argmax().item())
            lines.append(f"CASE {name}")
            lines.append("STATE " + " ".join(f"{float(v):.9g}" for v in vec))
            lines.append("RAW_Q " + " ".join(f"{float(v):.9g}" for v in raw_q.tolist()))
            lines.append("MASKED_Q " + " ".join(
                ("-INF" if float(v) == float("-inf") else f"{float(v):.9g}") for v in masked_q.tolist()
            ))
            lines.append(f"ACTION {action}")
    golden_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Exported {output_path} ({output_path.stat().st_size} bytes), flags={flags}, golden={golden_path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checkpoint", type=Path, default=DEFAULT_CHECKPOINT)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--golden", type=Path, default=DEFAULT_GOLDEN)
    args = parser.parse_args()
    export(args.checkpoint, args.output, args.golden)


if __name__ == "__main__":
    main()
