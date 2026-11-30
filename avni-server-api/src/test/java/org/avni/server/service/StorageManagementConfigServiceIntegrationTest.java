package org.avni.server.service;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.domain.ValidationException;
import org.avni.server.web.contract.StorageManagementConfigContract;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class StorageManagementConfigServiceIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private StorageManagementConfigService storageManagementConfigService;

    @Test
    public void validate() {
        assertNull(storageManagementConfigService.validateQuery("select id from individual where id = 1"));
        assertNull(storageManagementConfigService.validateQuery("select id from encounter where id = 1"));
        assertNull(storageManagementConfigService.validateQuery("select id from encounter where name = 'foo'"));
        assertEquals("Query should return one column but returned 2 columns.",
                storageManagementConfigService.validateQuery("select id, first_name from individual where id = 1"));
        assertEquals("Query should return a column of type (bigint, integer, serial) but returned: varchar.",
                storageManagementConfigService.validateQuery("select first_name from individual where id = 1"));
        assertEquals("Query should return a column of type (bigint, integer, serial) but returned: varchar.",
                storageManagementConfigService.validateQuery("select first_name id from individual where id = 1"));
        assertEquals("ERROR: cannot execute UPDATE in a read-only transaction",
                storageManagementConfigService.validateQuery("update encounter set name = 'foo' where id = 1"));
        assertEquals("ERROR: cannot execute DROP TABLE in a read-only transaction",
                storageManagementConfigService.validateQuery("select id from individual where id = 1; DROP TABLE concept;"));
    }

    // The storage-management query is admin-supplied, and validation runs it against the database. A write smuggled
    // into it (directly, or stacked after a `reset role` to escape the organisation) must not execute. The read-only
    // transaction is the defence; it has to hold on the save path too, not only when validateQuery is called directly.
    @Test
    public void saveOrUpdateRejectsAWriteSmuggledIntoTheQuery() {
        StorageManagementConfigContract contract = new StorageManagementConfigContract();
        contract.setSqlQuery("reset role; delete from concept where id = 1; select id from individual");
        contract.setBatchSize(100);
        try {
            storageManagementConfigService.saveOrUpdate(contract);
            fail("a write smuggled into the storage-management query must be rejected by validation");
        } catch (ValidationException expected) {
            assertTrue("expected a read-only transaction error, got: " + expected.getMessage(),
                    expected.getMessage().toLowerCase().contains("read-only transaction"));
        }
        assertNull("nothing should have been persisted when validation fails",
                storageManagementConfigService.getStorageManagementConfig());
    }
}
