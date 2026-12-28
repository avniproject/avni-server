package org.avni.server.dao;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Task 86 follow-up. An organisation login must not hold TRIGGER or TRUNCATE on the shared public tables:
 * a trigger it attaches runs as whoever writes to the table (openchs, across every organisation), and
 * TRUNCATE ignores row level security. It must not write account or account_admin either, since a row in
 * account_admin makes a user an Avni super admin. It keeps read and write on its own rows.
 *
 * Everything runs in one transaction that is rolled back, so the probe roles never outlive the test.
 */
public class OrgLoginTablePrivilegesTest extends AbstractControllerIntegrationTest {
    private static final String NEW_ROLE = "privileges_probe_new";
    private static final String OLD_ROLE = "privileges_probe_old";
    private static final String OWNER_ROLE = "privileges_probe_owner";
    private static final String MIGRATION = "db/migration/V1_410_1__revoke_trigger_truncate_from_org_logins.sql";
    private static final String SEQUENCE_MIGRATION = "db/migration/V1_410_2__revoke_sequence_update_from_org_logins.sql";

    @Autowired
    private DataSource dataSource;

    @Test
    public void newOrgLoginGetsReadWriteButNoTriggerTruncateOrAccountWrites() {
        inRolledBackTransaction(statement -> {
            statement.execute("select create_db_user('" + NEW_ROLE + "', 'password')");
            assertOrgLoginNarrowed(statement, NEW_ROLE);
            assertSequencesNarrowed(statement, NEW_ROLE);
        });
    }

