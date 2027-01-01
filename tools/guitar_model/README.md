# Experimental guitar-specialist model conversion

This folder contains a **desktop-only** converter for the experimental
[HTDemucs 6s Guitar Fine-Tuned checkpoint](https://huggingface.co/adityalakhani/htdemucs-6s-guitar-ft).
It does not change the Android app, the bundled model, or the stable playback
and separation flow.

## Why conversion is needed

The Android native engine reads Demucs `.safetensors` weights. The specialist
model is distributed as a PyTorch checkpoint containing
`checkpoint["model_state_dict"]`. The model author's loading example wraps
each bare state-dict key with `models.0.` before loading it into Demucs'
six-source BagOfModels architecture. This converter performs that same key
mapping and writes a safetensors file.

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
mandatory before using the output in the Android app. The script refuses to
overwrite an existing output and rejects unsupported tensor types, invalid
values, missing state dictionaries, or mismatched tensor layouts.

## Important status

This is only the first compatibility gate. A successful conversion does not
prove that the C++ engine will load the fine-tuned weights or that guitar
quality improves on metal recordings. The converted file must next be tested
with the pinned native engine and then compared against the stock model on
identical audio. The standard model remains the fallback.

The model card reports a modest average improvement on its 24-track
MoisesDB validation split and explicitly notes that extreme high-gain metal
and cymbal bleed remain difficult. Do not treat those reported metrics as a
guarantee for any particular song.

Model license: Apache-2.0. Base HTDemucs 6s weights: MIT.
