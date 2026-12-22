#!/usr/bin/env bash
# Excel、单品及 PDF 画册录入集成回归。只在成功取得本机测试端口后运行，默认在内存构造样本。RSDP_ENTRY_SAMPLES 可指定只读报价册目录。
set -euo pipefail
cd "$(dirname "$0")/.."

# CI 复用已编译的后端测试镜像，与临时数据库共享网络命名空间，不暴露宿主端口。
ports=()
if [[ -z "${RSDP_ENTRY_TEST_IMAGE:-}" ]]; then
  ports=(-p 127.0.0.1:55489:55489)
fi
container=$(docker run --rm -d "${ports[@]}" -e POSTGRES_USER=rsdp -e POSTGRES_PASSWORD=rsdp \
  -e POSTGRES_DB=entry_test pgvector/pgvector:pg16 postgres -p 55489)
runner=""
cleanup() {
  if [[ -n "$runner" ]]; then docker rm -f "$runner" >/dev/null || true; fi
  docker stop "$container" >/dev/null || true
}
trap cleanup EXIT

for attempt in {1..30}; do
  if docker exec "$container" pg_isready -h 127.0.0.1 -p 55489 -U rsdp -d entry_test >/dev/null; then
    break
  fi
  if [[ "$attempt" == 30 ]]; then echo "隔离测试库启动超时" >&2; exit 1; fi
  sleep 1
done
cat database/schema/*.sql | docker exec -i -e PGPASSWORD=rsdp "$container" psql -h 127.0.0.1 -p 55489 -U rsdp -d entry_test -v ON_ERROR_STOP=1 -q

if [[ -n "${RSDP_ENTRY_TEST_IMAGE:-}" ]]; then
  suites=(entry.EntryExcelIT entry.SingleEntryIT entry.PdfEntryIT
          product.OfficeCatalogPolicyPostgresTest product.ProductRestorePostgresTest)
  cases=$(IFS=,; echo "${suites[*]#*.}")
  runner=$(docker create --network "container:$container" \
    -e RSDP_TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:55489/entry_test \
    -e RSDP_TEST_POSTGRES_USER=rsdp -e RSDP_TEST_POSTGRES_PASSWORD=rsdp "$RSDP_ENTRY_TEST_IMAGE" \
    mvn -B -o -Dentry.isolated=true "-Dtest=$cases" test)
  status=0
  docker start -a "$runner" || status=$?
  reports="test-results/entry/${BUILD_NUMBER:-local}"
  mkdir -p "$reports"
  for suite in "${suites[@]}"; do
    file="TEST-com.rsdp.service.$suite.xml"
    docker cp "$runner:/build/target/surefire-reports/$file" "$reports/$file"
    if ! grep -Eq '<testsuite .*tests="[1-9][0-9]*"' "$reports/$file" || ! grep -Eq '<testsuite .*skipped="0"' "$reports/$file"; then
      echo "录入集成测试未执行完整: $suite" >&2
      exit 1
    fi
  done
  exit "$status"
fi

cd server
sample_args=()
if [[ -n "${RSDP_ENTRY_PAIR_XLS:-}" && -n "${RSDP_ENTRY_PAIR_PDF:-}" ]]; then
  sample_args+=("-Dentry.pair.xls=$RSDP_ENTRY_PAIR_XLS" "-Dentry.pair.pdf=$RSDP_ENTRY_PAIR_PDF")
fi
if [[ -n "${RSDP_ENTRY_SAMPLES:-}" ]]; then
  sample_args+=("-Dentry.samples=$RSDP_ENTRY_SAMPLES")
fi
if [[ -n "${RSDP_ENTRY_PDF:-}" ]]; then
  sample_args+=("-Dentry.pdf=$RSDP_ENTRY_PDF")
fi
cases=ProductEntryLedgerTest,EntryFactoryMatcherTest,ProductEntryTaskControllerTest,EntryExcelIT,SingleEntryIT,PdfEntryIT
if [[ "${RSDP_ENTRY_FULL:-}" == 1 ]]; then
  export RSDP_TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:55489/entry_test
  export RSDP_TEST_POSTGRES_USER=rsdp RSDP_TEST_POSTGRES_PASSWORD=rsdp
  cases='*Test,Test*,*Tests,*TestCase,EntryExcelIT,SingleEntryIT,PdfEntryIT'
fi
mvn -Dentry.isolated=true "${sample_args[@]}" "-Dtest=$cases" test
