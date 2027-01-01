#!/usr/bin/env python3
"""Convert the guitar-fine-tuned HTDemucs 6s checkpoint to Demucs safetensors.

The Android C++ engine reads the official HTDemucs 6s safetensors key layout.
The specialist checkpoint stores the bare model_state_dict, so preserve those
keys exactly; the models.0. BagOfModels wrapper prefix is not part of the
native safetensors layout.
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import torch
from safetensors import safe_open
from safetensors.torch import save_file

WRAPPER_PREFIX = "models.0."
EXPECTED_SOURCES = ("drums", "bass", "other", "vocals", "guitar", "piano")


def load_checkpoint(path: Path) -> dict[str, torch.Tensor]:
    try:
        checkpoint = torch.load(path, map_location="cpu", weights_only=True)
    except TypeError as exc:
        raise RuntimeError(
            "This converter requires a PyTorch version supporting weights_only=True."
        ) from exc

    if not isinstance(checkpoint, dict):
        raise ValueError("Checkpoint root must be a dictionary.")
    state = checkpoint.get("model_state_dict")
    if not isinstance(state, dict) or not state:
        raise ValueError("Checkpoint has no non-empty 'model_state_dict'.")

    converted: dict[str, torch.Tensor] = {}
    for name, value in state.items():
        if not isinstance(name, str) or not isinstance(value, torch.Tensor):
            raise ValueError(f"Unexpected checkpoint entry: {name!r}")
        if name.startswith(WRAPPER_PREFIX):
            raise ValueError(
                f"Checkpoint key already contains the BagOfModels wrapper prefix: {name}"
            )
        if name in converted:
            raise ValueError(f"Duplicate tensor name: {name}")
        if value.layout != torch.strided:
            raise ValueError(f"Unsupported tensor layout for {name}: {value.layout}")
        if value.dtype not in (torch.float16, torch.float32, torch.bfloat16):
            raise ValueError(f"Unsupported tensor dtype for {name}: {value.dtype}")
        if not torch.isfinite(value).all().item():
            raise ValueError(f"Non-finite values found in tensor: {name}")
        converted[name] = value.detach().cpu().contiguous()

    return converted


def compare_base(converted: dict[str, torch.Tensor], base_path: Path) -> None:
    """Require exact tensor names and dimensions against the stock 6-stem model."""
    with safe_open(str(base_path), framework="pt", device="cpu") as base:
        base_keys = set(base.keys())
        new_keys = set(converted)
        missing = sorted(base_keys - new_keys)
        extra = sorted(new_keys - base_keys)
        if missing or extra:
            raise ValueError(
                "Fine-tuned checkpoint does not have the exact stock model key set. "
                f"Missing={missing[:8]} (total {len(missing)}); "
                f"extra={extra[:8]} (total {len(extra)})."
            )
        mismatched = []
        for key in sorted(base_keys):
            base_shape = tuple(base.get_tensor(key).shape)
            new_shape = tuple(converted[key].shape)
            if base_shape != new_shape:
                mismatched.append((key, base_shape, new_shape))
        if mismatched:
            raise ValueError(f"Tensor shape mismatch (first 8): {mismatched[:8]}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkpoint", type=Path, help="guitar_htdemucs_6s.pt")
    parser.add_argument("output", type=Path, help="output .safetensors path")
    parser.add_argument(
        "--base-safetensors",
        type=Path,
        help="optional official htdemucs_6s safetensors file; when supplied, "
             "all tensor names and shapes must match exactly",
    )
    args = parser.parse_args()

    if not args.checkpoint.is_file():
        parser.error(f"Checkpoint not found: {args.checkpoint}")
    if args.output.suffix != ".safetensors":
        parser.error("Output filename must end in .safetensors")
    if args.output.exists():
        parser.error(f"Refusing to overwrite existing output: {args.output}")

    try:
        tensors = load_checkpoint(args.checkpoint)
        if args.base_safetensors:
            if not args.base_safetensors.is_file():
                raise FileNotFoundError(args.base_safetensors)
            compare_base(tensors, args.base_safetensors)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        save_file(
            tensors,
            str(args.output),
            metadata={
                "format": "pt",
                "model": "htdemucs_6s_guitar_ft",
                "sources": ",".join(EXPECTED_SOURCES),
                # The pinned native engine uses this metadata field to distinguish 6-stem weights.
                "args": '["drums","bass","other","vocals","guitar","piano"]',
                "tensor_key_layout": "native_htdemucs_6s",
            },
        )
        print(f"Converted {len(tensors)} tensors to {args.output}")
        print(f"Output size: {args.output.stat().st_size:,} bytes")
        if args.base_safetensors:
            print("PASS: exact tensor key set and shapes match stock HTDemucs 6s.")
        else:
            print("NOTE: run again with --base-safetensors before Android use.")
        return 0
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        if args.output.exists():
            args.output.unlink()
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
