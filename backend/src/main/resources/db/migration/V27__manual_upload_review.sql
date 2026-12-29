alter table videos add column upload_review varchar(24);
alter table videos add column upload_approved_at timestamp with time zone;
alter table videos add column visual_signature varchar(90);
alter table videos add column similar_video_id bigint;
alter table videos add column upload_width integer;
alter table videos add column upload_height integer;
create index idx_videos_visual_duration on videos(duration_sec) where visual_signature is not null;
alter table videos add constraint ck_manual_inspection check (upload_review is null or
    (upload_review in ('PENDING','CLEAR','SENSITIVE','VIOLENCE','UNCERTAIN') and visual_signature is not null
     and upload_width is not null and upload_width between 1 and 3840
     and upload_height is not null and upload_height between 1 and 3840));
alter table videos add constraint ck_manual_publication check
    (upload_review is null or status <> 'ACTIVE' or
     (upload_approved_at is not null and upload_review in ('CLEAR','SENSITIVE','VIOLENCE','UNCERTAIN')
      and visual_signature is not null));
