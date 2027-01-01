import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import torch
from safetensors.torch import save_file


# test_converter.py -> tests -> guitar_model -> tools -> repository root
ROOT = Path(__file__).resolve().parents[3]
CONVERTER = ROOT / "tools" / "guitar_model" / "convert_checkpoint.py"


class ConverterTests(unittest.TestCase):
    def test_converts_and_checks_exact_base_layout(self):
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
            save_file(
                {f"models.0.{key}": value for key, value in state.items()},
                str(base),
            )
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
            save_file({"models.0.guitar.weight": torch.ones((3, 2))}, str(base))
            result = subprocess.run(
                [
                    sys.executable, str(CONVERTER), str(checkpoint), str(output),
                    "--base-safetensors", str(base),
                ],
                capture_output=True, text=True, check=False,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(output.exists())
            self.assertIn("shape mismatch", result.stderr)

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
