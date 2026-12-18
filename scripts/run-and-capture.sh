#!/usr/bin/env bash
# 개선 전(NAIVE) → 개선 후(SAFE) 순서로 실행하고, 콘솔 로그 원문을 docs/evidence/ 에 저장한다.
set -uo pipefail
cd "$(dirname "$0")/.."
mkdir -p docs/evidence

{
  echo "# env"
  echo "date=$(date -Is)"
  java -version 2>&1
  uname -a
  (nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null) | sed 's/^/cores=/'
} > docs/evidence/env.txt

echo "== 1/2 baselineTest (개선 전, 깨지는 것이 정상) =="
./gradlew baselineTest --rerun-tasks 2>&1 | tee docs/evidence/baseline-run.log

echo "== 2/2 test (개선 후) =="
./gradlew test --rerun-tasks 2>&1 | tee docs/evidence/test-run.log
status=${PIPESTATUS[0]}

echo
echo "HTML 리포트: build/reports/tests/test/index.html (캡처용)"
exit "$status"
