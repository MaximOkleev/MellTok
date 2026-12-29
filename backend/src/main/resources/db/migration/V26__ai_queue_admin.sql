alter table video_ai_job_items add column changed_at timestamp with time zone;
alter table video_ai_jobs add column batch_id varchar(36);
create index idx_ai_job_batch on video_ai_jobs(batch_id);
alter table video_ai_remote_workers add column worker_version varchar(24);
alter table video_ai_remote_workers add column model_available boolean;
create table video_ai_queue_control (
    id integer primary key check (id = 1),
    paused boolean not null
);
insert into video_ai_queue_control(id, paused) values (1, false);