    @Test
    public void sequenceMigrationNarrowsAnOrgLoginCreatedWithTheOldGrantsAndIsIdempotent() throws Exception {
        String migration = new String(new ClassPathResource(SEQUENCE_MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        inRolledBackTransaction(statement -> {
            statement.execute("select create_db_user('" + OLD_ROLE + "', 'password')");
            // What the grant helpers gave before this change.
            statement.execute("grant all on all sequences in schema public to " + OLD_ROLE);
            statement.execute("grant update on sequence public.individual_id_seq to public");
            assertTrue(sequencePrivilege(statement, OLD_ROLE, "public.individual_id_seq", "UPDATE"));

            statement.execute(migration);
            assertSequencesNarrowed(statement, OLD_ROLE);
            assertEquals("the owner must keep UPDATE on individual_id_seq", 1, count(statement,
                    "select count(*) from pg_class c, aclexplode(c.relacl) a where c.oid = 'public.individual_id_seq'::regclass" +
                            " and a.grantee = c.relowner and a.privilege_type = 'UPDATE'"));

            statement.execute(migration);
            assertSequencesNarrowed(statement, OLD_ROLE);
        });
    }

    /**
     * Flyway runs every pending versioned migration before R__Functions, so a migration after V1_410_2 in the
     * same deploy calls whatever grant helper the database holds. V1_410_2 must leave the new helper in place.
     */
    @Test
    public void aLaterMigrationInTheSameDeployDoesNotGrantSequenceUpdateBack() throws Exception {
        String migration = new String(new ClassPathResource(SEQUENCE_MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        inRolledBackTransaction(statement -> {
            statement.execute("select create_db_user('" + OLD_ROLE + "', 'password')");
            // The helper as production holds it before this release.
            statement.execute("create or replace function grant_all_on_table(rolename text, tablename text) returns text as $f$" +
                    " begin execute 'GRANT ALL ON TABLE ' || tablename || ' TO ' || quote_ident(rolename);" +
                    " execute 'GRANT ALL ON ALL SEQUENCES IN SCHEMA public TO ' || quote_ident(rolename);" +
                    " return 'old'; end $f$ language plpgsql");

            statement.execute(migration);
            // A later migration adding a table, in the usual pattern.
            statement.execute("select grant_all_on_table(a.rolname, 'individual') from pg_roles a where pg_has_role('openchs', a.oid, 'member')");

            assertSequencesNarrowed(statement, OLD_ROLE);
            assertFalse(OLD_ROLE + " must not hold TRIGGER on individual", privilege(statement, OLD_ROLE, "public.individual", "TRIGGER"));
        });
    }

    private void assertSequencesNarrowed(Statement statement, String role) throws SQLException {
        assertTrue(role + " must keep USAGE on individual_id_seq", sequencePrivilege(statement, role, "public.individual_id_seq", "USAGE"));
        assertTrue(role + " must keep SELECT on individual_id_seq", sequencePrivilege(statement, role, "public.individual_id_seq", "SELECT"));
        assertEquals(role + " must hold UPDATE on no public sequence", 0, count(statement,
                "select count(*) from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind = 'S'" +
                        " and case when c.relkind = 'S' then has_sequence_privilege('" + role + "', c.oid, 'UPDATE') else false end"));
    }

    private boolean sequencePrivilege(Statement statement, String role, String sequence, String privilege) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "select has_sequence_privilege('" + role + "', '" + sequence + "', '" + privilege + "')")) {
            rs.next();
            return rs.getBoolean(1);
        }
    }

    @Test
    public void migrationNarrowsAnOrgLoginCreatedWithTheOldGrantsAndIsIdempotent() throws Exception {
        String migration = new String(new ClassPathResource(MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        inRolledBackTransaction(statement -> {
            statement.execute("select create_db_user('" + OLD_ROLE + "', 'password')");
            // What create_db_user granted before this change.
            statement.execute("grant all on all tables in schema public to " + OLD_ROLE);
            statement.execute("grant trigger, truncate on table public.individual to public");
            assertTrue(privilege(statement, OLD_ROLE, "public.individual", "TRIGGER"));
            assertTrue(privilege(statement, OLD_ROLE, "public.account_admin", "INSERT"));

            statement.execute(migration);
            assertOrgLoginNarrowed(statement, OLD_ROLE);
            assertFalse("PUBLIC must lose TRIGGER", publicHolds(statement, "public.individual", "TRIGGER"));

            statement.execute(migration);
            assertOrgLoginNarrowed(statement, OLD_ROLE);
        });
    }

    /**
     * On RDS openchs owns the tables but is not a superuser, and every migration calls grant_all_on_table for
     * each role openchs is a member of, openchs included. The owner must keep write on the account tables.
     */
    @Test
    public void grantAllOnTableRunByANonSuperuserOwnerKeepsTheOwnersWriteOnAccountTables() {
        inRolledBackTransaction(statement -> {
            statement.execute("create role " + OWNER_ROLE + " nosuperuser inherit");
            statement.execute("select create_db_user('" + NEW_ROLE + "', 'password')");
            statement.execute("grant " + NEW_ROLE + " to " + OWNER_ROLE);
            statement.execute("alter table public.account owner to " + OWNER_ROLE);
            statement.execute("alter table public.account_admin owner to " + OWNER_ROLE);
            statement.execute("grant all on all sequences in schema public to " + OWNER_ROLE + " with grant option");
            statement.execute("set local role " + OWNER_ROLE);
            statement.execute("select grant_all_on_table(a.rolname, 'account_admin') from pg_roles a" +
                    " where pg_has_role(current_user, a.oid, 'member')");
            statement.execute("select grant_all_on_table(a.rolname, 'account') from pg_roles a" +
                    " where pg_has_role(current_user, a.oid, 'member')");
            statement.execute("reset role");

            for (String table : new String[]{"public.account_admin", "public.account"}) {
                for (String p : new String[]{"INSERT", "UPDATE", "DELETE"}) {
                    assertTrue("owner must keep " + p + " on " + table, privilege(statement, OWNER_ROLE, table, p));
                    assertFalse(NEW_ROLE + " must not hold " + p + " on " + table, privilege(statement, NEW_ROLE, table, p));
                }
                assertFalse(NEW_ROLE + " must not hold TRIGGER on " + table, privilege(statement, NEW_ROLE, table, "TRIGGER"));
            }
        });
    }

    private void assertOrgLoginNarrowed(Statement statement, String role) throws SQLException {
        for (String p : new String[]{"SELECT", "INSERT", "UPDATE", "DELETE"}) {
            assertTrue(role + " must keep " + p + " on individual", privilege(statement, role, "public.individual", p));
        }
        assertFalse(role + " must not hold TRIGGER on individual", privilege(statement, role, "public.individual", "TRIGGER"));
        assertFalse(role + " must not hold TRUNCATE on individual", privilege(statement, role, "public.individual", "TRUNCATE"));
        assertTrue(role + " must keep SELECT on account_admin", privilege(statement, role, "public.account_admin", "SELECT"));
        for (String table : new String[]{"public.account_admin", "public.account"}) {
            for (String p : new String[]{"INSERT", "UPDATE", "DELETE", "TRUNCATE", "TRIGGER"}) {
                assertFalse(role + " must not hold " + p + " on " + table, privilege(statement, role, table, p));
            }
        }
        assertEquals(role + " must hold TRIGGER on no public table", 0, count(statement,
                "select count(*) from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p', 'v')" +
                        " and has_table_privilege('" + role + "', c.oid, 'TRIGGER')"));
    }

    private boolean privilege(Statement statement, String role, String table, String privilege) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "select has_table_privilege('" + role + "', '" + table + "', '" + privilege + "')")) {
            rs.next();
            return rs.getBoolean(1);
        }
    }

