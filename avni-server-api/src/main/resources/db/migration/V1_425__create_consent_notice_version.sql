-- avni-server#1144. Notice versions and the published notice.
--
-- A subject type's consent notice is kept as numbered versions. A draft can be edited; publishing it freezes it
-- for good and writes one published notice holding the final text per complete language, the organisation's
-- contact as it stood, and the version label. Exactly one published notice is live per subject type.
--
-- Both tables use the transaction access rule, so a child organisation never sees its parent's rows. The rule
-- still shows other members of an organisation group, so every read in the server also filters on the
-- organisation's own id.

create table consent_notice_version
(
    id                      serial primary key,
    uuid                    varchar(255)                not null,
    organisation_id         integer                     not null references organisation (id),
    subject_type_id         integer                     not null references subject_type (id),
    version_order           integer                     not null,
    version_label           varchar(255),
    status                  varchar(20)                 not null default 'draft'
        constraint consent_notice_version_status check (status in ('draft', 'published')),
    cloned_from_id          integer references consent_notice_version (id),
    template_set_id         integer                     not null references consent_template_set (id),
    is_voided               boolean                     not null default false,
    created_by_id           bigint                      not null references users (id),
    last_modified_by_id     bigint                      not null references users (id),
    created_date_time       timestamp(3) with time zone not null,
    last_modified_date_time timestamp(3) with time zone not null,
    version                 integer                     not null default 0,
    constraint consent_notice_version_uuid_org unique (uuid, organisation_id),
    constraint consent_notice_version_order_unique unique (organisation_id, subject_type_id, version_order)
);

create unique index consent_notice_version_one_draft
    on consent_notice_version (organisation_id, subject_type_id) where status = 'draft';
create index consent_notice_version_last_modified on consent_notice_version (last_modified_date_time);

create table published_consent_notice
(
    id                        serial primary key,
    uuid                      varchar(255)                not null,
    organisation_id           integer                     not null references organisation (id),
    subject_type_id           integer                     not null references subject_type (id),
    consent_notice_version_id integer                     not null unique references consent_notice_version (id),
    version_label             varchar(255)                not null,
    version_order             integer                     not null,
    status                    varchar(20)                 not null
        constraint published_consent_notice_status check (status in ('live', 'superseded')),
    documents                 jsonb                       not null,
    complete_languages        jsonb                       not null default '[]'::jsonb,
    contact_snapshot          jsonb,
    reconsent_required        boolean                     not null,
    template_set_id           integer                     not null references consent_template_set (id),
    published_date_time       timestamp(3) with time zone not null,
    is_voided                 boolean                     not null default false,
    created_by_id             bigint                      not null references users (id),
    last_modified_by_id       bigint                      not null references users (id),
    created_date_time         timestamp(3) with time zone not null,
    last_modified_date_time   timestamp(3) with time zone not null,
    version                   integer                     not null default 0,
    constraint published_consent_notice_uuid_org unique (uuid, organisation_id)
);

create unique index published_consent_notice_one_live
    on published_consent_notice (organisation_id, subject_type_id) where status = 'live';
create unique index published_consent_notice_label
    on published_consent_notice (organisation_id, subject_type_id, version_label);
-- The phone's sync reads by organisation and last-modified time (avni-server#1145).
create index published_consent_notice_org_last_modified
    on published_consent_notice (organisation_id, last_modified_date_time, id);

-- The freeze. A published notice changes only from live to superseded, together with its audit columns, so a
-- replaced notice reaches phones again. Nothing else, including a superseded notice going back to live.
create or replace function published_consent_notice_refuse_change() returns trigger as
$$
begin
    if old.status = 'live' and new.status = 'superseded'
        and (to_jsonb(new) - array ['status', 'last_modified_date_time', 'last_modified_by_id', 'version'])
            = (to_jsonb(old) - array ['status', 'last_modified_date_time', 'last_modified_by_id', 'version']) then
        return new;
    end if;
    raise exception 'Published consent notice % can''t be changed', old.version_label
        using errcode = 'check_violation';
end
$$ language plpgsql;

create trigger published_consent_notice_freeze
    before update
    on published_consent_notice
    for each row
execute function published_consent_notice_refuse_change();

-- A published version is never updated. Publishing itself is an update of a draft row, so it passes.
create or replace function consent_notice_version_refuse_published_change() returns trigger as
$$
begin
    if old.status = 'published' then
        raise exception 'Consent notice version % is published and can''t be changed', old.version_label
            using errcode = 'check_violation';
    end if;
    return new;
end
$$ language plpgsql;

create trigger consent_notice_version_freeze
    before update
    on consent_notice_version
    for each row
execute function consent_notice_version_refuse_published_change();

-- No delete trigger on either table: no application path deletes these rows, and the organisation reset must.

select enable_rls_on_tx_table('consent_notice_version');
select enable_rls_on_tx_table('published_consent_notice');

SELECT grant_all_on_table(a.rolname, 'consent_notice_version')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');

SELECT grant_all_on_table(a.rolname, 'published_consent_notice')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');
