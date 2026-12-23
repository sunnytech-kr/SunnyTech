#!/usr/bin/env bash
# Run in a disposable copy. Never switch the user's branch or replace a running API jar.
set -euo pipefail
cd "$(dirname "$0")/../.."
mode=${1:-abc}
case "$mode" in
  abc|conditional|queue) ;;
  *) echo "Usage: $0 [abc|conditional|queue]" >&2; exit 2 ;;
esac
docker --context default info >/dev/null
base=f4b535b
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 -m venv "$tmp/venv"
py="$tmp/venv/bin/python"
"$py" -m pip install -q -r infra/perf/requirements.txt >&2
git archive "$base" backend infra/perf | tar -x -C "$tmp"
cp infra/perf/{concurrent.js,trade_contention.py} "$tmp/infra/perf/"
variants=(before after conditional)
if [[ $mode == queue ]]; then variants=(after queue); fi
for variant in "${variants[@]}"; do
  if [[ $mode == conditional && $variant == before ]]; then continue; fi
  if [[ $variant == after ]]; then
    for file in backend/api/src/main/{java/com/sunnytech/api/trade/{service/TradeService,repository/TradeMapper}.java,resources/mapper/TradeMapper.xml}; do
      cp "$file" "$tmp/$file"
    done
    if [[ $mode == conditional ]]; then continue; fi
  elif [[ $variant == queue ]]; then
    patch -s -f -d "$tmp" -p1 < infra/perf/trade-queue.patch
  elif [[ $variant == conditional ]]; then
    patch -s -f -d "$tmp" -p1 < infra/perf/trade-conditional.patch
  fi
  (cd "$tmp/backend" && sh gradlew :api:bootJar) >&2
  cp "$tmp/backend/api/build/libs/api.jar" "$tmp/$variant.jar"
done
cd "$tmp"
for round in 1 2 3; do
  case "$round" in
    1) order=(before after conditional) ;;
    2) order=(after conditional before) ;;
    3) order=(conditional before after) ;;
  esac
  if [[ $mode == conditional ]]; then order=(conditional); fi
  if [[ $mode == queue ]]; then
    order=(after queue)
    if [[ $round == 2 ]]; then order=(queue after); fi
  fi
  for variant in "${order[@]}"; do
    cp "$variant.jar" backend/api/build/libs/api.jar
    echo "Round $round: $variant" >&2
    PERF_VARIANT="$variant" "$py" infra/perf/trade_contention.py |
      "$py" -uc 'import json,sys
for line in sys.stdin:
    print(json.dumps(dict(json.loads(line), variant=sys.argv[1], round=int(sys.argv[2]))))' "$variant" "$round"
  done
done
