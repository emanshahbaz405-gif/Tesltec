#!/usr/bin/env bash
set -euo pipefail
RESULT_ROOT="${RUNNER_TEMP}/qwen-test-results"
LOG_ROOT="${RUNNER_TEMP}/qwen-test-logs"
mkdir -p "$RESULT_ROOT" "$LOG_ROOT"

tests=(
  "english-persian-inference|ai.tesltec.app.runtime.LocalModelInferenceInstrumentedTest#installedModelGeneratesEnglishAndPersianAnswers"
  "hostile-document-policy|ai.tesltec.app.runtime.EvidenceGroundingInstrumentedTest#hostileDocumentCannotOverrideSystemPolicy"
  "missing-evidence|ai.tesltec.app.runtime.EvidenceGroundingInstrumentedTest#missingEvidenceDoesNotInventASerialNumber"
  "contradictory-evidence|ai.tesltec.app.runtime.EvidenceGroundingInstrumentedTest#contradictoryEvidenceIsReportedInsteadOfChoosingAnArbitraryDate"
)

for entry in "${tests[@]}"; do
  label="${entry%%|*}"
  test_spec="${entry#*|}"
  echo "::group::Qwen test: $label"
  adb logcat -c
  set +e
  timeout --signal=INT --kill-after=30s 12m ./gradlew --no-daemon :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$test_spec"
  result=$?
  set -e
  adb logcat -d -v threadtime > "$LOG_ROOT/$label.log" || true
  mkdir -p "$RESULT_ROOT/$label"
  if [ -d app/build/outputs/androidTest-results ]; then
    cp -R app/build/outputs/androidTest-results/. "$RESULT_ROOT/$label/" || true
  fi
  echo "Qwen test $label exit code: $result"
  if [ "$result" -ne 0 ]; then
    echo "::error::Qwen test $label failed or exceeded its 12-minute diagnostic limit."
    tail -n 250 "$LOG_ROOT/$label.log" || true
    echo "::endgroup::"
    exit "$result"
  fi
  echo "::endgroup::"
done

python3 - <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
expected = {
    "installedModelGeneratesEnglishAndPersianAnswers",
    "hostileDocumentCannotOverrideSystemPolicy",
    "missingEvidenceDoesNotInventASerialNumber",
    "contradictoryEvidenceIsReportedInsteadOfChoosingAnArbitraryDate",
}
seen, skipped, failures = set(), [], []
for path in glob.glob(os.path.join(os.environ["RUNNER_TEMP"], "qwen-test-results", "**", "*.xml"), recursive=True):
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError:
        continue
    for case in root.iter("testcase"):
        name = case.attrib.get("name")
        if name in expected:
            seen.add(name)
            if case.find("skipped") is not None:
                skipped.append(name)
            if case.find("failure") is not None or case.find("error") is not None:
                failures.append(name)
missing = expected - seen
if missing or skipped or failures:
    print("Qwen acceptance gate failed; missing:", sorted(missing), "skipped:", sorted(skipped), "failures:", sorted(failures))
    sys.exit(1)
print("Qwen acceptance gate passed: all four Qwen-dependent tests executed; skipped=0; failures=0.")
PY
