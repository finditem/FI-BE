-- CAFE와 POPUP을 각각 @places개 만든다. 좌표는 번호로 정해 level 8 범위에 고르게 흩는다.
INSERT INTO place (
    id, name, address, latitude, longitude, station, station_distance_meters, type, thumbnail_url,
    entity_status, created_at, updated_at
)
SELECT
    t.offset_id + s.n,
    CONCAT('lt-', t.type, '-', s.n),
    CONCAT('서울 성동구 성수동 ', s.n),
    @center_lat + (((s.n * 7919 + t.shift) % 10007) / 10007 * 2 - 1) * @half_lat,
    @center_lng + (((s.n * 6007 + t.shift) % 10009) / 10009 * 2 - 1) * @half_lng,
    '성수역', 100 + s.n % 900, t.type, 'https://loadtest.invalid/place.jpg',
    'ACTIVE', @now, @now
FROM lt_seq s
CROSS JOIN (
    SELECT 'CAFE' AS type, 0 AS offset_id, 0 AS shift
    UNION ALL
    SELECT 'POPUP', @places, 5003
) t
WHERE s.n <= @places;

-- POPUP의 절반(홀수 id)은 종료 상태, 나머지는 운영 중이다.
INSERT INTO place_operation_period (
    place_id, start_date, end_date, closing_at, entity_status, created_at, updated_at
)
SELECT
    id,
    CURDATE() - INTERVAL 90 DAY,
    IF(id % 2 = 1, CURDATE() - INTERVAL 10 DAY, CURDATE() + INTERVAL 90 DAY),
    IF(id % 2 = 1, @now - INTERVAL 10 DAY, @now + INTERVAL 90 DAY),
    'ACTIVE', @now, @now
FROM place
WHERE type = 'POPUP';

-- 오늘과 어제의 영업시간이 없는 장소는 조회 결과에서 빠지므로 7일치를 모두 넣는다.
INSERT INTO place_business_hour (
    place_id, day_of_week, is_closed, type, start_time, end_time, entity_status, created_at, updated_at
)
SELECT p.id, d.day_of_week, 0, 'BUSINESS', '10:00:00', '22:00:00', 'ACTIVE', @now, @now
FROM place p
CROSS JOIN (
    SELECT 'MONDAY' AS day_of_week
    UNION ALL SELECT 'TUESDAY'
    UNION ALL SELECT 'WEDNESDAY'
    UNION ALL SELECT 'THURSDAY'
    UNION ALL SELECT 'FRIDAY'
    UNION ALL SELECT 'SATURDAY'
    UNION ALL SELECT 'SUNDAY'
) d;
