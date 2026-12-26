alter table videos add column ai_status varchar(16) not null default 'PENDING'
    check (ai_status in ('PENDING','RUNNING','READY','UNKNOWN','FAILED'));
alter table videos add column ai_error varchar(64);

-- A legacy placeholder cannot tell us whether the model was offline.
-- Do not infer outages or change the publication state of existing media.
update videos set ai_status = case
    when coalesce(trim(category), '') in ('', 'Другое') or ai_confidence < 0.45 then 'UNKNOWN'
    else 'READY'
end where ai_confidence is not null or category_source = 'AI';