    private boolean publicHolds(Statement statement, String table, String privilege) throws SQLException {
        return count(statement, "select count(*) from aclexplode((select relacl from pg_class where oid = '" + table +
                "'::regclass)) a where a.grantee = 0 and a.privilege_type = '" + privilege + "'") > 0;
    }

    private long count(Statement statement, String sql) throws SQLException {
        try (ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private interface StatementWork {
        void run(Statement statement) throws SQLException;
    }

    private void inRolledBackTransaction(StatementWork work) {
        new JdbcTemplate(dataSource).execute((ConnectionCallback<Void>) connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                work.run(statement);
            } finally {
                connection.rollback();
                connection.setAutoCommit(autoCommit);
            }
            return null;
        });
    }

    private static final String OWN_SEQUENCES_MIGRATION = "db/migration/V1_410_3__grant_org_logins_only_a_new_tables_own_sequences.sql";

    /**
     * grant_all_on_table runs once per organisation login for every new table, so it grants only that table's own
     * sequences. Granting every sequence in public each time took over eight seconds per login on staging, which
     * stalled a deploy for hours. A login gets every existing sequence once, from create_db_user.
     */
    @Test
    public void grantAllOnTableGrantsOnlyTheTablesOwnSequences() throws Exception {
        String migration = new String(new ClassPathResource(OWN_SEQUENCES_MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        inRolledBackTransaction(statement -> {
            statement.execute("select create_db_user('" + NEW_ROLE + "', 'password')");
            statement.execute("create sequence public.probe_unrelated_seq");
            statement.execute("create sequence public.probe_default_seq");
            statement.execute("create table public.probe_serial (id serial primary key, number int default nextval('public.probe_default_seq'))");
            statement.execute("create table public.probe_identity (id int generated always as identity primary key)");
            statement.execute("create table public.probe_no_sequence (uuid text primary key)");

            for (String helper : new String[]{"as R__Functions defines it", "as V1_410_3 defines it"}) {
                if (helper.endsWith("V1_410_3 defines it")) statement.execute(migration);
                statement.execute("revoke all on sequence public.probe_serial_id_seq, public.probe_default_seq," +
                        " public.probe_identity_id_seq, public.probe_unrelated_seq from " + NEW_ROLE);
                statement.execute("select grant_all_on_table('" + NEW_ROLE + "', 'probe_serial')");
                statement.execute("select grant_all_on_table('" + NEW_ROLE + "', 'probe_identity')");
                statement.execute("select grant_all_on_table('" + NEW_ROLE + "', 'probe_no_sequence')");

                for (String sequence : new String[]{"public.probe_serial_id_seq", "public.probe_default_seq", "public.probe_identity_id_seq"}) {
                    assertTrue(helper + ": " + NEW_ROLE + " must get USAGE on " + sequence, sequencePrivilege(statement, NEW_ROLE, sequence, "USAGE"));
                    assertTrue(helper + ": " + NEW_ROLE + " must get SELECT on " + sequence, sequencePrivilege(statement, NEW_ROLE, sequence, "SELECT"));
                    assertFalse(helper + ": " + NEW_ROLE + " must not get UPDATE on " + sequence, sequencePrivilege(statement, NEW_ROLE, sequence, "UPDATE"));
                }
                assertFalse(helper + ": a table's grant must not reach a sequence the table does not use",
                        sequencePrivilege(statement, NEW_ROLE, "public.probe_unrelated_seq", "USAGE"));
                assertTrue(helper + ": " + NEW_ROLE + " must write probe_serial", privilege(statement, NEW_ROLE, "public.probe_serial", "INSERT"));
                assertFalse(helper + ": " + NEW_ROLE + " must not hold TRIGGER on probe_serial", privilege(statement, NEW_ROLE, "public.probe_serial", "TRIGGER"));
                assertSequencesNarrowed(statement, NEW_ROLE);
                assertOrgLoginNarrowed(statement, NEW_ROLE);
            }
        });
    }

    /**
     * revoke_write_on_account_tables skips a login that is already read-only. Any one privilege beyond SELECT,
     * or a missing SELECT, must still send it down the full path.
     */
    @Test
    public void accountTablesAreNarrowedWheneverALoginHoldsMoreOrLessThanRead() throws Exception {
        String migration = new String(new ClassPathResource(OWN_SEQUENCES_MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        inRolledBackTransaction(statement -> {
            statement.execute("select create_db_user('" + NEW_ROLE + "', 'password')");
            for (String helper : new String[]{"R__Functions", "V1_410_3"}) {
                if (helper.equals("V1_410_3")) statement.execute(migration);
                assertTrue(helper + ": a read-only login is left alone", narrowAccountTables(statement).contains("already read-only"));
                for (String table : new String[]{"public.account", "public.account_admin"}) {
                    for (String change : new String[]{"grant insert on %s to ", "grant update on %s to ", "grant delete on %s to ",
                            "grant truncate on %s to ", "grant references on %s to ", "grant trigger on %s to ",
                            "grant update (id) on %s to ", "grant insert (id) on %s to ", "revoke select on %s from "}) {
                        String sql = String.format(change, table) + NEW_ROLE;
                        statement.execute(sql);
                        assertFalse(helper + " must act after: " + sql, narrowAccountTables(statement).contains("already read-only"));
                        assertTrue(helper + " must leave it read-only after: " + sql, narrowAccountTables(statement).contains("already read-only"));
                        assertTrue(privilege(statement, NEW_ROLE, table, "SELECT"));
                        for (String write : new String[]{"INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER"})
                            assertFalse(helper + ": " + write + " left after: " + sql, privilege(statement, NEW_ROLE, table, write));
                        assertEquals(helper + ": column write left after: " + sql, 0, count(statement,
                                "select count(*) where has_any_column_privilege('" + NEW_ROLE + "', '" + table + "', 'INSERT, UPDATE, REFERENCES')"));
                    }
                    statement.execute("grant select on " + table + " to " + NEW_ROLE + " with grant option");
                    assertFalse(helper + ": a grant option must be removed", narrowAccountTables(statement).contains("already read-only"));
                }
            }
        });
    }

    private String narrowAccountTables(Statement statement) throws SQLException {
        try (ResultSet rs = statement.executeQuery("select revoke_write_on_account_tables('" + NEW_ROLE + "')")) {
            rs.next();
            return rs.getString(1);
        }
    }
}
