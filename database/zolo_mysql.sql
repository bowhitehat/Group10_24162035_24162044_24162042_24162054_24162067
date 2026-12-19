-- Zolo - shared MySQL schema for the whole team (TV1-TV5)
-- TV1: authentication, users, friends, devices and privacy.
-- TV2: conversations, messages and realtime persistence.
-- TV3: UniSpace, channels, roles and memberships.
-- TV4: polls, tasks and events.
-- TV5: attachments, calls and call participants.
-- Requires: MySQL 8.0.16+ (CHECK constraints are enforced from this version).

SET NAMES utf8mb4;
SET time_zone = '+07:00';

CREATE DATABASE IF NOT EXISTS `zolo`
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

USE `zolo`;

-- ---------------------------------------------------------------------------
-- Users and profiles
-- Store only a strong password hash (bcrypt/Argon2), never a plain password.
-- phone_e164 examples: +84912345678, +12025550123.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `users` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `username` VARCHAR(40) NOT NULL,
    `email` VARCHAR(254) NULL,
    `phone_e164` VARCHAR(20) NULL,
    `password_hash` VARCHAR(255) NOT NULL,
    `display_name` VARCHAR(100) NOT NULL,
    `avatar_url` VARCHAR(500) NULL,
    `bio` VARCHAR(160) NULL,
    `date_of_birth` DATE NULL,
    `gender` ENUM('MALE', 'FEMALE', 'OTHER', 'UNSPECIFIED')
        NOT NULL DEFAULT 'UNSPECIFIED',
    `account_status` ENUM('ACTIVE', 'LOCKED', 'SUSPENDED', 'DELETED')
        NOT NULL DEFAULT 'ACTIVE',
    `email_verified_at` DATETIME(3) NULL,
    `phone_verified_at` DATETIME(3) NULL,
    `last_seen_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    `deleted_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_users_username` (`username`),
    UNIQUE KEY `uq_users_email` (`email`),
    UNIQUE KEY `uq_users_phone` (`phone_e164`),
    KEY `idx_users_display_name` (`display_name`),
    KEY `idx_users_status_last_seen` (`account_status`, `last_seen_at`),
    CONSTRAINT `chk_users_login_identifier`
        CHECK (`email` IS NOT NULL OR `phone_e164` IS NOT NULL)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `user_privacy_settings` (
    `user_id` BIGINT UNSIGNED NOT NULL,
    `discoverable_by_phone` BOOLEAN NOT NULL DEFAULT TRUE,
    `discoverable_by_email` BOOLEAN NOT NULL DEFAULT FALSE,
    `show_online_status` BOOLEAN NOT NULL DEFAULT TRUE,
    `show_read_receipts` BOOLEAN NOT NULL DEFAULT TRUE,
    `profile_photo_audience` ENUM('EVERYONE', 'FRIENDS', 'NOBODY')
        NOT NULL DEFAULT 'EVERYONE',
    `friend_request_audience` ENUM('EVERYONE', 'FRIENDS_OF_FRIENDS', 'NOBODY')
        NOT NULL DEFAULT 'EVERYONE',
    `two_factor_enabled` BOOLEAN NOT NULL DEFAULT TRUE,
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`),
    CONSTRAINT `fk_privacy_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- Kept as a separate extension table so older local databases can be upgraded
-- safely by re-running this idempotent schema without ALTER TABLE statements.
CREATE TABLE IF NOT EXISTS `user_privacy_extensions` (
    `user_id` BIGINT UNSIGNED NOT NULL,
    `discoverable_by_username` BOOLEAN NOT NULL DEFAULT TRUE,
    `discoverable_by_qr` BOOLEAN NOT NULL DEFAULT TRUE,
    `birth_date_audience` ENUM('EVERYONE', 'FRIENDS', 'NOBODY')
        NOT NULL DEFAULT 'FRIENDS',
    `bio_audience` ENUM('EVERYONE', 'FRIENDS', 'NOBODY')
        NOT NULL DEFAULT 'EVERYONE',
    `status_audience` ENUM('EVERYONE', 'FRIENDS', 'NOBODY')
        NOT NULL DEFAULT 'EVERYONE',
    `mutual_friends_audience` ENUM('EVERYONE', 'FRIENDS', 'NOBODY')
        NOT NULL DEFAULT 'EVERYONE',
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`),
    CONSTRAINT `fk_privacy_extensions_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `user_profile_details` (
    `user_id` BIGINT UNSIGNED NOT NULL,
    `cover_url` VARCHAR(500) NULL,
    `custom_status_text` VARCHAR(120) NULL,
    `custom_status_emoji` VARCHAR(16) NULL,
    `presence_status` ENUM('ONLINE', 'IDLE', 'DO_NOT_DISTURB', 'INVISIBLE')
        NOT NULL DEFAULT 'ONLINE',
    `status_expires_at` DATETIME(3) NULL,
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`),
    KEY `idx_profile_status_expiration` (`status_expires_at`),
    CONSTRAINT `fk_profile_details_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- OTP verification
-- code_hash should be an HMAC/SHA-256 or another server-side hash of the OTP.
-- The raw six-digit OTP must not be stored in this table.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `otp_codes` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` BIGINT UNSIGNED NULL,
    `destination` VARCHAR(254) NOT NULL,
    `channel` ENUM('EMAIL', 'SMS') NOT NULL,
    `purpose` ENUM(
        'REGISTER',
        'LOGIN',
        'RESET_PASSWORD',
        'CHANGE_EMAIL',
        'CHANGE_PHONE'
    ) NOT NULL,
    `code_hash` CHAR(64) NOT NULL,
    `attempt_count` TINYINT UNSIGNED NOT NULL DEFAULT 0,
    `max_attempts` TINYINT UNSIGNED NOT NULL DEFAULT 5,
    `expires_at` DATETIME(3) NOT NULL,
    `verified_at` DATETIME(3) NULL,
    `request_ip` VARBINARY(16) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_otp_lookup` (`destination`, `purpose`, `created_at`),
    KEY `idx_otp_expiration` (`expires_at`),
    KEY `idx_otp_user` (`user_id`),
    CONSTRAINT `fk_otp_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_otp_attempts`
        CHECK (`attempt_count` <= `max_attempts`)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- Devices and refresh-token sessions
-- fcm_token is used for Firebase Cloud Messaging notifications.
-- refresh_token_hash stores SHA-256(token), never the raw refresh token.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `devices` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `device_uid` VARCHAR(128) NOT NULL,
    `device_name` VARCHAR(120) NULL,
    `platform` ENUM('ANDROID', 'IOS', 'WEB', 'DESKTOP')
        NOT NULL DEFAULT 'ANDROID',
    `app_version` VARCHAR(30) NULL,
    `fcm_token` VARCHAR(512) NULL,
    `last_ip` VARBINARY(16) NULL,
    `last_active_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `revoked_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_devices_user_uid` (`user_id`, `device_uid`),
    KEY `idx_devices_user_active` (`user_id`, `last_active_at`),
    CONSTRAINT `fk_devices_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `auth_sessions` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `device_id` BIGINT UNSIGNED NOT NULL,
    `refresh_token_hash` CHAR(64) NOT NULL,
    `expires_at` DATETIME(3) NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `last_used_at` DATETIME(3) NULL,
    `revoked_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_sessions_refresh_hash` (`refresh_token_hash`),
    KEY `idx_sessions_user_active` (`user_id`, `expires_at`, `revoked_at`),
    KEY `idx_sessions_device` (`device_id`),
    CONSTRAINT `fk_sessions_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_sessions_device`
        FOREIGN KEY (`device_id`) REFERENCES `devices` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- Friend requests and accepted friendships
-- friendships always stores the smaller user id in user_low_id. This makes
-- one unique row represent the relationship in both directions.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `friend_requests` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `requester_id` BIGINT UNSIGNED NOT NULL,
    `addressee_id` BIGINT UNSIGNED NOT NULL,
    `source` ENUM('PHONE', 'EMAIL', 'QR', 'USERNAME', 'CONTACT_SYNC')
        NOT NULL DEFAULT 'USERNAME',
    `message` VARCHAR(200) NULL,
    `status` ENUM('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELED', 'EXPIRED')
        NOT NULL DEFAULT 'PENDING',
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `acted_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    KEY `idx_friend_requests_inbox` (`addressee_id`, `status`, `created_at`),
    KEY `idx_friend_requests_sent` (`requester_id`, `status`, `created_at`),
    CONSTRAINT `fk_friend_request_requester`
        FOREIGN KEY (`requester_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_friend_request_addressee`
        FOREIGN KEY (`addressee_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_friend_request_distinct_users`
        CHECK (`requester_id` <> `addressee_id`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `friendships` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_low_id` BIGINT UNSIGNED NOT NULL,
    `user_high_id` BIGINT UNSIGNED NOT NULL,
    `created_by_request_id` BIGINT UNSIGNED NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_friendships_pair` (`user_low_id`, `user_high_id`),
    KEY `idx_friendships_high_user` (`user_high_id`, `created_at`),
    CONSTRAINT `fk_friendships_low_user`
        FOREIGN KEY (`user_low_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_friendships_high_user`
        FOREIGN KEY (`user_high_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_friendships_request`
        FOREIGN KEY (`created_by_request_id`) REFERENCES `friend_requests` (`id`)
        ON DELETE SET NULL,
    CONSTRAINT `chk_friendships_canonical_order`
        CHECK (`user_low_id` < `user_high_id`)
) ENGINE=InnoDB;

-- Preferences are directional: Minh can call a friend "Linh lớp Android"
-- without changing how that friend appears to anyone else.
CREATE TABLE IF NOT EXISTS `friend_preferences` (
    `owner_id` BIGINT UNSIGNED NOT NULL,
    `friend_id` BIGINT UNSIGNED NOT NULL,
    `alias_name` VARCHAR(100) NULL,
    `label_name` VARCHAR(40) NULL,
    `is_favorite` BOOLEAN NOT NULL DEFAULT FALSE,
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`owner_id`, `friend_id`),
    KEY `idx_friend_preferences_filter` (`owner_id`, `label_name`, `is_favorite`),
    CONSTRAINT `fk_friend_preferences_owner`
        FOREIGN KEY (`owner_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_friend_preferences_friend`
        FOREIGN KEY (`friend_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_friend_preferences_distinct`
        CHECK (`owner_id` <> `friend_id`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `blocked_users` (
    `blocker_id` BIGINT UNSIGNED NOT NULL,
    `blocked_id` BIGINT UNSIGNED NOT NULL,
    `reason` VARCHAR(200) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`blocker_id`, `blocked_id`),
    KEY `idx_blocked_users_target` (`blocked_id`),
    CONSTRAINT `fk_blocked_users_blocker`
        FOREIGN KEY (`blocker_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_blocked_users_blocked`
        FOREIGN KEY (`blocked_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_blocked_users_distinct`
        CHECK (`blocker_id` <> `blocked_id`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `message_blocks` (
    `blocker_id` BIGINT UNSIGNED NOT NULL,
    `blocked_id` BIGINT UNSIGNED NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`blocker_id`, `blocked_id`),
    KEY `idx_message_blocks_blocked` (`blocked_id`),
    CONSTRAINT `fk_message_blocks_blocker`
        FOREIGN KEY (`blocker_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_message_blocks_blocked`
        FOREIGN KEY (`blocked_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_message_blocks_distinct`
        CHECK (`blocker_id` <> `blocked_id`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `user_reports` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `reporter_id` BIGINT UNSIGNED NOT NULL,
    `reported_id` BIGINT UNSIGNED NOT NULL,
    `category` ENUM('SPAM', 'IMPERSONATION', 'HARASSMENT', 'OTHER') NOT NULL,
    `details` VARCHAR(500) NULL,
    `status` ENUM('PENDING', 'REVIEWED', 'RESOLVED', 'DISMISSED')
        NOT NULL DEFAULT 'PENDING',
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `reviewed_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    KEY `idx_user_reports_moderation` (`status`, `created_at`),
    KEY `idx_user_reports_reported` (`reported_id`, `created_at`),
    CONSTRAINT `fk_user_reports_reporter`
        FOREIGN KEY (`reporter_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_user_reports_reported`
        FOREIGN KEY (`reported_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_user_reports_distinct`
        CHECK (`reporter_id` <> `reported_id`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `profile_share_links` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `token` CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `expires_at` DATETIME(3) NULL,
    `revoked_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_profile_share_links_token` (`token`),
    KEY `idx_profile_share_links_active` (`user_id`, `revoked_at`, `expires_at`),
    CONSTRAINT `fk_profile_share_links_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `notifications` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `type` ENUM('FRIEND_REQUEST', 'FRIEND_ACCEPTED', 'LOGIN_ALERT', 'SECURITY', 'BIRTHDAY', 'TASK_ASSIGNED') NOT NULL,
    `title` VARCHAR(120) NOT NULL,
    `body` VARCHAR(300) NOT NULL,
    `data_json` JSON NULL,
    `dedupe_key` VARCHAR(120) NULL,
    `read_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_notifications_inbox` (`user_id`, `read_at`, `created_at`),
    UNIQUE KEY `uq_notifications_dedupe` (`user_id`, `dedupe_key`),
    CONSTRAINT `fk_notifications_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- TV2 - Conversations, members, messages and delivery/read receipts
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `conversations` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `type` ENUM('DIRECT', 'GROUP') NOT NULL,
    `direct_key` VARCHAR(64) NULL COMMENT 'Canonical pair such as 12:98 for direct chat',
    `title` VARCHAR(150) NULL,
    `avatar_url` VARCHAR(500) NULL,
    `created_by` BIGINT UNSIGNED NOT NULL,
    `is_locked` BOOLEAN NOT NULL DEFAULT FALSE,
    `archived_at` DATETIME(3) NULL,
    `last_message_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    `deleted_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_conversations_direct_key` (`direct_key`),
    KEY `idx_conversations_last_message` (`last_message_at`),
    CONSTRAINT `fk_conversations_creator`
        FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
    CONSTRAINT `chk_conversations_direct_key`
        CHECK ((`type` = 'DIRECT' AND `direct_key` IS NOT NULL)
            OR (`type` = 'GROUP' AND `direct_key` IS NULL))
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `conversation_members` (
    `conversation_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `role` ENUM('OWNER', 'ADMIN', 'MEMBER') NOT NULL DEFAULT 'MEMBER',
    `nickname` VARCHAR(100) NULL,
    `joined_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `left_at` DATETIME(3) NULL,
    `muted_until` DATETIME(3) NULL,
    `last_read_at` DATETIME(3) NULL,
    PRIMARY KEY (`conversation_id`, `user_id`),
    KEY `idx_conversation_members_user` (`user_id`, `left_at`),
    CONSTRAINT `fk_conversation_members_conversation`
        FOREIGN KEY (`conversation_id`) REFERENCES `conversations` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_conversation_members_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `messages` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `conversation_id` BIGINT UNSIGNED NOT NULL,
    `sender_id` BIGINT UNSIGNED NULL,
    `reply_to_message_id` BIGINT UNSIGNED NULL,
    `client_message_id` VARCHAR(64) NULL,
    `type` ENUM('TEXT', 'IMAGE', 'VIDEO', 'AUDIO', 'FILE', 'SYSTEM', 'CALL', 'STICKER')
        NOT NULL DEFAULT 'TEXT',
    `content` TEXT NULL,
    `metadata` JSON NULL,
    `edited_at` DATETIME(3) NULL,
    `deleted_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_messages_client_id`
        (`conversation_id`, `sender_id`, `client_message_id`),
    KEY `idx_messages_conversation_time` (`conversation_id`, `created_at`, `id`),
    KEY `idx_messages_sender` (`sender_id`, `created_at`),
    CONSTRAINT `fk_messages_conversation`
        FOREIGN KEY (`conversation_id`) REFERENCES `conversations` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_messages_sender`
        FOREIGN KEY (`sender_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_messages_reply`
        FOREIGN KEY (`reply_to_message_id`) REFERENCES `messages` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `message_receipts` (
    `message_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `status` ENUM('SENT', 'DELIVERED', 'READ') NOT NULL DEFAULT 'SENT',
    `delivered_at` DATETIME(3) NULL,
    `read_at` DATETIME(3) NULL,
    PRIMARY KEY (`message_id`, `user_id`),
    KEY `idx_message_receipts_user_status` (`user_id`, `status`, `read_at`),
    CONSTRAINT `fk_message_receipts_message`
        FOREIGN KEY (`message_id`) REFERENCES `messages` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_message_receipts_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- TV3 - UniSpace, channels, roles and memberships
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `spaces` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `owner_id` BIGINT UNSIGNED NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `description` VARCHAR(500) NULL,
    `icon_url` VARCHAR(500) NULL,
    `visibility` ENUM('PRIVATE', 'INVITE_ONLY', 'PUBLIC')
        NOT NULL DEFAULT 'INVITE_ONLY',
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    `deleted_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    KEY `idx_spaces_owner` (`owner_id`, `created_at`),
    CONSTRAINT `fk_spaces_owner`
        FOREIGN KEY (`owner_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `space_audit_logs` (
 `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
 `space_id` BIGINT UNSIGNED NOT NULL,
 `actor_id` BIGINT UNSIGNED NULL,
 `actor_name` VARCHAR(100) NOT NULL,
 `actor_username` VARCHAR(40) NOT NULL,
 `action` VARCHAR(40) NOT NULL,
 `target_id` BIGINT UNSIGNED NULL,
 `summary` VARCHAR(500) NOT NULL,
 `details` JSON NOT NULL,
 `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY (`id`),
 KEY `idx_space_audit_page` (`space_id`, `id`),
 CONSTRAINT `fk_space_audit_space` FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
 CONSTRAINT `fk_space_audit_actor` FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `space_invites` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NOT NULL,
    `created_by` BIGINT UNSIGNED NULL,
    `token_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `expires_at` DATETIME(3) NOT NULL,
    `max_uses` INT UNSIGNED NOT NULL,
    `uses` INT UNSIGNED NOT NULL DEFAULT 0,
    `revoked_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_space_invite_token` (`token_hash`),
    KEY `idx_space_invites_space` (`space_id`, `id`),
    CONSTRAINT `fk_space_invites_space` FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_space_invites_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `space_member_invitations` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NOT NULL,
    `inviter_id` BIGINT UNSIGNED NULL,
    `recipient_id` BIGINT UNSIGNED NOT NULL,
    `status` ENUM('PENDING', 'ACCEPTED', 'DECLINED', 'REVOKED') NOT NULL DEFAULT 'PENDING',
    `expires_at` DATETIME(3) NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `responded_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    KEY `idx_space_member_invitation_pending` (`space_id`, `recipient_id`, `status`, `expires_at`),
    KEY `idx_space_member_invitation_inbox` (`recipient_id`, `status`, `id`),
    CONSTRAINT `fk_space_member_invitation_space` FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_space_member_invitation_inviter` FOREIGN KEY (`inviter_id`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_space_member_invitation_recipient` FOREIGN KEY (`recipient_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `space_roles` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NOT NULL,
    `name` VARCHAR(60) NOT NULL,
    `color_hex` CHAR(7) NULL,
    `position` INT NOT NULL DEFAULT 0,
    `permissions` JSON NOT NULL,
    `is_default` BOOLEAN NOT NULL DEFAULT FALSE,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_space_roles_name` (`space_id`, `name`),
    KEY `idx_space_roles_position` (`space_id`, `position`),
    CONSTRAINT `fk_space_roles_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `space_members` (
    `space_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `role_id` BIGINT UNSIGNED NULL,
    `nickname` VARCHAR(100) NULL,
    `joined_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `left_at` DATETIME(3) NULL,
    PRIMARY KEY (`space_id`, `user_id`),
    KEY `idx_space_members_user` (`user_id`, `left_at`),
    KEY `idx_space_members_role` (`role_id`),
    CONSTRAINT `fk_space_members_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_space_members_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_space_members_role`
        FOREIGN KEY (`role_id`) REFERENCES `space_roles` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `channels` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NOT NULL,
    `conversation_id` BIGINT UNSIGNED NULL,
    `name` VARCHAR(100) NOT NULL,
    `description` VARCHAR(300) NULL,
    `type` ENUM('TEXT', 'ANNOUNCEMENT', 'VOICE') NOT NULL DEFAULT 'TEXT',
    `position` INT NOT NULL DEFAULT 0,
    `is_private` BOOLEAN NOT NULL DEFAULT FALSE,
    `created_by` BIGINT UNSIGNED NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_channels_space_name` (`space_id`, `name`),
    UNIQUE KEY `uq_channels_conversation` (`conversation_id`),
    KEY `idx_channels_space_position` (`space_id`, `position`),
    CONSTRAINT `fk_channels_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_channels_conversation`
        FOREIGN KEY (`conversation_id`) REFERENCES `conversations` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_channels_creator`
        FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB;

-- TV3 categories are additive: existing channels remain uncategorized.
CREATE TABLE IF NOT EXISTS `channel_categories` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NOT NULL,
    `name` VARCHAR(100) NOT NULL,
    `position` INT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_channel_categories_name` (`space_id`, `name`),
    KEY `idx_channel_categories_order` (`space_id`, `position`),
    FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `channel_category_assignments` (
    `channel_id` BIGINT UNSIGNED NOT NULL,
    `category_id` BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (`channel_id`),
    KEY `idx_channel_category` (`category_id`),
    FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE,
    FOREIGN KEY (`category_id`) REFERENCES `channel_categories` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- TV3 admission policies and immutable application answers. Existing Spaces remain invite-only.
CREATE TABLE IF NOT EXISTS `space_join_policies` (
  `space_id` BIGINT UNSIGNED NOT NULL,
  `enabled` BOOLEAN NOT NULL DEFAULT FALSE,
  `version` INT UNSIGNED NOT NULL DEFAULT 1,
  `questions` JSON NOT NULL,
  PRIMARY KEY (`space_id`),
  FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `space_join_requests` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `space_id` BIGINT UNSIGNED NOT NULL,
  `applicant_id` BIGINT UNSIGNED NOT NULL,
  `invite_id` BIGINT UNSIGNED NULL,
  `policy_version` INT UNSIGNED NOT NULL,
  `answers` JSON NOT NULL,
  `status` ENUM('PENDING','APPROVED','REJECTED','WITHDRAWN','EXPIRED','SUPERSEDED') NOT NULL DEFAULT 'PENDING',
  `pending_applicant_id` BIGINT UNSIGNED GENERATED ALWAYS AS (IF(`status` = 'PENDING', `applicant_id`, NULL)) VIRTUAL,
  `reviewer_id` BIGINT UNSIGNED NULL,
  `review_note` VARCHAR(500) NOT NULL DEFAULT '',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `expires_at` DATETIME(3) NOT NULL,
  `resolved_at` DATETIME(3) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_space_join_pending` (`space_id`, `pending_applicant_id`),
  KEY `idx_space_join_queue` (`space_id`, `status`, `id`),
  KEY `idx_space_join_applicant` (`applicant_id`, `id`),
  FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`applicant_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`invite_id`) REFERENCES `space_invites` (`id`) ON DELETE SET NULL,
  FOREIGN KEY (`reviewer_id`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Private, versioned configuration snapshots; never references source Space data.
CREATE TABLE IF NOT EXISTS `space_templates` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `owner_id` BIGINT UNSIGNED NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `description` VARCHAR(500) NOT NULL DEFAULT '',
    `configuration` JSON NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_space_templates_owner` (`owner_id`, `id`),
    FOREIGN KEY (`owner_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------------
-- TV4 - Polls, tasks and events
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `collaboration_create_requests` (
    `space_id` BIGINT UNSIGNED NOT NULL,
    `actor_id` BIGINT UNSIGNED NOT NULL,
    `kind` ENUM('POLL', 'TASK') NOT NULL,
    `request_id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `resource_id` BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (`space_id`, `actor_id`, `kind`, `request_id`),
    CONSTRAINT `fk_collaboration_request_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_collaboration_request_actor`
        FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `collaboration_groups` (
    `space_id` BIGINT UNSIGNED NOT NULL,
    `channel_id` BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (`space_id`),
    UNIQUE KEY `uq_collaboration_groups_channel` (`channel_id`),
    CONSTRAINT `fk_collaboration_groups_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_collaboration_groups_channel`
        FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- TV3 channel access: additive migration; existing public channels retain write access.
CREATE TABLE IF NOT EXISTS `channel_access_policies` (
  `channel_id` BIGINT UNSIGNED NOT NULL,
  `default_access` ENUM('READ','WRITE') NOT NULL DEFAULT 'WRITE',
  PRIMARY KEY (`channel_id`),
  FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `channel_access_rules` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `channel_id` BIGINT UNSIGNED NOT NULL,
  `role_id` BIGINT UNSIGNED NULL,
  `user_id` BIGINT UNSIGNED NULL,
  `access` ENUM('NONE','READ','WRITE') NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_channel_role` (`channel_id`,`role_id`),
  UNIQUE KEY `uq_channel_user` (`channel_id`,`user_id`),
  CHECK ((`role_id` IS NULL) <> (`user_id` IS NULL)),
  FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`role_id`) REFERENCES `space_roles` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `polls` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `creator_id` BIGINT UNSIGNED NOT NULL,
    `conversation_id` BIGINT UNSIGNED NULL,
    `channel_id` BIGINT UNSIGNED NULL,
    `question` VARCHAR(500) NOT NULL,
    `allows_multiple_choices` BOOLEAN NOT NULL DEFAULT FALSE,
    `is_anonymous` BOOLEAN NOT NULL DEFAULT FALSE,
    `status` ENUM('OPEN', 'CLOSED', 'CANCELED') NOT NULL DEFAULT 'OPEN',
    `closes_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_polls_conversation` (`conversation_id`, `status`, `created_at`),
    KEY `idx_polls_channel` (`channel_id`, `status`, `created_at`),
    CONSTRAINT `fk_polls_creator`
        FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
    CONSTRAINT `fk_polls_conversation`
        FOREIGN KEY (`conversation_id`) REFERENCES `conversations` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_polls_channel`
        FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_polls_parent`
        CHECK (`conversation_id` IS NOT NULL OR `channel_id` IS NOT NULL)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `poll_options` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `poll_id` BIGINT UNSIGNED NOT NULL,
    `label` VARCHAR(300) NOT NULL,
    `position` SMALLINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_poll_options_poll` (`poll_id`, `position`),
    CONSTRAINT `fk_poll_options_poll`
        FOREIGN KEY (`poll_id`) REFERENCES `polls` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `poll_votes` (
    `poll_id` BIGINT UNSIGNED NOT NULL,
    `option_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`option_id`, `user_id`),
    KEY `idx_poll_votes_poll_user` (`poll_id`, `user_id`),
    CONSTRAINT `fk_poll_votes_poll`
        FOREIGN KEY (`poll_id`) REFERENCES `polls` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_poll_votes_option`
        FOREIGN KEY (`option_id`) REFERENCES `poll_options` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_poll_votes_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `tasks` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NULL,
    `channel_id` BIGINT UNSIGNED NULL,
    `creator_id` BIGINT UNSIGNED NOT NULL,
    `title` VARCHAR(200) NOT NULL,
    `description` TEXT NULL,
    `status` ENUM('TODO', 'IN_PROGRESS', 'DONE', 'CANCELED')
        NOT NULL DEFAULT 'TODO',
    `priority` ENUM('LOW', 'MEDIUM', 'HIGH', 'URGENT') NOT NULL DEFAULT 'MEDIUM',
    `due_at` DATETIME(3) NULL,
    `completed_at` DATETIME(3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_tasks_space_status` (`space_id`, `status`, `due_at`),
    KEY `idx_tasks_channel_status` (`channel_id`, `status`, `due_at`),
    CONSTRAINT `fk_tasks_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_tasks_channel`
        FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_tasks_creator`
        FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
    CONSTRAINT `chk_tasks_parent`
        CHECK (`space_id` IS NOT NULL OR `channel_id` IS NOT NULL)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `task_message_sources` (
    `task_id` BIGINT UNSIGNED NOT NULL,
    `message_id` BIGINT UNSIGNED NULL,
    `space_id` BIGINT UNSIGNED NOT NULL,
    `creator_id` BIGINT UNSIGNED NOT NULL,
    `request_id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (`task_id`),
    UNIQUE KEY `uq_task_message_request` (`space_id`, `creator_id`, `request_id`),
    CONSTRAINT `fk_task_message_source_task`
        FOREIGN KEY (`task_id`) REFERENCES `tasks` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_task_message_source_message`
        FOREIGN KEY (`message_id`) REFERENCES `messages` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `task_assignees` (
    `task_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `assigned_by` BIGINT UNSIGNED NOT NULL,
    `assigned_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`task_id`, `user_id`),
    KEY `idx_task_assignees_user` (`user_id`, `assigned_at`),
    CONSTRAINT `fk_task_assignees_task`
        FOREIGN KEY (`task_id`) REFERENCES `tasks` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_task_assignees_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_task_assignees_assigner`
        FOREIGN KEY (`assigned_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `events` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `space_id` BIGINT UNSIGNED NULL,
    `channel_id` BIGINT UNSIGNED NULL,
    `creator_id` BIGINT UNSIGNED NOT NULL,
    `title` VARCHAR(200) NOT NULL,
    `description` TEXT NULL,
    `location` VARCHAR(300) NULL,
    `starts_at` DATETIME(3) NOT NULL,
    `ends_at` DATETIME(3) NULL,
    `status` ENUM('SCHEDULED', 'ACTIVE', 'COMPLETED', 'CANCELED')
        NOT NULL DEFAULT 'SCHEDULED',
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_events_space_start` (`space_id`, `starts_at`),
    KEY `idx_events_channel_start` (`channel_id`, `starts_at`),
    CONSTRAINT `fk_events_space`
        FOREIGN KEY (`space_id`) REFERENCES `spaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_events_channel`
        FOREIGN KEY (`channel_id`) REFERENCES `channels` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_events_creator`
        FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
    CONSTRAINT `chk_events_parent`
        CHECK (`space_id` IS NOT NULL OR `channel_id` IS NOT NULL),
    CONSTRAINT `chk_events_time`
        CHECK (`ends_at` IS NULL OR `ends_at` > `starts_at`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `event_attendees` (
    `event_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `response` ENUM('INVITED', 'GOING', 'MAYBE', 'DECLINED')
        NOT NULL DEFAULT 'INVITED',
    `responded_at` DATETIME(3) NULL,
    PRIMARY KEY (`event_id`, `user_id`),
    KEY `idx_event_attendees_user` (`user_id`, `response`),
    CONSTRAINT `fk_event_attendees_event`
        FOREIGN KEY (`event_id`) REFERENCES `events` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_event_attendees_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- TV5 - Uploads, media attachments and calls
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `attachments` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `message_id` BIGINT UNSIGNED NULL,
    `uploader_id` BIGINT UNSIGNED NOT NULL,
    `type` ENUM('IMAGE', 'VIDEO', 'AUDIO', 'FILE') NOT NULL,
    `original_name` VARCHAR(255) NOT NULL,
    `mime_type` VARCHAR(120) NOT NULL,
    `storage_key` VARCHAR(500) NOT NULL,
    `public_url` VARCHAR(1000) NULL,
    `thumbnail_url` VARCHAR(1000) NULL,
    `size_bytes` BIGINT UNSIGNED NOT NULL,
    `width_px` INT UNSIGNED NULL,
    `height_px` INT UNSIGNED NULL,
    `duration_ms` INT UNSIGNED NULL,
    `checksum_sha256` CHAR(64) NULL,
    `status` ENUM('UPLOADING', 'READY', 'FAILED', 'DELETED')
        NOT NULL DEFAULT 'UPLOADING',
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `deleted_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_attachments_storage_key` (`storage_key`),
    KEY `idx_attachments_message` (`message_id`, `created_at`),
    KEY `idx_attachments_uploader` (`uploader_id`, `created_at`),
    CONSTRAINT `fk_attachments_message`
        FOREIGN KEY (`message_id`) REFERENCES `messages` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_attachments_uploader`
        FOREIGN KEY (`uploader_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `calls` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `conversation_id` BIGINT UNSIGNED NOT NULL,
    `started_by` BIGINT UNSIGNED NOT NULL,
    `type` ENUM('AUDIO', 'VIDEO') NOT NULL,
    `status` ENUM('RINGING', 'ACTIVE', 'MISSED', 'DECLINED', 'ENDED', 'FAILED')
        NOT NULL DEFAULT 'RINGING',
    `signaling_room_id` VARCHAR(128) NOT NULL,
    `started_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `answered_at` DATETIME(3) NULL,
    `ended_at` DATETIME(3) NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_calls_signaling_room` (`signaling_room_id`),
    KEY `idx_calls_conversation_time` (`conversation_id`, `started_at`),
    KEY `idx_calls_starter` (`started_by`, `started_at`),
    CONSTRAINT `fk_calls_conversation`
        FOREIGN KEY (`conversation_id`) REFERENCES `conversations` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_calls_starter`
        FOREIGN KEY (`started_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT,
    CONSTRAINT `chk_calls_time`
        CHECK (`ended_at` IS NULL OR `ended_at` >= `started_at`)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS `call_participants` (
    `call_id` BIGINT UNSIGNED NOT NULL,
    `user_id` BIGINT UNSIGNED NOT NULL,
    `status` ENUM('INVITED', 'RINGING', 'JOINED', 'DECLINED', 'LEFT', 'MISSED')
        NOT NULL DEFAULT 'INVITED',
    `joined_at` DATETIME(3) NULL,
    `left_at` DATETIME(3) NULL,
    PRIMARY KEY (`call_id`, `user_id`),
    KEY `idx_call_participants_user` (`user_id`, `status`),
    CONSTRAINT `fk_call_participants_call`
        FOREIGN KEY (`call_id`) REFERENCES `calls` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_call_participants_user`
        FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_call_participants_time`
        CHECK (`left_at` IS NULL OR `joined_at` IS NULL OR `left_at` >= `joined_at`)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- Views used by the friend-list and incoming-request API endpoints.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE VIEW `v_friend_list` AS
    SELECT
        f.id AS friendship_id,
        f.user_low_id AS owner_user_id,
        f.user_high_id AS friend_user_id,
        f.created_at
    FROM friendships f
    UNION ALL
    SELECT
        f.id AS friendship_id,
        f.user_high_id AS owner_user_id,
        f.user_low_id AS friend_user_id,
        f.created_at
    FROM friendships f;

CREATE OR REPLACE VIEW `v_pending_friend_requests` AS
    SELECT
        fr.id AS request_id,
        fr.addressee_id,
        fr.requester_id,
        u.username AS requester_username,
        u.display_name AS requester_display_name,
        u.avatar_url AS requester_avatar_url,
        fr.source,
        fr.message,
        fr.created_at
    FROM friend_requests fr
    INNER JOIN users u ON u.id = fr.requester_id
    WHERE fr.status = 'PENDING';

-- ---------------------------------------------------------------------------
-- Atomically accept a friend request.
-- Call: CALL sp_accept_friend_request(request_id, current_user_id);
-- ---------------------------------------------------------------------------
DROP PROCEDURE IF EXISTS `sp_accept_friend_request`;

-- Reconcile legacy pending requests for pairs that already became friends.
UPDATE friend_requests fr
JOIN friendships f ON f.user_low_id = LEAST(fr.requester_id, fr.addressee_id)
                 AND f.user_high_id = GREATEST(fr.requester_id, fr.addressee_id)
SET fr.status = 'CANCELED', fr.acted_at = CURRENT_TIMESTAMP(3)
WHERE fr.status = 'PENDING';

DELIMITER $$

CREATE PROCEDURE `sp_accept_friend_request` (
    IN p_request_id BIGINT UNSIGNED,
    IN p_current_user_id BIGINT UNSIGNED
)
BEGIN
    DECLARE v_requester_id BIGINT UNSIGNED DEFAULT NULL;
    DECLARE v_addressee_id BIGINT UNSIGNED DEFAULT NULL;

    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;

    SELECT requester_id, addressee_id
      INTO v_requester_id, v_addressee_id
      FROM friend_requests
     WHERE id = p_request_id
       AND status = 'PENDING'
     FOR UPDATE;

    IF v_requester_id IS NULL THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Friend request does not exist or is no longer pending';
    END IF;

    IF v_addressee_id <> p_current_user_id THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Only the addressee can accept this friend request';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM blocked_users
         WHERE (blocker_id = v_requester_id AND blocked_id = v_addressee_id)
            OR (blocker_id = v_addressee_id AND blocked_id = v_requester_id)
    ) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'A blocked relationship cannot become a friendship';
    END IF;

    INSERT INTO friendships (
        user_low_id,
        user_high_id,
        created_by_request_id
    ) VALUES (
        LEAST(v_requester_id, v_addressee_id),
        GREATEST(v_requester_id, v_addressee_id),
        p_request_id
    )
    ON DUPLICATE KEY UPDATE
        created_by_request_id = COALESCE(created_by_request_id, p_request_id);

    UPDATE friend_requests
       SET status = 'ACCEPTED',
           acted_at = CURRENT_TIMESTAMP(3)
     WHERE id = p_request_id;

    UPDATE friend_requests
       SET status = 'CANCELED', acted_at = CURRENT_TIMESTAMP(3)
     WHERE status = 'PENDING'
       AND ((requester_id = v_requester_id AND addressee_id = v_addressee_id)
         OR (requester_id = v_addressee_id AND addressee_id = v_requester_id));

    COMMIT;
END$$

DELIMITER ;

-- ---------------------------------------------------------------------------
-- Reference queries for backend implementation
-- ---------------------------------------------------------------------------

-- Find an account by email or E.164 phone number:
-- SELECT * FROM users
-- WHERE account_status = 'ACTIVE'
--   AND (email = ? OR phone_e164 = ?)
-- LIMIT 1;

-- Return a user's friends with profile and online information:
-- SELECT u.id, u.username, u.display_name, u.avatar_url, u.last_seen_at
-- FROM v_friend_list fl
-- JOIN users u ON u.id = fl.friend_user_id
-- WHERE fl.owner_user_id = ? AND u.account_status = 'ACTIVE'
-- ORDER BY u.display_name;

-- Return incoming requests:
-- SELECT * FROM v_pending_friend_requests
-- WHERE addressee_id = ?
-- ORDER BY created_at DESC;

-- Revoke every other session after a password change:
-- UPDATE auth_sessions
-- SET revoked_at = CURRENT_TIMESTAMP(3)
-- WHERE user_id = ? AND id <> ? AND revoked_at IS NULL;

-- Per-account history PIN and per-login history authorization. No message is deleted.
CREATE TABLE IF NOT EXISTS chat_history_pins (
  user_id BIGINT UNSIGNED PRIMARY KEY,
  pin_hash VARCHAR(255) NOT NULL,
  failed_attempts INT NOT NULL DEFAULT 0,
  locked_until DATETIME(3) NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS chat_history_sessions (
  session_id BIGINT UNSIGNED PRIMARY KEY,
  cutoff_message_id BIGINT UNSIGNED NOT NULL,
  unlocked BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB;
