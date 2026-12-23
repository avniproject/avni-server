package org.avni.server.service;

import org.avni.server.dao.ChecklistDetailRepository;
import org.avni.server.dao.EncounterTypeRepository;
import org.avni.server.dao.OperationalSubjectTypeRepository;
import org.avni.server.dao.application.FormMappingRepository;
import org.avni.server.domain.SyncableItem;
import org.avni.server.domain.accessControl.GroupPrivileges;
import org.avni.server.domain.sync.SyncEntityName;
import org.avni.server.service.accessControl.GroupPrivilegeService;
import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SyncDetailsServicePublishedConsentNoticeTest {
    @Test
    public void syncDetailsListsPublishedConsentNotice() {
        GroupPrivilegeService groupPrivilegeService = mock(GroupPrivilegeService.class);
        when(groupPrivilegeService.getGroupPrivileges()).thenReturn(mock(GroupPrivileges.class));
        SyncDetailsService service = new SyncDetailsService(mock(OperationalSubjectTypeRepository.class), mock(EncounterTypeRepository.class),
                mock(FormMappingRepository.class), mock(ChecklistDetailRepository.class), mock(OrganisationConfigService.class), groupPrivilegeService);

        Set<SyncableItem> items = service.getAllSyncableItems(true, false);

        assertTrue(items.stream().anyMatch(item -> item.getSyncEntityName() == SyncEntityName.PublishedConsentNotice && "".equals(item.getEntityTypeUuid())));
    }
}
