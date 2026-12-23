package org.avni.server.dao.accessControl;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.PrivilegeRepository;
import org.avni.server.domain.PrivilegeEntityType;
import org.avni.server.domain.accessControl.Privilege;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class ConsentNoticePrivilegeTest extends AbstractControllerIntegrationTest {
    private static final String MIGRATION = "db/migration/V1_424__add_edit_consent_notice_privilege.sql";

    @Autowired
    private PrivilegeRepository privilegeRepository;

    @Test
    public void editConsentNoticeIsNonTransaction() {
        Privilege privilege = privilegeRepository.findByType(PrivilegeType.EditConsentNotice);
        assertNotNull("No privilege row for EditConsentNotice - is V1_424 present?", privilege);
        assertEquals(PrivilegeEntityType.NonTransaction, privilege.getEntityType());
        assertEquals("Edit consent notice", privilege.getName());
    }

    @Test
    public void noGroupIsGrantedOnUpgrade() throws IOException {
        String statements = Arrays.stream(StreamUtils.copyToString(new ClassPathResource(MIGRATION).getInputStream(), StandardCharsets.UTF_8).split("\\R"))
                .filter(line -> !line.trim().startsWith("--"))
                .collect(Collectors.joining("\n"))
                .toLowerCase();

        assertTrue(statements.contains("insert into privilege"));
        assertFalse("V1_424 must not grant the privilege to any group", statements.contains("group_privilege"));
    }

    @Test
    public void adminCanEditConsentNoticeWithoutAGrant() {
        assertTrue(privilegeRepository.isAllowedForAdmin(PrivilegeType.EditConsentNotice));
    }
}
