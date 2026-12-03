# 조회 API 부하 테스트

장소 지도 조회(`GET /main/places/search-location`)와 게시글 목록 조회(`GET /posts/search`)를 측정합니다.

## 통과 기준

| 항목 | 기준 |
| --- | --- |
| 조회 지연 | p95 500ms 미만, p99 1s 미만 |
| 실패율 | 0.5% 미만 |
| 응답 검증(`checks`) | 99.5% 초과. 상태 코드가 200이고 결과가 있어야 합니다. |
| `dropped_iterations` | 0. 넘으면 k6가 목표 RPS를 만들지 못한 결과입니다. |

서비스의 가용성 SLO는 5xx가 아닌 응답 99.5% 이상(30일)입니다. 부하 테스트에서는 4xx도 실패로 셉니다. 쓰기 지연 SLO(95%가 500ms 이내)는 이 테스트에서 검증하지 않습니다.

## 데이터 규모

| 대상 | S | M | L |
| --- | --- | --- | --- |
| 장소 (`CAFE`, `POPUP` 각각) | 300 | 3,000 | 10,000 |
| 게시글 | 10,000 | 30,000 | 100,000 |
| 사용자 | 1,000 | 1,000 | 1,000 |

- 장소는 성수 중심의 지도 level 8 범위에 흩어집니다. `POPUP`의 절반은 종료 상태입니다.
- 게시글의 1%는 댓글과 즐겨찾기가 각 50개, 나머지는 각 0~5개입니다. 이미지는 0~3개입니다.
- 값은 번호로 정하므로 같은 규모는 날짜를 빼고 같은 데이터가 됩니다.

## 준비

- 노트북에 `k6`, `mysql` 클라이언트, `jq`, `htpasswd`가 필요합니다.
- [부하 테스트 환경](https://github.com/finditem/FI-INFRA/blob/main/docs/operations/loadtest.md)으로 서버를 만들고 앱을 실행합니다. 앱이 시작할 때 Flyway가 테이블을 만듭니다.

## 데이터 넣기

1. FI-INFRA의 `terraform/loadtest`에서 RDS로 포트 포워딩을 엽니다.

    ```bash
    aws ssm start-session --profile fmi \
      --target $(terraform output -raw app_instance_id) \
      --document-name AWS-StartPortForwardingSessionToRemoteHost \
      --parameters host=$(terraform output -raw rds_endpoint),portNumber=3306,localPortNumber=13306
    ```

2. 다른 터미널에서 seed를 실행합니다. 대상 DB의 데이터를 모두 지우고 다시 만듭니다.

    ```bash
    DB_PASSWORD='<TF_VAR_db_password 값>' VU_PASSWORD='<VU 계정 비밀번호>' loadtest/read-api/seed/seed.sh S
    ```

## 실행

`loadtest/read-api/k6`에서 실행합니다.

```bash
export BASE_URL='<terraform output loadtest_url 값>' SIZE=S IMAGE_TAG='<커밋 SHA>'
./run.sh place-map smoke
```

| mode | 부하 | 용도 |
| --- | --- | --- |
| `smoke` | 1 VU, 1분 | 스크립트와 데이터 확인 |
| `compare` | 워밍업 1분, 5 RPS로 3분씩 3회 | 규모별 비교와 개선 전후 비교. 3회의 중앙값을 씁니다. |
| `limit` | 워밍업 1분, 1, 2, 5, 10, 20, 40 RPS로 3분씩 | SLO를 처음 넘는 RPS. 넘으면 중단합니다. |

| 대상 | mode | 조건 | 지정 방법 |
| --- | --- | --- | --- |
| `place-map` | `compare` | 규모 S, M, L의 `CAFE`, `POPUP`, level 6 | `TYPE=POPUP ./run.sh place-map compare` |
| `place-map` | `limit` | M, `CAFE`, level 6 | `./run.sh place-map limit` |
| `post-list` | `compare` | M, 정렬 3종의 비로그인 첫 페이지 | `SORT=MOST_VIEWED ./run.sh post-list compare` |
| `post-list` | `limit` | M, `LATEST` | `./run.sh post-list limit` |
| `mixed` | `compare`, `limit` | 지도 조회가 게시글 목록 조회에 주는 영향. 게시글 목록은 `POST_RATE`(기본 5 RPS)로 고정하고, mode의 RPS는 지도 조회에 적용 | `SIZE=S LEVEL=8 ./run.sh mixed limit` |
| `post-list` | `smoke` | 로그인 동작 확인 | `LOGIN=1 VU_PASSWORD='<값>' ./run.sh post-list smoke` |

`mixed`의 게시글 목록 지연은 같은 규모와 정렬의 `post-list compare` 결과와 비교합니다.

장소 지도의 level 6 결과로 후보 수의 영향을 판단하기 어려우면 `LEVEL=4`, `LEVEL=8`을 추가합니다.

장소 지도를 개선하기 전과 후에 `./snapshot.sh`의 출력을 저장해 `diff`로 비교합니다. 같은 seed 데이터에서 실행합니다.

## 기록

결과는 `results/`에 저장하며 커밋하지 않습니다. 요약은 PR이나 Issue에 다음 표로 기록합니다.

| 대상 | 조건 | 규모 | 이미지 SHA | p95 | p99 | 실패율 | SLO를 처음 넘은 RPS | 앱 CPU | RDS CPU | CPU 크레딧 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |

- 앱 지표는 `/actuator/prometheus`, DB 지표는 RDS 콘솔에서 확인합니다.
- `t3.medium`과 `db.t4g.micro`는 버스트 사양입니다. 실행 전후의 CPU 크레딧을 함께 기록합니다.
- SQL 실행 횟수와 `EXPLAIN ANALYZE`는 로컬 MySQL에 같은 seed를 넣어 확인합니다.

테스트가 끝나면 서버를 삭제합니다.
