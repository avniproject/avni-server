-- avni-server#1146. A person's consents and withdrawals, one row per record a phone saved.
--
-- A record is never edited: a later consent or withdrawal decides the person's status, and the apps work it out.
-- Only the columns copied from the person change after insert (address, sync concept values, sync disabled), so the
-- records follow the person when they move, together with the audit columns, and is_voided from false to true when
-- the person's address is voided.
--
-- saved_date_time is the phone's clock when the record was saved. It orders two records with the same entered date
-- from different phones; created_date_time and received_date_time cannot, because a phone may sync hours later.
--
-- No check constraint on the signer and guardian codes: a phone value outside the list would stop its sync.

create table consent
(
    id                          serial primary key,
    uuid                        varchar(255)                not null,
    organisation_id             integer                     not null references organisation (id),
    individual_id               integer                     not null references individual (id),
    published_consent_notice_id integer                     not null references published_consent_notice (id),
    notice_language             varchar(20),
    consent_date                date                        not null,
    signer                      varchar(50),
    guardian_name               text,
    guardian_relationship       text,
    guardian_phone              text,
    guardian_identified_by      varchar(50),
    guardian_identified_by_note text,
    guardianship_basis          varchar(50),
    review_flagged              boolean,
    field_worker_confirmed      boolean,
    saved_date_time             timestamp(3) with time zone not null,
    received_date_time          timestamp(3) with time zone not null default now(),
    source                      text                        not null default 'app'
        constraint consent_source check (source in ('app', 'web', 'paper', 'api', 'upload')),
    observations                jsonb                       not null default '{}'::jsonb,
    address_id                  bigint,
    sync_concept_1_value        text,
    sync_concept_2_value        text,
    sync_disabled               boolean                     not null default false,
    sync_disabled_date_time     timestamp(3) with time zone,
    is_voided                   boolean                     not null default false,
    created_by_id               bigint                      not null references users (id),
    last_modified_by_id         bigint                      not null references users (id),
    created_date_time           timestamp(3) with time zone not null,
    last_modified_date_time     timestamp(3) with time zone not null,
    version                     integer                     not null default 0,
    constraint consent_uuid_org unique (uuid, organisation_id)
);

create table consent_withdrawal
(
    id                          serial primary key,
    uuid                        varchar(255)                not null,
    organisation_id             integer                     not null references organisation (id),
    individual_id               integer                     not null references individual (id),
    -- Empty for a direct withdrawal.
    consent_id                  integer references consent (id),
    -- Empty when the phone had no notice.
    published_consent_notice_id integer references published_consent_notice (id),
    notice_language             varchar(20),
    withdrawal_date             date                        not null,
    requested_by                text,
    method                      text,
    reason                      text,
    saved_date_time             timestamp(3) with time zone not null,
    received_date_time          timestamp(3) with time zone not null default now(),
    source                      text                        not null default 'app'
        constraint consent_withdrawal_source check (source in ('app', 'web', 'paper', 'api', 'upload')),
    observations                jsonb                       not null default '{}'::jsonb,
    address_id                  bigint,
    sync_concept_1_value        text,
    sync_concept_2_value        text,
    sync_disabled               boolean                     not null default false,
    sync_disabled_date_time     timestamp(3) with time zone,
    is_voided                   boolean                     not null default false,
    created_by_id               bigint                      not null references users (id),
    last_modified_by_id         bigint                      not null references users (id),
    created_date_time           timestamp(3) with time zone not null,
    last_modified_date_time     timestamp(3) with time zone not null,
    version                     integer                     not null default 0,
    constraint consent_withdrawal_uuid_org unique (uuid, organisation_id)
);

create index consent_individual on consent (individual_id);
create index consent_org_last_modified on consent (organisation_id, last_modified_date_time, id);
create index consent_address on consent (address_id);
-- The phone's pull reads by place and change time.
create index consent_address_last_modified on consent (address_id, last_modified_date_time);
create index consent_published_notice on consent (published_consent_notice_id);

create index consent_withdrawal_individual on consent_withdrawal (individual_id);
create index consent_withdrawal_org_last_modified on consent_withdrawal (organisation_id, last_modified_date_time, id);
create index consent_withdrawal_address on consent_withdrawal (address_id);
create index consent_withdrawal_address_last_modified on consent_withdrawal (address_id, last_modified_date_time);
create index consent_withdrawal_consent on consent_withdrawal (consent_id);

-- The freeze. Only the columns that follow the person and the audit columns change; is_voided only from false to
-- true. Deletes stay open for the organisation reset.
create or replace function consent_record_refuse_change() returns trigger as
$$
declare
    following_the_person text[] := array ['address_id', 'sync_concept_1_value', 'sync_concept_2_value', 'sync_disabled',
        'sync_disabled_date_time', 'is_voided', 'last_modified_date_time', 'last_modified_by_id', 'version'];
begin
    if (to_jsonb(new) - following_the_person) = (to_jsonb(old) - following_the_person)
        and not (old.is_voided and not new.is_voided) then
        return new;
    end if;
    raise exception '% % can''t be changed', tg_table_name, old.uuid
        using errcode = 'check_violation';
end
$$ language plpgsql;

create trigger consent_freeze
    before update
    on consent
    for each row
execute function consent_record_refuse_change();

create trigger consent_withdrawal_freeze
    before update
    on consent_withdrawal
    for each row
execute function consent_record_refuse_change();

select enable_rls_on_tx_table('consent');
select enable_rls_on_tx_table('consent_withdrawal');

SELECT grant_all_on_table(a.rolname, 'consent')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');

SELECT grant_all_on_table(a.rolname, 'consent_withdrawal')
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');
