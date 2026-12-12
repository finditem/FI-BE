ALTER TABLE `post`
    DROP INDEX `idx_post_visibility_location`,
    DROP INDEX `idx_post_visibility_type_location`,
    ADD INDEX `idx_post_visibility_location` (`is_deleted`, `latitude`, `longitude`),
    ADD INDEX `idx_post_visibility_type_location` (`is_deleted`, `post_type`, `latitude`, `longitude`),
    DROP COLUMN `temporary_save`;
