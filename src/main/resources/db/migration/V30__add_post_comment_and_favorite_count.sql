ALTER TABLE `post`
    ADD COLUMN `comment_count` bigint NOT NULL DEFAULT 0,
    ADD COLUMN `favorite_count` bigint NOT NULL DEFAULT 0;

UPDATE `post` p
SET p.`comment_count` = (
        SELECT COUNT(*)
        FROM `comment` c
        WHERE c.`post_id` = p.`id`
          AND c.`deleted` = false
    ),
    p.`favorite_count` = (
        SELECT COUNT(*)
        FROM `post_favorite` pf
        WHERE pf.`post_id` = p.`id`
          AND pf.`is_favorite` = true
    );
