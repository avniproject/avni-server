-- grant_all_on_table grants a new table's own sequences, not every sequence in public.
--
-- Each table migration calls grant_all_on_table once for every organisation login. Granting all sequences in
-- public on each call rewrote the access list of every sequence. On prerelease V1_411 and V1_412 took 4.5 and 6.7
-- minutes for one table each, and V1_413 (seven tables) was cut off after two hours, so the server never started.
-- A login gets every existing sequence once, when create_db_user grants it everything (grant_all_on_all), so a new
-- table only needs to add its own: those its columns own (serial, identity) and those its column defaults draw from.
--
-- Numbered before V1_411 so that every table migration in the same deploy uses it: Flyway runs every pending
-- versioned migration before any repeatable one. R__Functions then replaces it with the same body.
-- 19.0 carries the grant_all_on_table change as V1_424_1. Running both is harmless.
--
-- revoke_write_on_account_tables, which grant_all_on_table calls, now leaves a login alone when it is already
-- read-only on the two account tables.

CREATE OR REPLACE FUNCTION revoke_write_on_account_tables(rolename text)
    RETURNS text AS
$body$
BEGIN
    -- Callers pass every role openchs is a member of, openchs included, and on RDS openchs is not a superuser:
    -- never narrow the tables' owner (or anything that acts as it), or Avni loses write on its own account tables.
    IF pg_has_role(rolename, (SELECT relowner FROM pg_class WHERE oid = 'public.account_admin'::regclass), 'USAGE')
        OR pg_has_role(rolename, (SELECT relowner FROM pg_class WHERE oid = 'public.account'::regclass), 'USAGE')
        OR (SELECT rolsuper FROM pg_roles WHERE rolname = rolename) THEN
        RETURN 'skipped owner ' || quote_ident(rolename);
    END IF;
    -- Already read-only: nothing to change. Every new table calls this once per login, and each REVOKE and GRANT
    -- rewrites the two tables' whole access list, slower on every pass of one migration (V1_413 has seven tables).
    IF NOT EXISTS (SELECT 1
                   FROM (VALUES ('public.account_admin'), ('public.account')) AS t(name)
                   WHERE NOT has_table_privilege(rolename, t.name, 'SELECT')
                      OR has_table_privilege(rolename, t.name, 'SELECT WITH GRANT OPTION, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER')
                      OR has_any_column_privilege(rolename, t.name, 'INSERT, UPDATE, REFERENCES')) THEN
        RETURN 'account and account_admin already read-only for ' || quote_ident(rolename);
    END IF;
    EXECUTE format('REVOKE ALL ON TABLE public.account_admin, public.account FROM %I', rolename);
    EXECUTE format('GRANT SELECT ON TABLE public.account_admin, public.account TO %I', rolename);
    RETURN 'account and account_admin read-only for ' || quote_ident(rolename);
END;
$body$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION grant_all_on_table(rolename text, tablename text)
    RETURNS text AS
$body$
DECLARE
    sequences text;
BEGIN
    EXECUTE (SELECT 'GRANT SELECT, INSERT, UPDATE, DELETE, REFERENCES ON TABLE '
                        || tablename
                        || ' TO ' || quote_ident(rolename));

    PERFORM revoke_write_on_account_tables(rolename);

    EXECUTE (SELECT 'GRANT SELECT ON '
                        || tablename
                        || ' TO ' || quote_ident(rolename));

    -- USAGE and SELECT number new records; UPDATE would let the login reset a counter every organisation shares.
    SELECT string_agg(seq::regclass::text, ', ')
    INTO sequences
    FROM (SELECT d.objid AS seq
          FROM pg_depend d
          WHERE d.classid = 'pg_class'::regclass
            AND d.refclassid = 'pg_class'::regclass
            AND d.refobjid = tablename::regclass
            AND d.deptype IN ('a', 'i')
          UNION
          SELECT d.refobjid
          FROM pg_attrdef ad
                   JOIN pg_depend d ON d.classid = 'pg_attrdef'::regclass AND d.objid = ad.oid
                                       AND d.refclassid = 'pg_class'::regclass
          WHERE ad.adrelid = tablename::regclass) owned
             JOIN pg_class s ON s.oid = owned.seq AND s.relkind = 'S';
    IF sequences IS NOT NULL THEN
        EXECUTE 'GRANT USAGE, SELECT ON SEQUENCE ' || sequences || ' TO ' || quote_ident(rolename);
    END IF;
    RETURN 'ALL PERMISSIONS GRANTED TO ' || quote_ident(rolename);
END;
$body$ LANGUAGE plpgsql;
