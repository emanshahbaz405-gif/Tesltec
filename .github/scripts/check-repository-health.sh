#!/usr/bin/env bash
set -euo pipefail

# Fail closed when a change unexpectedly removes tracked repository files.
# Intentional deletions must be reviewed and explicitly approved in a separate,
# documented change to this guard before they are introduced.
: "${HEAD_SHA:=HEAD}"
if [[ -z "${BASE_SHA:-}" || "${BASE_SHA}" =~ ^0+$ ]]; then
  BASE_SHA="$(git rev-parse "${HEAD_SHA}^" 2>/dev/null)" || {
    echo "::error::Cannot determine the comparison base; refusing to skip repository health validation."
    exit 1
  }
fi

git cat-file -e "${BASE_SHA}^{commit}"
git cat-file -e "${HEAD_SHA}^{commit}"

changes="$(git diff --name-status --find-renames "${BASE_SHA}" "${HEAD_SHA}")"
deleted="$(awk -F '\t' '$1 == "D" { count++ } END { print count+0 }' <<< "${changes}")"
added="$(awk -F '\t' '$1 == "A" { count++ } END { print count+0 }' <<< "${changes}")"
modified="$(awk -F '\t' '$1 == "M" || $1 ~ /^R[0-9]+$/ || $1 == "T" { count++ } END { print count+0 }' <<< "${changes}")"

echo "Repository change summary:"
echo "  Added:     ${added}"
echo "  Modified:  ${modified}"
echo "  Deleted:   ${deleted}"

if (( deleted > 0 )); then
  echo "::error::Repository health check blocked ${deleted} file deletion(s). Review the diff; do not remove files as part of an unrelated change."
  awk -F '\t' '$1 == "D" { print "  Deleted: " $2 }' <<< "${changes}"
  exit 1
fi

echo "Repository health check passed: no tracked files were deleted."
