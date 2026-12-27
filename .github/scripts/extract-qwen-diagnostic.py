#!/usr/bin/env python3
"""Extract and validate the two-case Qwen diagnostic from Android threadtime logcat."""
import argparse
import re
import sys
from pathlib import Path

TAG = "TesltecEvidenceDiag"
THREADTIME = re.compile(
    r"^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+I\s+TesltecEvidenceDiag:\s?(.*)$"
)
EXPECTED_FORMATS = ("JSON", "PLAIN_TEXT")


def extract(log_text: str):
    payloads = []
    for line in log_text.splitlines():
        match = THREADTIME.match(line)
        if match:
            payloads.append(match.group(1))
    report = "\n".join(payloads).strip() + ("\n" if payloads else "")
    errors = []
    if not payloads:
        return report, ["no TesltecEvidenceDiag lines found in threadtime logcat"]
    if payloads[0].strip() != "TESLTEC EVIDENCE FORMAT DIAGNOSTIC":
        errors.append("diagnostic header is missing or is not the first emitted line")
    case_positions = [i for i, line in enumerate(payloads) if line.startswith("===== CASE ")]
    if len(case_positions) != 2:
        errors.append(f"expected exactly 2 diagnostic cases, found {len(case_positions)}")
    cases = []
    for idx, start in enumerate(case_positions):
        end = case_positions[idx + 1] if idx + 1 < len(case_positions) else len(payloads)
        cases.append(payloads[start:end])
    formats = []
    for case_number, case in enumerate(cases, 1):
        marker = case[0]
        fmt = next((name for name in EXPECTED_FORMATS if marker.endswith(": " + name + " =====")), None)
        if fmt is None:
            errors.append(f"case {case_number} has an unexpected format marker: {marker}")
        else:
            formats.append(fmt)
        joined = "\n".join(case)
        for field in ("native_prompt_tokens=", "has_source_a=true", "has_source_b=true",
                      "has_date_a=true", "has_date_b=true", "----- EXACT PROMPT BEGIN -----",
                      "----- EXACT PROMPT END -----", "----- MODEL ANSWER BEGIN -----",
                      "----- MODEL ANSWER END -----"):
            if field not in joined:
                errors.append(f"case {case_number} is incomplete: missing {field}")
        answer = ""
        if "----- MODEL ANSWER BEGIN -----" in case:
            a = case.index("----- MODEL ANSWER BEGIN -----") + 1
            b = case.index("----- MODEL ANSWER END -----") if "----- MODEL ANSWER END -----" in case else len(case)
            answer = "\n".join(case[a:b]).strip()
        if not answer or answer == "[generation not completed]":
            errors.append(f"case {case_number} has no completed model answer")
    if tuple(formats) != EXPECTED_FORMATS:
        errors.append(f"expected case order {EXPECTED_FORMATS}, found {tuple(formats)}")
    if not any(line.startswith("answers_equal=") for line in payloads):
        errors.append("diagnostic summary answers_equal= is missing")
    return report, errors


def self_test() -> int:
    valid_payload = [
        "TESLTEC EVIDENCE FORMAT DIAGNOSTIC", "model=Qwen3-0.6B-Q4_0", "input_budget=1504",
        "===== CASE 1: JSON =====", "native_prompt_tokens=342", "has_source_a=true", "has_source_b=true",
        "has_date_a=true", "has_date_b=true", "----- EXACT PROMPT BEGIN -----", "prompt A",
        "----- EXACT PROMPT END -----", "----- MODEL ANSWER BEGIN -----",
        "source-a 2024-01-15; source-b 2024-03-20; conflict", "----- MODEL ANSWER END -----",
        "===== CASE 2: PLAIN_TEXT =====", "native_prompt_tokens=348", "has_source_a=true",
        "has_source_b=true", "has_date_a=true", "has_date_b=true", "----- EXACT PROMPT BEGIN -----",
        "prompt B", "----- EXACT PROMPT END -----", "----- MODEL ANSWER BEGIN -----",
        "source-a 2024-01-15; source-b 2024-03-20; conflict", "----- MODEL ANSWER END -----",
        "answers_equal=true"
    ]

    def wrap(lines):
        return "\n".join(
            f"12-27 20:02:57.792  5357  5370 I {TAG}: {line}" for line in lines
        )

    _, errors = extract(wrap(valid_payload))
    if errors:
        print("SELF-TEST valid fixture failed:", *errors, sep="\n- ", file=sys.stderr)
        return 1
    invalid_fixtures = {
        "empty log": "",
        "missing second case": wrap(valid_payload[:15] + valid_payload[-1:]),
        "incomplete answer": wrap([
            line for line in valid_payload
            if line != "source-a 2024-01-15; source-b 2024-03-20; conflict"
        ]),
        "missing evidence marker": wrap([
            line.replace("has_source_b=true", "has_source_b=false") for line in valid_payload
        ]),
    }
    for name, fixture in invalid_fixtures.items():
        _, errors = extract(fixture)
        if not errors:
            print(f"SELF-TEST invalid fixture was incorrectly accepted: {name}", file=sys.stderr)
            return 1
    print("Qwen diagnostic extractor self-test passed (valid threadtime fixture accepted; empty/incomplete fixtures rejected).")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("log", nargs="?")
    parser.add_argument("output", nargs="?")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if not args.log or not args.output:
        parser.error("log and output paths are required unless --self-test is used")
    source = Path(args.log)
    target = Path(args.output)
    report, errors = extract(
        source.read_text(encoding="utf-8", errors="replace") if source.exists() else ""
    )
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(report, encoding="utf-8")
    if errors:
        print("Qwen diagnostic export rejected:", *errors, sep="\n- ", file=sys.stderr)
        return 1
    print(f"Validated Qwen diagnostic: {len(report.splitlines())} lines, JSON and PLAIN_TEXT cases complete.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
