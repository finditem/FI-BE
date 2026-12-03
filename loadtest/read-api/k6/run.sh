#!/usr/bin/env bash
# 사용법: BASE_URL=http://<서버>:8080 SIZE=<S|M|L> IMAGE_TAG=<SHA> ./run.sh <place-map|post-list|mixed> <smoke|compare|limit>
# 선택 환경 변수: LEVEL, TYPE (place-map), SORT (post-list), POST_RATE (mixed), LOGIN=1과 VU_PASSWORD
set -euo pipefail

cd "$(dirname "$0")"

target="${1:-}"
mode="${2:-}"
if [[ ! "$target" =~ ^(place-map|post-list|mixed)$ || ! "$mode" =~ ^(smoke|compare|limit)$ ]]; then
  echo "사용법: $0 <place-map|post-list|mixed> <smoke|compare|limit>" >&2
  exit 1
fi
: "${BASE_URL:?BASE_URL을 지정해야 합니다}"
: "${SIZE:?SIZE를 지정해야 합니다}"
: "${IMAGE_TAG:?IMAGE_TAG를 지정해야 합니다}"

out="../results/$(date +%Y%m%d-%H%M%S)-$target-$mode"
mkdir -p "$out"
cat > "$out/meta.txt" <<META
target=$target mode=$mode size=$SIZE image=$IMAGE_TAG
level=${LEVEL:-6} type=${TYPE:-CAFE} sort=${SORT:-LATEST} post_rate=${POST_RATE:-5} login=${LOGIN:-0}
META

# k6는 임계값을 넘으면 99로 끝난다. 그 밖의 실패는 즉시 중단한다.
measure() {
  local name="$1" status=0
  shift
  env "$@" k6 run --summary-export "$out/$name.json" "$target.js" | tee "$out/$name.log" || status=$?
  if [[ $status -ne 0 && $status -ne 99 ]]; then
    echo "k6 실행 실패 (exit $status)" >&2
    exit "$status"
  fi
  return "$status"
}

warmup() {
  echo "== 워밍업 =="
  k6 run --quiet --no-thresholds -e RATE=1 -e DURATION=1m "$target.js"
}

case "$mode" in
  smoke)
    measure smoke SMOKE=1
    ;;
  compare)
    warmup
    for i in 1 2 3; do
      measure "run-$i" RATE=5 DURATION=3m || echo "run-$i: SLO 위반"
    done
    ;;
  limit)
    warmup
    for rate in 1 2 5 10 20 40; do
      if ! measure "rps-$rate" RATE="$rate" DURATION=3m; then
        echo "SLO를 처음 넘은 RPS: $rate"
        break
      fi
    done
    ;;
esac

echo "결과: loadtest/read-api/${out#../}"
