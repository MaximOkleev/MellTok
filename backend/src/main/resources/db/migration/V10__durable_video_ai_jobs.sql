create table video_ai_jobs (
    id varchar(36) primary key,
    status varchar(20) not null,
    video_ids text not null,
    reprocess boolean not null default false,
    requested_by bigint references users(id) on delete set null,
    active_key varchar(64),
    attempts integer not null default 0,
    updated_videos integer not null default 0,
    error text,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    lease_until timestamp with time zone,
    constraint uk_video_ai_jobs_active_key unique (active_key)
);

create index idx_video_ai_jobs_status_created on video_ai_jobs(status, created_at);
create index idx_video_ai_jobs_lease on video_ai_jobs(lease_until);
