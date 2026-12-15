-- avni-server#1139. Avni's notice wording: versioned template sets, shared by every organisation.
-- V1_423 because the abdm line already holds V1_411 to V1_422.
--
-- A set is a draft until a super admin releases it; a released set, and every language row of it, never
-- changes again, so a published notice keeps the words it was published with. The service refuses such a
-- change with a clear message; the trigger below is the backstop for every other route.
--
-- Both tables are shared like platform_translation: no organisation_id and no row level security.
-- Organisation logins read them and nothing else.

create table consent_template_set
(
    id                      serial primary key,
    uuid                    varchar(255)                not null unique,
    name                    varchar(255)                not null unique,
    status                  varchar(20)                 not null default 'draft'
        constraint consent_template_set_status check (status in ('draft', 'released')),
    released_date_time      timestamp(3) with time zone,
    structure               jsonb                       not null default '{}'::jsonb,
    is_voided               boolean                     not null default false,
    created_by_id           bigint                      not null references users (id),
    last_modified_by_id     bigint                      not null references users (id),
    created_date_time       timestamp(3) with time zone not null,
    last_modified_date_time timestamp(3) with time zone not null,
    version                 integer                     not null default 0,
    constraint consent_template_set_released_has_date check (status = 'draft' or released_date_time is not null)
);

create table consent_template_set_language
(
    id                      serial primary key,
    uuid                    varchar(255)                not null unique,
    template_set_id         integer                     not null references consent_template_set (id),
    locale                  varchar(20)                 not null,
    content                 jsonb                       not null default '{}'::jsonb,
    is_voided               boolean                     not null default false,
    created_by_id           bigint                      not null references users (id),
    last_modified_by_id     bigint                      not null references users (id),
    created_date_time       timestamp(3) with time zone not null,
    last_modified_date_time timestamp(3) with time zone not null,
    version                 integer                     not null default 0,
    constraint consent_template_set_language_set_locale unique (template_set_id, locale)
);

-- The lock. A released set refuses UPDATE and DELETE; a released set's language rows refuse INSERT, UPDATE
-- and DELETE (a released set can't gain a language either). Releasing itself is an UPDATE of a draft row,
-- so it passes.
create or replace function consent_template_set_refuse_released_change() returns trigger as
$$
begin
    if old.status = 'released' then
        raise exception 'Consent template set % is released and can''t be changed', old.name
            using errcode = 'check_violation';
    end if;
    return case when tg_op = 'DELETE' then old else new end;
end
$$ language plpgsql;

create or replace function consent_template_set_language_refuse_released_change() returns trigger as
$$
declare
    set_ids integer[];
    released_name text;
begin
    set_ids := case tg_op
                   when 'INSERT' then array [new.template_set_id]
                   when 'DELETE' then array [old.template_set_id]
                   else array [old.template_set_id, new.template_set_id] end;
    -- Lock the set first, in its own statement and with no status filter, so a language change waits for a
    -- release in flight on the same set; the next statement then reads the committed status. (A status
    -- filter beside FOR SHARE would skip the row while its committed version still says draft.)
    perform 1 from consent_template_set where id = any (set_ids) order by id for share;
    select name into released_name
    from consent_template_set
    where id = any (set_ids)
      and status = 'released'
    limit 1;
    if released_name is not null then
        raise exception 'Consent template set % is released and its languages can''t be changed', released_name
            using errcode = 'check_violation';
    end if;
    return case when tg_op = 'DELETE' then old else new end;
end
$$ language plpgsql;

create trigger consent_template_set_lock
    before update or delete
    on consent_template_set
    for each row
execute function consent_template_set_refuse_released_change();

create trigger consent_template_set_language_lock
    before insert or update or delete
    on consent_template_set_language
    for each row
execute function consent_template_set_language_refuse_released_change();

-- Grants. New logins: grant_all_on_all (via create_db_user) and grant_all_on_table end by calling
-- revoke_write_on_account_tables, which now also leaves these two tables read-only. It is redefined here,
-- not only in R__Functions, because Flyway runs every pending versioned migration before any repeatable
-- one (see V1_410_2). R__Functions then replaces it with the same body.
CREATE OR REPLACE FUNCTION revoke_write_on_account_tables(rolename text)
    RETURNS text AS
$body$
BEGIN
    -- Callers pass every role openchs is a member of, openchs included, and on RDS openchs is not a superuser:
    -- never narrow the tables' owner (or anything that acts as it), or Avni loses write on its own tables.
    IF pg_has_role(rolename, (SELECT relowner FROM pg_class WHERE oid = 'public.account_admin'::regclass), 'USAGE')
        OR pg_has_role(rolename, (SELECT relowner FROM pg_class WHERE oid = 'public.account'::regclass), 'USAGE')
        OR pg_has_role(rolename, (SELECT relowner FROM pg_class WHERE oid = 'public.consent_template_set'::regclass), 'USAGE')
        OR pg_has_role(rolename, (SELECT relowner FROM pg_class WHERE oid = 'public.consent_template_set_language'::regclass), 'USAGE')
        OR (SELECT rolsuper FROM pg_roles WHERE rolname = rolename) THEN
        RETURN 'skipped owner ' || quote_ident(rolename);
    END IF;
    EXECUTE format('REVOKE ALL ON TABLE public.account_admin, public.account, public.consent_template_set, public.consent_template_set_language FROM %I', rolename);
    EXECUTE format('GRANT SELECT ON TABLE public.account_admin, public.account, public.consent_template_set, public.consent_template_set_language TO %I', rolename);
    RETURN 'account, account_admin and consent template sets read-only for ' || quote_ident(rolename);
END;
$body$ LANGUAGE plpgsql;

-- Existing logins: SELECT only, through the same helper (it skips the owner and superusers).
SELECT revoke_write_on_account_tables(a.rolname)
FROM pg_roles a
WHERE pg_has_role('openchs', a.oid, 'member');

-- PUBLIC counts for every login: it gets nothing on these tables.
REVOKE ALL ON TABLE public.consent_template_set, public.consent_template_set_language FROM PUBLIC;

-- notice.v1 is seeded here only once counsel has signed off its wording (avni-server#1139). Until then the
-- release ships with no set, and the first set arrives by import.
