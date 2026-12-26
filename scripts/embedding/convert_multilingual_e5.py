#!/usr/bin/env python3
"""Convert multilingual E5 Small to GGUF while preserving its XLM-R SentencePiece vocabulary.

The upstream config declares BertModel but its tokenizer is XLM-R SentencePiece. The stock
llama.cpp BertModel converter treats it as WordPiece; XLMRobertaModel conversion shifts
position IDs. This adapter keeps the Bert encoder's position IDs and exports the actual
SentencePiece vocabulary via BertModel._xlmroberta_set_vocab().

Adapted from the MIT-licensed Brulion conversion approach:
https://github.com/janusz-bit/brulion/blob/main/scripts/semantic/convert_e5_gguf.py
Copyright (c) 2026 janusz-bit and Brulion contributors.
"""

import argparse
import json
import sys
import tempfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--llama-src", required=True, type=Path)
parser.add_argument("model_dir", type=Path)
parser.add_argument("output", type=Path)
parser.add_argument("--outtype", default="f16")
args = parser.parse_args()

llama_src = args.llama_src.resolve()
if not (llama_src / "convert_hf_to_gguf.py").is_file():
    raise SystemExit(f"llama.cpp source not found: {llama_src}")

sys.path.insert(0, str(llama_src / "gguf-py"))
sys.path.insert(0, str(llama_src))

import convert_hf_to_gguf as converter  # noqa: E402
import conversion  # noqa: E402
import gguf  # noqa: E402
from conversion import ModelBase  # noqa: E402
from conversion.bert import BertModel  # noqa: E402


@ModelBase.register("TesltecE5BertModel")
class TesltecE5BertModel(BertModel):
    model_arch = gguf.MODEL_ARCH.BERT

    def set_vocab(self):
        self._xlmroberta_set_vocab()


conversion.TEXT_MODEL_MAP["TesltecE5BertModel"] = "bert"

model_dir = args.model_dir.resolve()
required = [
    "config.json",
    "model.safetensors",
    "sentencepiece.bpe.model",
    "tokenizer.json",
    "tokenizer_config.json",
    "special_tokens_map.json",
    "modules.json",
    "1_Pooling/config.json",
]
missing = [name for name in required if not (model_dir / name).is_file()]
if missing:
    raise SystemExit("Missing required E5 source files: " + ", ".join(missing))

with tempfile.TemporaryDirectory(prefix="tesltec-e5-") as temp_dir:
    converted_source = Path(temp_dir)
    for source in model_dir.iterdir():
        (converted_source / source.name).symlink_to(source.resolve())

    config_path = converted_source / "config.json"
    config = json.loads(config_path.read_text(encoding="utf-8"))
    config["architectures"] = ["TesltecE5BertModel"]
    config_path.unlink()
    config_path.write_text(json.dumps(config), encoding="utf-8")

    sys.argv = [
        "convert_hf_to_gguf.py",
        str(converted_source),
        "--outfile",
        str(args.output.resolve()),
        "--outtype",
        args.outtype,
    ]
    converter.main()
