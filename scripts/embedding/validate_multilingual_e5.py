#!/usr/bin/env python3
"""Compare the quantized GGUF encoder with the original Hugging Face E5 reference."""

import argparse
import json
import subprocess
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as functional
from transformers import AutoModel, AutoTokenizer

QUERIES = [
    "query: How do I calculate the power and torque of an elevator traction motor?",
    "query: ظرفیت کابین آسانسور بر چه اساسی تعیین می‌شود؟",
    "query: What parts make up an elevator door suspension and guide system?",
    "query: سرویس و نگهداری دوره‌ای آسانسور شامل چه کارهایی است؟",
    "query: How does a hydraulic elevator jack work?",
    "query: برای نصب ریل راهنمای کابین چه نکاتی مهم است؟",
]

PASSAGES = [
    "passage: محاسبه توان و گشتاور موتور کششی آسانسور با بار، سرعت، قطر فلکه و آرایش سیم‌بکسل انجام می‌شود.",
    "passage: Elevator passenger capacity is derived from the rated load and the adopted passenger mass per person.",
    "passage: اجزای مکانیزم درب شامل لته‌ها، ریل بالا و پایین، آویزها، کفشک‌ها و اپراتور است.",
    "passage: Routine elevator maintenance includes inspecting safety devices, door operation, brakes, ropes, lubrication and wear.",
    "passage: جک هیدرولیک با فشار روغن، سیلندر و پیستون یا پلانجر کابین را در مسیر عمودی حرکت می‌دهد.",
    "passage: Elevator guide rail installation requires aligned brackets, correct spacing, plumb rails and verified fasteners.",
    "passage: رنگ کابین، طرح کف، آینه و نورپردازی از گزینه‌های طراحی داخلی هستند.",
    "passage: The invoice workflow creates a customer invoice and records approval status.",
    "passage: A software release pipeline runs unit tests and packages application artifacts.",
    "passage: OCR extracts searchable text from scanned Persian and English PDF pages.",
    "passage: Escalator handrails and step chains require inspection for wear and tension.",
    "passage: The Android interface stores user preferences and displays conversation history.",
]


def reference_embeddings(model_dir: Path, texts: list[str]) -> np.ndarray:
    tokenizer = AutoTokenizer.from_pretrained(model_dir, use_fast=False, local_files_only=True)
    model = AutoModel.from_pretrained(model_dir, local_files_only=True)
    model.eval()
    batch = tokenizer(
        texts,
        max_length=512,
        padding=True,
        truncation=True,
        return_tensors="pt",
    )
    with torch.inference_mode():
        hidden = model(**batch).last_hidden_state
        mask = batch["attention_mask"].unsqueeze(-1).to(hidden.dtype)
        pooled = (hidden * mask).sum(dim=1) / mask.sum(dim=1).clamp(min=1)
        normalized = functional.normalize(pooled, p=2, dim=1)
    return normalized.cpu().numpy().astype(np.float32)


