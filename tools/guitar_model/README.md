# Experimental guitar-specialist model conversion

This folder contains a **desktop-only** converter for the experimental
[HTDemucs 6s Guitar Fine-Tuned checkpoint](https://huggingface.co/adityalakhani/htdemucs-6s-guitar-ft).
It does not change the Android app, the bundled model, or the stable playback
and separation flow.

## Why conversion is needed

The Android native engine reads Demucs `.safetensors` weights. The specialist
model is distributed as a PyTorch checkpoint containing
`checkpoint["model_state_dict"]`. The converter preserves the bare state-dict
tensor names because they match the native HTDemucs 6s safetensors layout.
The `models.0.` prefix belongs to the runtime BagOfModels wrapper and must
**not** be added to the exported native safetensors file.

## Requirements

Use a desktop with enough RAM and Python 3.10+:

```bash
python -m pip install "torch>=2.1" "safetensors>=0.4"
```

Download these two model files separately:

- Specialist checkpoint: `guitar_htdemucs_6s.pt` from the Hugging Face model
  repository above (about 330 MB).
- Official stock reference: `5c90dfd2.safetensors` from
  [Meta HTDemucs 6s](https://huggingface.co/adefossez/HTDemucs-6s).

Convert and require an exact match of tensor names and dimensions:

```bash
python tools/guitar_model/convert_checkpoint.py \
  guitar_htdemucs_6s.pt \
  guitar_htdemucs_6s.safetensors \
  --base-safetensors 5c90dfd2.safetensors
```

The reference comparison is strongly recommended and should be treated as
mandatory before using the output in the Android app. The converter also writes
the native engine's six-source `args` metadata (including `piano`); without it,
the pinned native loader can misclassify the file as a four-source model. The
script refuses to overwrite an existing output and rejects unsupported tensor
types, invalid values, missing state dictionaries, or mismatched tensor layouts.

## Important status

This is only the first compatibility gate. A successful conversion does not
prove that the C++ engine will load the fine-tuned weights or that guitar
quality improves on metal recordings. The converted file must pass a real load-and-separate test in the pinned native
engine and then be compared against the stock model on identical audio. The
Android test build keeps the stock guitar stem as A and writes the specialist
model's guitar stem as B; model switching releases the previous native model
before allocating the next one to limit peak memory. The standard model remains the fallback.

The model card reports a modest average improvement on its 24-track
MoisesDB validation split and explicitly notes that extreme high-gain metal
and cymbal bleed remain difficult. Do not treat those reported metrics as a
guarantee for any particular song.

Model license: Apache-2.0. Base HTDemucs 6s weights: MIT.
