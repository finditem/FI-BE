SET FOREIGN_KEY_CHECKS = 0;

TRUNCATE TABLE comment;
TRUNCATE TABLE post_favorite;
TRUNCATE TABLE post_image;
TRUNCATE TABLE post;
TRUNCATE TABLE place_business_hour;
TRUNCATE TABLE place_operation_period;
TRUNCATE TABLE place_favorite;
TRUNCATE TABLE place;
TRUNCATE TABLE users;

SET FOREIGN_KEY_CHECKS = 1;

-- 이후 파일이 사용하는 번호 테이블. 1부터 100000까지 만든다.
DROP TABLE IF EXISTS lt_seq;
CREATE TABLE lt_seq (n INT NOT NULL PRIMARY KEY);
SET SESSION cte_max_recursion_depth = 100000;
INSERT INTO lt_seq (n)
WITH RECURSIVE seq (n) AS (
    SELECT 1
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < 100000
)
SELECT n FROM seq;

-- 성수 중심 좌표와 지도 level 8 범위(가로 6km, 세로 6.2km)의 절반 크기(도)
SET @center_lat = 37.5445, @center_lng = 127.0557;
SET @half_lat = 0.02785, @half_lng = 0.03399;
SET @now = NOW(6);
