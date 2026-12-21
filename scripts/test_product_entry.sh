#!/usr/bin/env bash
# Excel、单品及 PDF 画册录入集成回归。只在成功取得本机测试端口后运行，默认在内存构造样本。RSDP_ENTRY_SAMPLES 可指定只读报价册目录。
set -euo pipefail
cd "$(dirname "$0")/.."

container=$(docker run --rm -d -p 127.0.0.1:55489:5432 \
  -e POSTGRES_USER=rsdp -e POSTGRES_PASSWORD=rsdp -e POSTGRES_DB=entry_test pgvector/pgvector:pg16)
trap 'docker stop "$container" >/dev/null' EXIT

for attempt in {1..30}; do
  if docker exec "$container" pg_isready -h 127.0.0.1 -U rsdp -d entry_test >/dev/null; then
    break
  fi
  sleep 1
done
cat database/schema/*.sql | docker exec -i -e PGPASSWORD=rsdp "$container" psql -h 127.0.0.1 -U rsdp -d entry_test -v ON_ERROR_STOP=1 -q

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
