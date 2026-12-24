-- grant_all_on_table grants a new table's own sequences, not every sequence in public.
--
-- Each table migration calls grant_all_on_table once for every organisation login. Granting all sequences in
-- public on each call rewrote the access list of every sequence, and on staging (576 logins, 126 sequences)
-- that took over 8 seconds per call: V1_425 to V1_427 grant 8 tables, so about 10 hours. A login gets every
-- existing sequence once, when create_db_user grants it everything (grant_all_on_all), so a new table only
-- needs to add its own: those its columns own (serial, identity) and those its column defaults draw from.
--
-- Defined here as well as in R__Functions because Flyway runs every pending versioned migration before any
-- repeatable one: V1_425 to V1_427 in the same deploy would otherwise call the slow helper. R__Functions then
-- replaces it with the same body.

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
