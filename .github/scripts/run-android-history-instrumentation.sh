#!/usr/bin/env bash
set -euo pipefail

E5_MODEL="${RUNNER_TEMP}/e5-model/multilingual-e5-small-q8_0.gguf"
test -s "$E5_MODEL"
echo "4b6d9c87ad05f4a73763f5c18bab74ea2e51573737675ccb58e607f55281de3d  $E5_MODEL" | sha256sum --check -

./gradlew --no-daemon :app:installDebug
adb push "$E5_MODEL" /data/local/tmp/tesltec-e5.gguf
adb shell run-as ai.tesltec.app mkdir -p files/embedding-models
adb shell run-as ai.tesltec.app cp /data/local/tmp/tesltec-e5.gguf files/embedding-models/multilingual-e5-small-q8_0.gguf

set +e
./gradlew --no-daemon :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=ai.tesltec.app.chat.ConversationStoreSecurityInstrumentedTest,ai.tesltec.app.agents.AssistantRunStoreInstrumentedTest,ai.tesltec.app.tools.ToolAuditStoreInstrumentedTest,ai.tesltec.app.memory.EncryptedProjectMemoryStoreInstrumentedTest,ai.tesltec.app.documents.ProjectDocumentStoreInstrumentedTest,ai.tesltec.app.documents.PdfDocumentImporterInstrumentedTest,ai.tesltec.app.documents.DocxDocumentImporterInstrumentedTest,ai.tesltec.app.documents.XlsxDocumentImporterInstrumentedTest,ai.tesltec.app.runtime.E5EmbeddingInstrumentedTest,ai.tesltec.app.knowledge.ProjectKnowledgeContextBuilderInstrumentedTest,ai.tesltec.app.runtime.EvidenceAnswerEvaluatorTest"
gradle_rc=$?
set -e

RESULT_ROOT="${RUNNER_TEMP}/evaluator-results"
mkdir -p "$RESULT_ROOT"
if [ -d app/build/outputs/androidTest-results ]; then
  cp -R app/build/outputs/androidTest-results/. "$RESULT_ROOT/" || true
fi

set +e
python3 - "$RESULT_ROOT" <<'PY'
import glob
import os
import sys
import xml.etree.ElementTree as ET

root_dir = sys.argv[1]
cases = []
for path in glob.glob(os.path.join(root_dir, "**", "*.xml"), recursive=True):
    try:
        report = ET.parse(path).getroot()
    except ET.ParseError:
        continue
    for case in report.iter("testcase"):
        if case.attrib.get("classname", "").endswith(".EvidenceAnswerEvaluatorTest"):
            cases.append(case)

bad = [
    case.attrib.get("name", "<unnamed>")
    for case in cases
    if any(case.find(tag) is not None for tag in ("failure", "error", "skipped"))
]
expected = 18
print(
    "EvidenceAnswerEvaluatorTest: ran=%d expected=%d passed=%d failed_or_skipped=%s"
    % (len(cases), expected, len(cases) - len(bad), bad)
)
sys.exit(0 if len(cases) == expected and not bad else 1)
PY
evaluator_rc=$?
set -e

cat > "$RESULT_ROOT/summary.txt" <<EOF
Gradle instrumentation exit code: $gradle_rc
Deterministic evaluator audit exit code: $evaluator_rc
EOF
cat "$RESULT_ROOT/summary.txt"
cat "$RESULT_ROOT/summary.txt" >> "$GITHUB_STEP_SUMMARY"

if [ "$gradle_rc" -ne 0 ] || [ "$evaluator_rc" -ne 0 ]; then
  echo "::error::Android instrumentation or deterministic evaluator tests failed."
  exit 1
fi

bash .github/scripts/run-qwen-instrumentation.sh
