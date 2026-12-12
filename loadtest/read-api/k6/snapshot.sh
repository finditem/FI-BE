#!/usr/bin/env bash
# 장소 지도의 개선 전후 응답을 비교하기 위해 고정 좌표의 totalCount와 장소 ID 순서를 출력한다.
# 사용법: BASE_URL=http://<서버>:8080 ./snapshot.sh > before.txt
set -euo pipefail
: "${BASE_URL:?BASE_URL을 지정해야 합니다}"

for type in CAFE POPUP; do
  for level in 4 6 8; do
    response="$(curl -fsS "$BASE_URL/main/places/search-location?latitude=37.5445&longitude=127.0557&level=$level&type=$type")"
    jq -c --arg type "$type" --argjson level "$level" \
      '{type: $type, level: $level, totalCount: .result.totalCount, placeIds: [.result.places[].placeId]}' <<<"$response"
  done
done
