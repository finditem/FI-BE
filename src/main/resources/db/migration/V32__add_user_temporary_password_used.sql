ALTER TABLE `users`
    ADD COLUMN `temporary_password_used` bit(1) NOT NULL DEFAULT b'0';
