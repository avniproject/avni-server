-- avni-server#1140. The notice's building elements and the organisation's own personal data items.
-- V1_426: V1_425 is avni-server#1144 (notice versions and published notices).
--
-- A version's purposes, their form links and its recipients are rows of their own, each under one version. A
-- purpose's and a recipient's uuid is its identity across versions: a clone copies it with the same uuid into the
-- new draft, so the uuid is unique per version, not per organisation, and the change check can match them.
-- Every element has a display order; the notice and the change check read them in that order, never by row id.

alter table consent_notice_version
    add column domain              varchar(100),
    add column heading_code        varchar(100),
    add column retention_count     integer
        constraint consent_notice_version_retention_count check (retention_count > 0),
    add column retention_unit      varchar(50),
    add column retention_trigger   varchar(50),
    add column withdrawal_channels jsonb not null default '[]'::jsonb,
    add column withdrawal_effect   varchar(100),
    add column reply_days          integer
        constraint consent_notice_version_reply_days check (reply_days between 1 and 90);

create table consent_personal_data_item
(
    id                      serial primary key,
    uuid                    varchar(255)                not null,
    organisation_id         integer                     not null references organisation (id),
    name                    varchar(255)                not null,
    group_code              varchar(100)                not null,
    is_sensitive            boolean                     not null default false,
    translations            jsonb                       not null default '{}'::jsonb,
    is_voided               boolean                     not null default false,
    created_by_id           bigint                      not null references users (id),
    last_modified_by_id     bigint                      not null references users (id),
    created_date_time       timestamp(3) with time zone not null,
    last_modified_date_time timestamp(3) with time zone not null,
    version                 integer                     not null default 0,
    constraint consent_personal_data_item_uuid_org unique (uuid, organisation_id)
);
-- A voided item's name is free to use again.
create unique index consent_personal_data_item_name
    on consent_personal_data_item (organisation_id, lower(name)) where is_voided = false;

create table consent_notice_purpose
(
    id                        serial primary key,
    uuid                      varchar(255)                not null,
    organisation_id           integer                     not null references organisation (id),
    consent_notice_version_id integer                     not null references consent_notice_version (id),
    name                      varchar(255),
    category_code             varchar(100),
    detail                    varchar(160),
    display_order             integer                     not null default 0,
    data_item_codes           jsonb                       not null default '[]'::jsonb,
    org_data_item_uuids       jsonb                       not null default '[]'::jsonb,
    tag_codes                 jsonb                       not null default '[]'::jsonb,
    translations              jsonb                       not null default '{}'::jsonb,
    is_voided                 boolean                     not null default false,
    created_by_id             bigint                      not null references users (id),
    last_modified_by_id       bigint                      not null references users (id),
    created_date_time         timestamp(3) with time zone not null,
    last_modified_date_time   timestamp(3) with time zone not null,
    version                   integer                     not null default 0,
    constraint consent_notice_purpose_version_uuid unique (consent_notice_version_id, uuid),
    -- The target of the links' composite key, so a link is always under its purpose's version.
    constraint consent_notice_purpose_id_version unique (id, consent_notice_version_id)
);

create table consent_notice_purpose_link
(
    id                        serial primary key,
    uuid                      varchar(255)                not null,
    organisation_id           integer                     not null references organisation (id),
    consent_notice_version_id integer                     not null references consent_notice_version (id),
    purpose_id                integer                     not null,
    subject_type_id           integer references subject_type (id),
    program_id                integer references program (id),
    encounter_type_id         integer references encounter_type (id),
    display_order             integer                     not null default 0,
    is_voided                 boolean                     not null default false,
    created_by_id             bigint                      not null references users (id),
    last_modified_by_id       bigint                      not null references users (id),
    created_date_time         timestamp(3) with time zone not null,
    last_modified_date_time   timestamp(3) with time zone not null,
    version                   integer                     not null default 0,
    constraint consent_notice_purpose_link_uuid_org unique (uuid, organisation_id),
    constraint consent_notice_purpose_link_one_target
        check (num_nonnulls(subject_type_id, program_id, encounter_type_id) = 1),
    -- A link can't sit under a draft while pointing at a published version's purpose, which would let a draft
    -- change what a published notice covers.
    constraint consent_notice_purpose_link_purpose foreign key (purpose_id, consent_notice_version_id)
        references consent_notice_purpose (id, consent_notice_version_id)
);

create table consent_notice_recipient
(
    id                        serial primary key,
    uuid                      varchar(255)                not null,
    organisation_id           integer                     not null references organisation (id),
    consent_notice_version_id integer                     not null references consent_notice_version (id),
    type_code                 varchar(100)                not null,
    names                     text,
    purpose_uuids             jsonb                       not null default '[]'::jsonb,
    display_order             integer                     not null default 0,
    translations              jsonb                       not null default '{}'::jsonb,
    is_voided                 boolean                     not null default false,
    created_by_id             bigint                      not null references users (id),
    last_modified_by_id       bigint                      not null references users (id),
    created_date_time         timestamp(3) with time zone not null,
    last_modified_date_time   timestamp(3) with time zone not null,
    version                   integer                     not null default 0,
    constraint consent_notice_recipient_version_uuid unique (consent_notice_version_id, uuid)
);

create index consent_notice_purpose_version on consent_notice_purpose (consent_notice_version_id);
create index consent_notice_purpose_link_version on consent_notice_purpose_link (consent_notice_version_id);
create index consent_notice_purpose_link_purpose on consent_notice_purpose_link (purpose_id);
create index consent_notice_recipient_version on consent_notice_recipient (consent_notice_version_id);

-- A published version's parts never change. A clone inserts into a new draft, so it passes. Deletes are not
-- guarded: no application path deletes these rows, and the organisation reset must.
create or replace function consent_notice_element_refuse_published_change() returns trigger as
$$
begin
    if exists (select 1
               from consent_notice_version v
               where v.status = 'published'
                 and (v.id = new.consent_notice_version_id
                   or (tg_op = 'UPDATE' and v.id = old.consent_notice_version_id))) then
        raise exception 'The parts of a published consent notice version can''t be changed'
            using errcode = 'check_violation';
    end if;
    return new;
end
$$ language plpgsql;

create trigger consent_notice_purpose_freeze
    before insert or update
    on consent_notice_purpose
    for each row
execute function consent_notice_element_refuse_published_change();

create trigger consent_notice_purpose_link_freeze
    before insert or update
    on consent_notice_purpose_link
    for each row
execute function consent_notice_element_refuse_published_change();

create trigger consent_notice_recipient_freeze
    before insert or update
    on consent_notice_recipient
    for each row
execute function consent_notice_element_refuse_published_change();

select enable_rls_on_tx_table('consent_personal_data_item');
select enable_rls_on_tx_table('consent_notice_purpose');
select enable_rls_on_tx_table('consent_notice_purpose_link');
select enable_rls_on_tx_table('consent_notice_recipient');

SELECT grant_all_on_table(a.rolname, 'consent_personal_data_item')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');

SELECT grant_all_on_table(a.rolname, 'consent_notice_purpose')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');

SELECT grant_all_on_table(a.rolname, 'consent_notice_purpose_link')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');

SELECT grant_all_on_table(a.rolname, 'consent_notice_recipient')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');
