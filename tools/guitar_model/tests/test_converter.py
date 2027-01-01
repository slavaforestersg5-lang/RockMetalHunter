import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import torch
from safetensors import safe_open
from safetensors.torch import save_file


# test_converter.py -> tests -> guitar_model -> tools -> repository root
ROOT = Path(__file__).resolve().parents[3]
CONVERTER = ROOT / "tools" / "guitar_model" / "convert_checkpoint.py"


class ConverterTests(unittest.TestCase):
    def test_converts_and_checks_exact_native_base_layout(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            checkpoint = tmp / "specialist.pt"
            base = tmp / "base.safetensors"
            output = tmp / "specialist.safetensors"
            state = {
                "encoder.guitar_projection.weight": torch.ones((2, 3), dtype=torch.float32),
                "decoder.weight": torch.zeros((3,), dtype=torch.float16),
            }
            torch.save({"model_state_dict": state}, checkpoint)
            save_file(state, str(base))
            result = subprocess.run(
                [
                    sys.executable, str(CONVERTER), str(checkpoint), str(output),
                    "--base-safetensors", str(base),
                ],
                capture_output=True, text=True, check=False,
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertTrue(output.is_file())
            self.assertIn("exact tensor key set and shapes match", result.stdout)
            with safe_open(str(output), framework="pt", device="cpu") as converted:
                self.assertEqual(set(converted.keys()), set(state.keys()))
                metadata = converted.metadata()
                self.assertIn('"piano"', metadata.get("args", ""))
                self.assertEqual(metadata.get("tensor_key_layout"), "native_htdemucs_6s")

    def test_rejects_mismatched_base_shapes(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            checkpoint = tmp / "specialist.pt"
            base = tmp / "base.safetensors"
            output = tmp / "specialist.safetensors"
            torch.save(
                {"model_state_dict": {"guitar.weight": torch.ones((2, 3))}},
                checkpoint,
            )
            save_file({"guitar.weight": torch.ones((3, 2))}, str(base))
            result = subprocess.run(
                [
                    sys.executable, str(CONVERTER), str(checkpoint), str(output),
                    "--base-safetensors", str(base),
                ],
                capture_output=True, text=True, check=False,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(output.exists())
            self.assertIn("Tensor shape mismatch", result.stderr)

    def test_rejects_bag_of_models_prefixed_keys(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            checkpoint = tmp / "specialist.pt"
            output = tmp / "specialist.safetensors"
            torch.save(
                {"model_state_dict": {"models.0.guitar.weight": torch.ones((1,))}},
                checkpoint,
            )
            result = subprocess.run(
                [sys.executable, str(CONVERTER), str(checkpoint), str(output)],
                capture_output=True, text=True, check=False,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(output.exists())
            self.assertIn("BagOfModels wrapper prefix", result.stderr)

    def test_refuses_overwrite(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            checkpoint = tmp / "specialist.pt"
            output = tmp / "existing.safetensors"
            torch.save({"model_state_dict": {"guitar.weight": torch.ones((1,))}}, checkpoint)
            output.write_bytes(b"keep")
            result = subprocess.run(
                [sys.executable, str(CONVERTER), str(checkpoint), str(output)],
                capture_output=True, text=True, check=False,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(output.read_bytes(), b"keep")


if __name__ == "__main__":
    unittest.main()
