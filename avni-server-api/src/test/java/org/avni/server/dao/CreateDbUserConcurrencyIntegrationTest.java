package org.avni.server.dao;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

/**
 * avni-server#1133. The ETL calls create_db_user for every organisation inside a transaction that stays open while
 * it migrates that organisation's schema. Its grants leave every public table's catalog row updated but uncommitted
 * until then. A second create_db_user (an admin creating an organisation) waited on those rows and failed with
 * "tuple concurrently updated" when the ETL committed. It must wait and then succeed.
 *
 * The first login is committed, because only a commit provokes the failure, so both probe roles are dropped at the end.
 */
public class CreateDbUserConcurrencyIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String FIRST_ROLE = "concurrency_probe_a";
    private static final String SECOND_ROLE = "concurrency_probe_b";

    @Autowired
    private DataSource dataSource;

    @Test
    public void aSecondCreateDbUserWaitsForTheFirstToCommitAndThenSucceeds() throws Exception {
        JdbcTemplate monitor = new JdbcTemplate(dataSource);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Connection first = null;
        Connection second = null;
        Statement secondStatement = null;
        Future<?> secondCall = null;
        try {
            first = dataSource.getConnection();
            first.setAutoCommit(false);
            try (Statement statement = first.createStatement()) {
                statement.execute("select create_db_user('" + FIRST_ROLE + "', 'password')");
            }

            second = dataSource.getConnection();
            second.setAutoCommit(false);
            int secondPid = backendPid(second);
            secondStatement = second.createStatement();
            Statement statementForThread = secondStatement;
            secondCall = executor.submit(() -> {
                statementForThread.execute("select create_db_user('" + SECOND_ROLE + "', 'password')");
                return null;
            });

            String waitEvent = waitUntilBlocked(monitor, secondPid);
            assertFalse("the second call must still be waiting on the first", secondCall.isDone());

            first.commit();
            secondCall.get(60, TimeUnit.SECONDS);

            assertEquals("the second call must wait on the create_db_user lock, not on the catalog rows", "advisory", waitEvent);
        } finally {
            if (first != null) {
                Connection toRelease = first;
                quietly(toRelease::rollback);
                // The pool hands connections back as they are returned, so restore autocommit for the next test.
                quietly(() -> toRelease.setAutoCommit(true));
                quietly(toRelease::close);
            }
            if (secondCall != null && !secondCall.isDone()) {
                Statement toCancel = secondStatement;
                quietly(toCancel::cancel);
                try {
                    secondCall.get(30, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            }
            executor.shutdownNow();
            if (second != null) {
                Connection toRelease = second;
                quietly(toRelease::rollback);
                quietly(() -> toRelease.setAutoCommit(true));
                quietly(toRelease::close);
            }
            // Cleanup must not hide the assertion that failed.
            quietly(() -> dropIfExists(monitor, FIRST_ROLE));
            quietly(() -> dropIfExists(monitor, SECOND_ROLE));
        }
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             var resultSet = statement.executeQuery("select pg_backend_pid()")) {
            resultSet.next();
            return resultSet.getInt(1);
        }
    }

    private static String waitUntilBlocked(JdbcTemplate monitor, int pid) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            List<Map<String, Object>> rows = monitor.queryForList(
                    "select wait_event_type, wait_event from pg_stat_activity where pid = ?", pid);
            if (!rows.isEmpty() && "Lock".equals(rows.get(0).get("wait_event_type"))) {
                return (String) rows.get(0).get("wait_event");
            }
            Thread.sleep(100);
        }
        fail("the second create_db_user never waited on a lock, so the test did not provoke the collision");
        return null;
    }

    private static void dropIfExists(JdbcTemplate monitor, String role) {
        Integer exists = monitor.queryForObject("select count(*) from pg_roles where rolname = ?", Integer.class, role);
        if (exists != null && exists > 0) {
            monitor.execute("drop owned by " + role);
            monitor.execute("drop role " + role);
        }
    }

    private interface SqlAction {
        void run() throws SQLException;
    }

    private static void quietly(SqlAction action) {
        try {
            action.run();
        } catch (SQLException | RuntimeException ignored) {
        }
    }
}
