package org.avni.server.service;

import org.avni.server.domain.Organisation;
import org.avni.server.domain.organisation.OrganisationCategory;
import org.avni.server.service.accessControl.AccessControlService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import java.util.Collections;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * avniproject/avni-server#1141: Delete data with "admin config" ticked deletes the organisation's settings row
 * and recreates it with English only. The data protection contact is the organisation's own, so it is read
 * before the delete and put back after the recreate.
 */
public class ImplementationServiceTest {
    private OrganisationService organisationService;
    private OrganisationConfigService organisationConfigService;
    private ImplementationService implementationService;
    private Organisation organisation;
    private final Map<String, Object> contact = Collections.singletonMap("publicName", "Example Trust");

    @Before
    public void setUp() {
        organisationService = mock(OrganisationService.class);
        organisationConfigService = mock(OrganisationConfigService.class);
        implementationService = new ImplementationService(organisationService, organisationConfigService, mock(AccessControlService.class), mock(UserService.class));
        organisation = new Organisation();
        OrganisationCategory category = new OrganisationCategory();
        category.setName("Dev");
        organisation.setCategory(category);
        when(organisationService.getCurrentOrganisation()).thenReturn(organisation);
        when(organisationConfigService.getDataProtectionContact(organisation)).thenReturn(contact);
    }

    @Test
    public void deleteAdminConfigKeepsTheContact() {
        implementationService.deleteImplementationData(true, true);

        InOrder inOrder = inOrder(organisationConfigService, organisationService);
        inOrder.verify(organisationConfigService).getDataProtectionContact(organisation);
        inOrder.verify(organisationService).deleteAdminConfigData(organisation);
        inOrder.verify(organisationService).setupBaseOrganisationAdminConfig(any());
        inOrder.verify(organisationConfigService).restoreDataProtectionContact(any(), eq(contact));
    }

    @Test
    public void deletingOnlyMetadataLeavesTheContactAlone() {
        implementationService.deleteImplementationData(true, false);

        verify(organisationService, never()).deleteAdminConfigData(any());
        verify(organisationConfigService, never()).restoreDataProtectionContact(any(), any());
    }
}
