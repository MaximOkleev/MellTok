create table manual_uploads (
    id uuid primary key,
    owner_id bigint not null,
    request_id uuid not null,
    original_name varchar(255) not null,
    extension varchar(4) not null check (extension in ('mp4','m4v','mov','mkv','avi','webm')),
    caption varchar(2000),
    size_bytes bigint not null check (size_bytes between 1 and 524288000),
    digest varchar(64) not null,
    status varchar(16) not null check (status in ('QUEUED','SCANNING','QUARANTINED','FAILED')),
    error_code varchar(48),
    video_id bigint,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    unique (owner_id, request_id)
);
create unique index manual_upload_active_hash on manual_uploads(digest) where status in ('QUEUED','SCANNING');
create index manual_upload_owner on manual_uploads(owner_id, created_at desc);
create index manual_upload_pending on manual_uploads(created_at) where status in ('QUEUED','SCANNING');
