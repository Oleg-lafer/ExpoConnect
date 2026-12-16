-- ExpoConnect MySQL 8.0 baseline. The PostgreSQL history through V3 is archived under db/migration.
-- Timestamps in DATETIME(6) columns are UTC. Event-local dates/times use DATE and TIME.

create table `expo_AUTH_user_account` (
    `id` bigint auto_increment primary key,
    `email` varchar(255) not null unique,
    `password_hash` varchar(255),
    `google_subject` varchar(255) unique,
    `display_name` varchar(255),
    `picture_url` varchar(1000),
    `super_admin` boolean,
    `email_verified` boolean,
    `last_participant_id` bigint,
    `created_at` datetime(6),
    `last_login_at` datetime(6),
    `totp_secret` varchar(255),
    `totp_enabled` boolean,
    `recovery_codes` varchar(1200),
    `terms_accepted_at` datetime(6),
    `marketing_opt_in` boolean
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_AUTH_session` (
    `id` bigint auto_increment primary key,
    `token_hash` varchar(64) not null unique,
    `account_id` bigint,
    `participant_id` bigint,
    `email` varchar(255),
    `method` varchar(20) not null,
    `super_admin` boolean not null default false,
    `pending_2fa` boolean not null default false,
    `invite_code` varchar(255),
    `invite_news` boolean,
    `calendar_link_for` bigint,
    `created_at` datetime(6) not null,
    `last_seen_at` datetime(6) not null,
    `expires_at` datetime(6) not null,
    foreign key (`account_id`) references `expo_AUTH_user_account` (`id`),
    key `ix_login_session_expires` (`expires_at`),
    key `ix_login_session_account` (`account_id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_AUTH_token` (
    `id` bigint auto_increment primary key,
    `token_hash` varchar(255) not null unique,
    `purpose` varchar(255),
    `account_id` bigint,
    `expires_at` datetime(6),
    `used_at` datetime(6),
    foreign key (`account_id`) references `expo_AUTH_user_account` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_EVENT_event` (
    `id` bigint auto_increment primary key,
    `slug` varchar(255) unique,
    `status` varchar(255),
    `owner_id` bigint,
    `require_approval` boolean,
    `name` varchar(255),
    `name_he` varchar(255),
    `description` mediumtext check (char_length(`description`) <= 2000),
    `description_he` mediumtext check (char_length(`description_he`) <= 2000),
    `venue` varchar(255),
    `venue_he` varchar(255),
    `city` varchar(255),
    `city_he` varchar(255),
    `country` varchar(255),
    `start_date` date,
    `end_date` date,
    `timezone` varchar(255),
    `day_start` time(0),
    `day_end` time(0),
    `slot_minutes` integer not null,
    `default_duration_minutes` integer not null,
    `buffer_minutes` integer not null,
    `max_meetings_per_day` integer not null,
    `request_ttl_hours` integer not null,
    `pending_holds_time` boolean,
    `brand_color` varchar(255),
    `logo_version` bigint,
    `map_version` bigint,
    `chat_mode` varchar(20),
    `registration_opens` date,
    `registration_closes` date,
    `logo_bytes` longblob,
    `logo_content_type` varchar(255),
    `map_bytes` longblob,
    `map_content_type` varchar(255),
    foreign key (`owner_id`) references `expo_AUTH_user_account` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DISCOVERY_category` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `code` varchar(255),
    `name_en` varchar(255),
    `name_he` varchar(255),
    `color` varchar(255),
    foreign key (`event_id`) references `expo_EVENT_event` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_EVENT_package` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `name` varchar(60),
    `name_he` varchar(60),
    `max_requests` integer,
    `max_meetings_per_day` integer,
    `sponsored` boolean,
    `price_label` varchar(40),
    `color` varchar(7),
    foreign key (`event_id`) references `expo_EVENT_event` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING_resource` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `code` varchar(255),
    `zone` varchar(255),
    `capacity` integer not null,
    `type` varchar(255),
    `checkin_code` varchar(40) unique,
    `mapx` double,
    `mapy` double,
    foreign key (`event_id`) references `expo_EVENT_event` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DIRECTORY_organization` (
    `id` bigint auto_increment primary key,
    `name` varchar(255),
    `country` varchar(255),
    `city` varchar(255),
    `website` varchar(255),
    `description` mediumtext check (char_length(`description`) <= 2000),
    `type` varchar(255),
    `employee_range` varchar(255),
    `booth` varchar(255),
    `target_markets` varchar(255),
    `linkedin_url` varchar(255),
    `color` varchar(255),
    `founded_year` integer,
    `logo_version` bigint,
    `products` mediumtext check (char_length(`products`) <= 4000),
    `mapx` double,
    `mapy` double,
    `logo_bytes` longblob,
    `logo_content_type` varchar(255)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DISCOVERY_organization_category` (
    `organization_id` bigint not null,
    `categories_id` bigint not null,
    primary key (`categories_id`, `organization_id`),
    foreign key (`organization_id`) references `expo_DIRECTORY_organization` (`id`),
    foreign key (`categories_id`) references `expo_DISCOVERY_category` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DIRECTORY_participant` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `organization_id` bigint,
    `account_id` bigint,
    `participation_package_id` bigint,
    `full_name` varchar(255),
    `title` varchar(255),
    `email` varchar(255),
    `type` varchar(255),
    `country` varchar(255),
    `languages` varchar(255),
    `business_need` varchar(1000),
    `linkedin_username` varchar(255),
    `color` varchar(255),
    `featured_order` integer,
    `demo` boolean not null,
    `seed_key` varchar(255),
    `approval` varchar(255),
    `rejection_reason` varchar(500),
    `registered_at` datetime(6),
    `invite_code` varchar(255) unique,
    `locale` varchar(255),
    `company_admin` boolean,
    `muted_email` varchar(200),
    `muted_push` varchar(200),
    `last_summary_date` date,
    `calendar_token` varchar(40) unique,
    `package_bought_at` datetime(6),
    `arrived_at` datetime(6),
    `arrival_marked_by` varchar(120),
    foreign key (`event_id`) references `expo_EVENT_event` (`id`),
    foreign key (`organization_id`) references `expo_DIRECTORY_organization` (`id`),
    foreign key (`account_id`) references `expo_AUTH_user_account` (`id`),
    foreign key (`participation_package_id`) references `expo_EVENT_package` (`id`),
    key `ix_participant_event_arrived` (`event_id`, `arrived_at`),
    key `ix_participant_account` (`account_id`),
    key `ix_participant_organization` (`organization_id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DISCOVERY_participant_interest` (
    `participant_id` bigint not null,
    `interests_id` bigint not null,
    primary key (`interests_id`, `participant_id`),
    foreign key (`participant_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`interests_id`) references `expo_DISCOVERY_category` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING_availability_rule` (
    `id` bigint auto_increment primary key,
    `participant_id` bigint,
    `event_day` date,
    `start_time` time(0),
    `end_time` time(0),
    `available` boolean not null,
    unique (`participant_id`, `event_day`),
    foreign key (`participant_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING_availability_block` (
    `id` bigint auto_increment primary key,
    `participant_id` bigint,
    `start_at` datetime(6),
    `end_at` datetime(6),
    `reason` varchar(255),
    `kind` varchar(20),
    foreign key (`participant_id`) references `expo_DIRECTORY_participant` (`id`),
    key `ix_availability_block_participant` (`participant_id`, `start_at`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DISCOVERY_contact_mark` (
    `id` bigint auto_increment primary key,
    `owner_id` bigint,
    `target_id` bigint,
    `kind` varchar(20),
    `created_at` datetime(6),
    unique (`owner_id`, `target_id`),
    foreign key (`owner_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`target_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_DISCOVERY_saved_search` (
    `id` bigint auto_increment primary key,
    `owner_id` bigint,
    `name` varchar(60),
    `query` varchar(1000),
    `created_at` datetime(6),
    foreign key (`owner_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_ACTIVITY_profile_view` (
    `id` bigint auto_increment primary key,
    `viewer_id` bigint,
    `viewed_id` bigint,
    `at` datetime(6),
    foreign key (`viewer_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`viewed_id`) references `expo_DIRECTORY_participant` (`id`),
    key `ix_profile_view_viewed` (`viewed_id`),
    key `ix_profile_view_viewer` (`viewer_id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `requester_id` bigint,
    `recipient_id` bigint,
    `resource_id` bigint,
    `proposed_by_id` bigint,
    `booked_by_id` bigint,
    `status` varchar(255),
    `start_at` datetime(6),
    `end_at` datetime(6),
    `proposed_start_at` datetime(6),
    `proposed_end_at` datetime(6),
    `previously_confirmed` boolean not null,
    `subject` varchar(255),
    `message` mediumtext check (char_length(`message`) <= 2000),
    `location_preference` varchar(255),
    `location_label` varchar(255),
    `table_waitlisted` boolean,
    `waitlisted_at` datetime(6),
    `via_company` boolean,
    `cancel_reason` varchar(255),
    `idempotency_key` varchar(255) unique,
    `expires_at` datetime(6),
    `requester_checked_in_at` datetime(6),
    `recipient_checked_in_at` datetime(6),
    `reminded24h` boolean,
    `reminded30m` boolean,
    `expiry_warned` boolean,
    `feedback_asked` boolean,
    `created_at` datetime(6),
    `updated_at` datetime(6),
    `version` bigint not null default 0,
    foreign key (`event_id`) references `expo_EVENT_event` (`id`),
    foreign key (`requester_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`recipient_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`resource_id`) references `expo_MEETING_resource` (`id`),
    foreign key (`proposed_by_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`booked_by_id`) references `expo_DIRECTORY_participant` (`id`),
    key `ix_meeting_start` (`start_at`),
    key `ix_meeting_status` (`status`),
    key `ix_meeting_event` (`event_id`, `start_at`),
    key `ix_meeting_requester` (`requester_id`),
    key `ix_meeting_recipient` (`recipient_id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING_guest` (
    `id` bigint auto_increment primary key,
    `meeting_id` bigint,
    `participant_id` bigint,
    `added_by_id` bigint,
    `accepted` boolean not null,
    `invited_at` datetime(6),
    `answered_at` datetime(6),
    `checked_in_at` datetime(6),
    unique (`meeting_id`, `participant_id`),
    foreign key (`meeting_id`) references `expo_MEETING` (`id`),
    foreign key (`participant_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`added_by_id`) references `expo_DIRECTORY_participant` (`id`),
    key `ix_meeting_guest_participant` (`participant_id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING_history` (
    `id` bigint auto_increment primary key,
    `meeting_id` bigint,
    `actor_id` bigint,
    `action` varchar(255),
    `from_status` varchar(255),
    `to_status` varchar(255),
    `old_start_at` datetime(6),
    `new_start_at` datetime(6),
    `note` varchar(255),
    `at` datetime(6),
    foreign key (`meeting_id`) references `expo_MEETING` (`id`),
    foreign key (`actor_id`) references `expo_DIRECTORY_participant` (`id`),
    key `ix_meeting_history_meeting` (`meeting_id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_MEETING_note` (
    `id` bigint auto_increment primary key,
    `meeting_id` bigint,
    `owner_id` bigint,
    `assignee_id` bigint,
    `rating` integer,
    `interest` varchar(20),
    `notes` mediumtext check (char_length(`notes`) <= 16000),
    `discovered_interests` mediumtext check (char_length(`discovered_interests`) <= 4000),
    `follow_up` mediumtext check (char_length(`follow_up`) <= 4000),
    `follow_up_date` date,
    `follow_up_reminded` boolean,
    `lead_status` varchar(20),
    `estimated_value` bigint,
    `currency` varchar(3),
    `created_at` datetime(6),
    `updated_at` datetime(6),
    unique (`meeting_id`, `owner_id`),
    foreign key (`meeting_id`) references `expo_MEETING` (`id`),
    foreign key (`owner_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`assignee_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_COMMUNICATION_notification` (
    `id` bigint auto_increment primary key,
    `recipient_id` bigint,
    `meeting_id` bigint,
    `type` varchar(255),
    `actor_name` varchar(255),
    `detail` varchar(255),
    `created_at` datetime(6),
    `read_at` datetime(6),
    foreign key (`recipient_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`meeting_id`) references `expo_MEETING` (`id`),
    key `ix_notification_recipient` (`recipient_id`, `created_at`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_COMMUNICATION_email_message` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `to_address` varchar(255),
    `subject` varchar(255),
    `body` mediumtext check (char_length(`body`) <= 24000),
    `status` varchar(255),
    `attempts` integer not null,
    `note` varchar(500),
    `created_at` datetime(6),
    `sent_at` datetime(6),
    key `ix_email_message_status` (`status`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

-- MySQL cannot index the full utf8mb4 endpoint URL. Its exact-byte SHA-256 enforces uniqueness.
create table `expo_COMMUNICATION_push_subscription` (
    `id` bigint auto_increment primary key,
    `participant_id` bigint,
    `endpoint` varchar(1000),
    `p256dh` varchar(200),
    `auth` varchar(100),
    `user_agent` varchar(200),
    `created_at` datetime(6),
    `endpoint_digest` binary(32) generated always as (unhex(sha2(cast(`endpoint` as binary), 256))) stored,
    unique (`endpoint_digest`),
    foreign key (`participant_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_COMMUNICATION_conversation` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `a_id` bigint,
    `b_id` bigint,
    `started_by_id` bigint,
    `a_read_at` datetime(6),
    `b_read_at` datetime(6),
    `a_blocked` boolean,
    `b_blocked` boolean,
    `last_message_at` datetime(6),
    `last_sender_id` bigint,
    `last_preview` varchar(160),
    `created_at` datetime(6),
    unique (`a_id`, `b_id`),
    foreign key (`event_id`) references `expo_EVENT_event` (`id`),
    foreign key (`a_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`b_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_COMMUNICATION_chat_message` (
    `id` bigint auto_increment primary key,
    `conversation_id` bigint,
    `sender_id` bigint,
    `body` mediumtext check (char_length(`body`) <= 8000),
    `sent_at` datetime(6),
    `hidden` boolean,
    `reviewed` boolean,
    `reported_at` datetime(6),
    `reported_by_id` bigint,
    `report_reason` varchar(500),
    foreign key (`conversation_id`) references `expo_COMMUNICATION_conversation` (`id`),
    foreign key (`sender_id`) references `expo_DIRECTORY_participant` (`id`),
    foreign key (`reported_by_id`) references `expo_DIRECTORY_participant` (`id`),
    key `ix_chat_message_conversation` (`conversation_id`, `sent_at`),
    key `ix_chat_message_sender` (`sender_id`, `sent_at`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_INTEGRATION_webhook` (
    `id` bigint auto_increment primary key,
    `event_id` bigint,
    `organization_id` bigint,
    `created_by_id` bigint,
    `scope` varchar(10),
    `url` varchar(500),
    `secret` varchar(255),
    `types` varchar(500),
    `active` boolean,
    `last_status` integer,
    `last_at` datetime(6),
    `created_at` datetime(6),
    foreign key (`event_id`) references `expo_EVENT_event` (`id`),
    foreign key (`organization_id`) references `expo_DIRECTORY_organization` (`id`),
    foreign key (`created_by_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_INTEGRATION_webhook_delivery` (
    `id` bigint auto_increment primary key,
    `webhook_id` bigint,
    `type` varchar(40),
    `payload` mediumtext check (char_length(`payload`) <= 20000),
    `status` varchar(10),
    `attempts` integer not null,
    `response_code` integer,
    `error` varchar(300),
    `created_at` datetime(6),
    `next_attempt_at` datetime(6),
    `sent_at` datetime(6),
    foreign key (`webhook_id`) references `expo_INTEGRATION_webhook` (`id`),
    key `ix_webhook_delivery_due` (`status`, `next_attempt_at`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_INTEGRATION_google_token` (
    `participant_id` bigint not null primary key,
    `email` varchar(254),
    `access_token` mediumtext check (char_length(`access_token`) <= 4000),
    `refresh_token` mediumtext check (char_length(`refresh_token`) <= 4000),
    `expires_at` datetime(6),
    `scopes` varchar(1000),
    foreign key (`participant_id`) references `expo_DIRECTORY_participant` (`id`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_INTEGRATION_oauth_state` (
    `state` varchar(64) not null primary key,
    `data` varchar(2000) not null,
    `created_at` datetime(6) not null
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_INTEGRATION_google_link` (
    `link_key` varchar(80) not null primary key,
    `kind` varchar(10),
    `google_event_id` varchar(200),
    `principal_name` varchar(200),
    `email` varchar(254)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_COMMUNICATION_app_setting` (
    `setting_key` varchar(80) not null primary key,
    `setting_value` mediumtext check (char_length(`setting_value`) <= 4000)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;

create table `expo_ACTIVITY_audit_entry` (
    `id` bigint auto_increment primary key,
    `at` datetime(6),
    `event_id` bigint,
    `actor_account_id` bigint,
    `actor_participant_id` bigint,
    `actor_name` varchar(255),
    `action` varchar(60),
    `target_type` varchar(40),
    `target_id` bigint,
    `target_name` varchar(255),
    `details` mediumtext check (char_length(`details`) <= 2000),
    `ip` varchar(64),
    key `ix_audit_event_at` (`event_id`, `at`),
    key `ix_audit_at` (`at`)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_0900_bin;
