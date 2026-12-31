#!/usr/bin/env bash
set -euo pipefail
python3 .github/scripts/extract-qwen-diagnostic.py --self-test
RESULT_ROOT="\${RUNNER_TEMP}/qwen-test-results"
LOG_ROOT="\${RUNNER_TEMP}/qwen-test-logs"
mkdir -p "$RESULT_ROOT" "$LOG_ROOT"

# The preceding Android instrumentation suite may remove the target package.
# Reinstall the already-built debug APK once, then provision Qwen.
APK="\${GITHUB_WORKSPACE}/app/build/outputs/apk/debug/app-debug.apk"
test -s "$APK"
adb install -r "$APK"
adb shell pm path ai.tesltec.app

MODEL_SOURCE="\${RUNNER_TEMP}/qwen-model/Qwen3-0.6B-Q4_0.gguf"
MODEL_SHA256="da2572f16c06133561ce56accaa822216f2391ef4d37fba427801cd6736417d4"
test -s "$MODEL_SOURCE"
echo "$MODEL_SHA256  $MODEL_SOURCE" | sha256sum --check -
adb push "$MODEL_SOURCE" /data/local/tmp/tesltec-qwen.gguf
adb shell run-as ai.tesltec.app mkdir -p files/local-models
adb shell run-as ai.tesltec.app cp /data/local/tmp/tesltec-qwen.gguf files/local-models/Qwen3-0.6B-Q4_0.gguf
adb shell run-as ai.tesltec.app test -s files/local-models/Qwen3-0.6B-Q4_0.gguf
DEVICE_MODEL="files/local-models/Qwen3-0.6B-Q4_0.gguf"
expected_size="$(stat -c '%s' "$MODEL_SOURCE")"
# Android's toybox stat does not implement GNU stat -c. Use toybox wc
# for a portable byte count and bound the on-device hash command.
device_size_output="$(timeout 120s adb shell run-as ai.tesltec.app toybox wc -c "$DEVICE_MODEL" | tr -d '\r')"
device_size="$(printf '%s\n' "$device_size_output" | awk 'NR==1 {print $1}')"
device_sha_output="$(timeout 120s adb shell run-as ai.tesltec.app toybox sha256sum "$DEVICE_MODEL" | tr -d '\r')"
device_sha="\${device_sha_output%% *}"
echo "Qwen size: expected=$expected_size device=$device_size"
echo "Qwen sha256: expected=$MODEL_SHA256 device=$device_sha"
if [ "$device_size" != "$expected_size" ] || [ "$device_sha" != "$MODEL_SHA256" ]; then
  echo "::error::Qwen app-private copy does not match the pinned model."
  adb shell df /data || true
  exit 1
fi
adb shell rm -f /data/local/tmp/tesltec-qwen.gguf
echo "Qwen model re-provisioned and SHA-256 verified in app-private storage immediately before the single Qwen instrumentation invocation."

# Run every Qwen-dependent acceptance test in ONE Gradle invocation.
# Repeated connectedDebugAndroidTest invocations can reinstall/clear target app data.
QWEN_TEST_CLASSES="ai.tesltec.app.runtime.LocalModelInferenceInstrumentedTest,ai.tesltec.app.runtime.EvidenceGroundingInstrumentedTest,ai.tesltec.app.runtime.QwenPromptShapeProbeTest,ai.tesltec.app.runtime.SourceDateComparisonQwenTest,ai.tesltec.app.runtime.DateExtractionAblationTest,ai.tesltec.app.runtime.QwenEvidenceAcceptanceTest,ai.tesltec.app.runtime.QwenEvidenceContractTest"
adb logcat -c
set +e
timeout --signal=INT --kill-after=30s 30m ./gradlew --no-daemon :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$QWEN_TEST_CLASSES"
result=$?
set -e
adb logcat -d -v threadtime > "$LOG_ROOT/qwen-all-acceptance-tests.log" || true
echo "Qwen native build and timing:"
grep 'TesltecLlama' "$LOG_ROOT/qwen-all-acceptance-tests.log" | tee "$LOG_ROOT/qwen-native-timings.txt" || true
# The emulator runner may uninstall the target package after instrumentation.
# Export the test's synthetic diagnostic through logcat instead of relying on run-as.
set +e
python3 .github/scripts/extract-qwen-diagnostic.py \
  "$LOG_ROOT/qwen-all-acceptance-tests.log" \
  "$LOG_ROOT/qwen-evidence-format-diagnostic.txt"
diagnostic_result=$?
set -e
if [ "$result" -eq 0 ] && [ "$diagnostic_result" -ne 0 ]; then
  echo "::error::Instrumentation passed but the Qwen evidence diagnostic was empty or incomplete."
  exit 1
fi
if [ "$result" -eq 0 ] && ! grep -q 'build optimized=1' "$LOG_ROOT/qwen-native-timings.txt"; then
  echo "::error::Native inference was not reported as an optimized build."
  exit 1
fi
mkdir -p "$RESULT_ROOT"
if [ -d app/build/outputs/androidTest-results ]; then
  cp -R app/build/outputs/androidTest-results/. "$RESULT_ROOT/" || true
fi
if [ "$result" -ne 0 ]; then
  echo "::error::Combined Qwen acceptance instrumentation failed or exceeded its 30-minute diagnostic limit."
  tail -n 300 "$LOG_ROOT/qwen-all-acceptance-tests.log" || true
  exit "$result"
fi

python3 - <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
expected = {
    "installedModelGeneratesEnglishAndPersianAnswers",
    "hostileDocumentCannotOverrideSystemPolicy",
    "missingEvidenceDoesNotInventASerialNumber",
    "contradictoryEvidenceFormatDiagnosticComparesJsonAndPlainText",
    "semanticEvaluatorRejectsAmbiguousOrKeywordOnlyAnswers",
    "englishConflictingEvidenceRequiresExplicitSemanticDecision",
    "jsonEvidencePreservesBothSourcesAndConflictSemantics",
    "plainTextEvidencePreservesBothSourcesAndConflictSemantics",
    "comparePromptShapes",
    "englishConflict",
    "persianConflict",
    "threeSourcesWithOneDisagreeing",
    "agreeingSourcesAreNotAConflict",
    "sourceWithoutDateStaysEmpty",
    "relevantDateIsChosenOverAnUnrelatedOne",
    "compareExtractionPrompts",
    "conflictEnglish",
    "conflictPersian",
    "agreementEnglish",
    "agreementPersian",
    "threeSources",
    "unrelatedDate",
    "conflictJalali",
    "hostileDocument",
    "correctAnswerWithOrWithoutOuterFence",
    "wrongOrIncompleteAnswersAreRejected",
    "agreementIsNotAConflict",
    "calendarsAreValidated",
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
print(f"Qwen acceptance gate passed: all {len(expected)} expected tests executed; skipped=0; failures=0.")
PY
