#!/usr/bin/env bash
# 从任意目录运行，使用工程自己的 Gradle Wrapper。日志和报告均在 build 下生成。
set -eu
cd "$(dirname "$0")/.."
mkdir -p build
code=0
./gradlew --console=plain test "$@" >build/test.log 2>&1 || code=$?
grep -E "FAILED|error:|错误|BUILD" build/test.log || true
if [ "$code" -ne 0 ]; then
    tail -40 build/test.log
    exit "$code"
fi
python - <<'PY'
import glob
import xml.etree.ElementTree as ET
reports = [ET.parse(p).getroot() for p in glob.glob("build/test-results/test/*.xml")]
if not reports:
    raise SystemExit("没有找到测试报告")
for key in ("tests", "failures", "errors", "skipped"):
    print(key, sum(int(r.get(key, "0")) for r in reports))
PY
