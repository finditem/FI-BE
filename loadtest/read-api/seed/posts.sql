-- 게시글 @posts개. id가 클수록 최신 글이다.
INSERT INTO post (
    id, user_id, title, content, address, latitude, longitude, category, item_status, post_type,
    view_cnt, temporary_save, is_deleted, created_at, updated_at, date
)
SELECT
    n,
    1 + n % 1000,
    CONCAT('부하 테스트 게시글 ', n),
    REPEAT('부하 테스트용 본문입니다. ', 10),
    CONCAT('서울 성동구 ', ELT(1 + n % 4, '성수동1가', '성수동2가', '송정동', '화양동')),
    @center_lat + (((n * 7919) % 10007) / 10007 * 2 - 1) * @half_lat,
    @center_lng + (((n * 6007) % 10009) / 10009 * 2 - 1) * @half_lng,
    ELT(1 + n % 7, 'ELECTRONICS', 'WALLET', 'ID_CARD', 'JEWELRY', 'BAG', 'CARD', 'ETC'),
    IF(n % 5 = 0, 'FOUND', 'SEARCHING'),
    IF(n % 2 = 0, 'LOST', 'FOUND'),
    (n * 7919) % 1000,
    0, 0,
    @now - INTERVAL (@posts - n) MINUTE,
    @now - INTERVAL (@posts - n) MINUTE,
    @now - INTERVAL (@posts - n) MINUTE
FROM lt_seq
WHERE n <= @posts;

-- 1%(id가 100의 배수)는 댓글과 즐겨찾기가 각 50개, 나머지는 각 0~5개다.
INSERT INTO comment (post_id, user_id, content, depth, deleted, created_at, updated_at)
SELECT p.id, 1 + (p.id + s.n) % 1000, '부하 테스트 댓글', 0, 0, p.created_at, p.created_at
FROM post p
JOIN lt_seq s ON s.n <= IF(p.id % 100 = 0, 50, p.id % 6);

INSERT INTO post_favorite (post_id, user_id, is_favorite, created_at)
SELECT p.id, 1 + (p.id + s.n) % 1000, 1, p.created_at
FROM post p
JOIN lt_seq s ON s.n <= IF(p.id % 100 = 0, 50, (p.id DIV 6) % 6);

-- 앱은 댓글과 즐겨찾기를 쓸 때 게시글의 카운터를 함께 갱신한다. seed는 직접 넣었으므로 한 번에 채운다.
UPDATE post p
SET p.comment_count = (SELECT COUNT(*) FROM comment c WHERE c.post_id = p.id AND c.deleted = 0),
    p.favorite_count = (SELECT COUNT(*) FROM post_favorite pf WHERE pf.post_id = p.id AND pf.is_favorite = 1);

-- 이미지는 게시글마다 0~3개이며 첫 번째가 썸네일이다.
INSERT INTO post_image (post_id, img_url, thumbnail_url, image_type)
SELECT
    p.id,
    CONCAT('https://loadtest.invalid/post/', p.id, '-', s.n, '.jpg'),
    IF(s.n = 1, CONCAT('https://loadtest.invalid/post/', p.id, '-thumb.jpg'), NULL),
    IF(s.n = 1, 'THUMBNAIL', 'NORMAL')
FROM post p
JOIN lt_seq s ON s.n <= p.id % 4;

DROP TABLE lt_seq;

ANALYZE TABLE users, place, place_operation_period, place_business_hour,
    post, comment, post_favorite, post_image;

SELECT
    (SELECT COUNT(*) FROM users) AS users,
    (SELECT COUNT(*) FROM place) AS places,
    (SELECT COUNT(*) FROM post) AS posts,
    (SELECT COUNT(*) FROM comment) AS comments,
    (SELECT COUNT(*) FROM post_favorite) AS favorites,
    (SELECT COUNT(*) FROM post_image) AS images;
