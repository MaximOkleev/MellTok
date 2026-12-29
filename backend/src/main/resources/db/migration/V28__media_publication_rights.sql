alter table videos add column source_author varchar(255);
alter table videos add column publication_rights varchar(16);
alter table videos add constraint ck_publication_rights check (
    publication_rights is null or publication_rights in ('UNKNOWN','AUTHORIZED')
);
alter table videos add constraint ck_publication_rights_active check (
    publication_rights is null or status <> 'ACTIVE' or publication_rights = 'AUTHORIZED'
);