def gguf_embeddings(binary: Path, model: Path, texts: list[str]) -> np.ndarray:
    separator = "<#TESLTEC_E5_SEPARATOR#>"
    if any(separator in text for text in texts):
        raise ValueError("Embedding input contains the reserved batch separator.")
    prompt = separator.join(texts)
    command = [
        str(binary),
        "-m", str(model),
        "--pooling", "mean",
        "--embd-normalize", "2",
        "--embd-output-format", "array",
        "--embd-separator", separator,
        "-c", "512",
        "-p", prompt,
    ]
    completed = subprocess.run(command, check=True, text=True, capture_output=True)
    try:
        values = json.loads(completed.stdout)
    except json.JSONDecodeError as error:
        raise RuntimeError(
            "llama-embedding did not return JSON. stdout="
            + completed.stdout[-2000:]
            + " stderr="
            + completed.stderr[-2000:]
        ) from error
    return np.asarray(values, dtype=np.float32)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--model-dir", required=True, type=Path)
    parser.add_argument("--gguf", required=True, type=Path)
    parser.add_argument("--llama-embedding", required=True, type=Path)
    args = parser.parse_args()

    texts = QUERIES + PASSAGES
    reference = reference_embeddings(args.model_dir, texts)
    converted = gguf_embeddings(args.llama_embedding, args.gguf, texts)

    expected_shape = (len(texts), 384)
    if reference.shape != expected_shape:
        raise AssertionError(f"Reference shape {reference.shape}, expected {expected_shape}")
    if converted.shape != expected_shape:
        raise AssertionError(f"GGUF shape {converted.shape}, expected {expected_shape}")
    if not np.isfinite(reference).all() or not np.isfinite(converted).all():
        raise AssertionError("Embedding output contains NaN or infinity.")

    vector_cosines = np.sum(reference * converted, axis=1)
    minimum_vector_cosine = float(vector_cosines.min())
    if minimum_vector_cosine < 0.999:
        raise AssertionError(
            f"GGUF/reference vector cosine {minimum_vector_cosine:.6f} is below 0.999."
        )

    query_count = len(QUERIES)
    reference_scores = reference[:query_count] @ reference[query_count:].T
    converted_scores = converted[:query_count] @ converted[query_count:].T
    maximum_score_delta = float(np.abs(reference_scores - converted_scores).max())
    if maximum_score_delta > 0.005:
        raise AssertionError(
            f"Maximum retrieval-score delta {maximum_score_delta:.6f} exceeds 0.005."
        )

    reference_rankings = np.argsort(-reference_scores, axis=1)
    converted_rankings = np.argsort(-converted_scores, axis=1)

    # A score can move by at most maximum_score_delta between the two encoders.
    # Therefore, a reference pair separated by more than twice that bound has
    # a mathematically stable order; closer pairs are numerical near-ties and
    # must not make an otherwise equivalent encoder fail on arbitrary tie order.
    stable_pair_mismatches = []
    ambiguous_pair_count = 0
    top1_mismatches = []
    stability_margin = (2.0 * maximum_score_delta) + 1e-8
    for query_index, query in enumerate(QUERIES):
        if reference_rankings[query_index, 0] != converted_rankings[query_index, 0]:
            top1_mismatches.append(query)
        for left in range(len(PASSAGES)):
            for right in range(left + 1, len(PASSAGES)):
                reference_gap = float(
                    reference_scores[query_index, left] - reference_scores[query_index, right]
                )
                converted_gap = float(
                    converted_scores[query_index, left] - converted_scores[query_index, right]
                )
                if abs(reference_gap) <= stability_margin:
                    ambiguous_pair_count += 1
                elif (reference_gap > 0) != (converted_gap > 0):
                    stable_pair_mismatches.append({
                        "query": query,
                        "passage_pair": [left, right],
                        "reference_gap": reference_gap,
                        "converted_gap": converted_gap,
                    })

    if top1_mismatches or stable_pair_mismatches:
        diagnostics = []
        for index, query in enumerate(QUERIES):
            diagnostics.append({
                "query": query,
                "reference_top5": [
                    {"passage_index": int(p), "score": float(reference_scores[index, p])}
                    for p in reference_rankings[index, :5]
                ],
                "gguf_top5": [
                    {"passage_index": int(p), "score": float(converted_scores[index, p])}
                    for p in converted_rankings[index, :5]
                ],
                "top1_match": bool(reference_rankings[index, 0] == converted_rankings[index, 0]),
            })
        raise AssertionError(
            "GGUF changed a top-1 result or reversed a ranking pair whose reference "
            "margin exceeds the proven numerical stability bound. "
            + json.dumps({
                "minimum_vector_cosine": minimum_vector_cosine,
                "maximum_score_delta": maximum_score_delta,
                "stability_margin": stability_margin,
                "top1_mismatches": top1_mismatches,
                "stable_pair_mismatches": stable_pair_mismatches[:20],
                "ambiguous_pair_count": ambiguous_pair_count,
                "ranking_diagnostics": diagnostics,
            }, ensure_ascii=False)
        )

    print(json.dumps({
        "model": "intfloat/multilingual-e5-small",
        "dimensions": 384,
        "queries": len(QUERIES),
        "passages": len(PASSAGES),
        "minimum_reference_vector_cosine": round(minimum_vector_cosine, 7),
        "maximum_retrieval_score_delta": round(maximum_score_delta, 7),
        "stable_pair_order_matches": True,
        "top1_matches": True,
        "ambiguous_near_tie_pairs": ambiguous_pair_count,
        "ranking_stability_margin": round(stability_margin, 7),
        "result": "passed",
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
