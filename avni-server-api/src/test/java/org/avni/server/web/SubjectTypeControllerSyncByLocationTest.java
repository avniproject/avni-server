package org.avni.server.web;

import org.avni.server.application.Subject;
import org.avni.server.dao.GroupRoleRepository;
import org.avni.server.dao.OperationalSubjectTypeRepository;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.attendance.AttendanceTypeRepository;
import org.avni.server.domain.OperationalSubjectType;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.service.FormMappingService;
import org.avni.server.service.FormService;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.ResetSyncService;
import org.avni.server.service.SubjectTypeService;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.service.attendance.AttendanceTypeService;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.webapp.SubjectTypeContractWeb;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.MockitoAnnotations.initMocks;

public class SubjectTypeControllerSyncByLocationTest {
    @Mock
    private SubjectTypeRepository subjectTypeRepository;
    @Mock
    private OperationalSubjectTypeRepository operationalSubjectTypeRepository;
    @Mock
    private SubjectTypeService subjectTypeService;
    @Mock
    private GroupRoleRepository groupRoleRepository;
    @Mock
    private ResetSyncService resetSyncService;
    @Mock
    private FormService formService;
    @Mock
    private FormMappingService formMappingService;
    @Mock
    private OrganisationConfigService organisationConfigService;
    @Mock
    private AccessControlService accessControlService;
    @Mock
    private AttendanceTypeRepository attendanceTypeRepository;
    @Mock
    private AttendanceTypeService attendanceTypeService;

    private SubjectTypeController controller;

    @Before
    public void setUp() {
        initMocks(this);
        controller = new SubjectTypeController(subjectTypeRepository, operationalSubjectTypeRepository,
                subjectTypeService, groupRoleRepository, resetSyncService, formService, formMappingService,
                organisationConfigService, accessControlService, attendanceTypeRepository, attendanceTypeService);
        doCallRealMethod().when(subjectTypeService).validateShouldSyncByLocation(any(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    public void createRefusesPersonTypeWithSyncByLocationOff() {
        try {
            controller.saveSubjectTypeForWeb(request(Subject.Person, false));
            fail("Expected BadRequestError");
        } catch (BadRequestError e) {
            assertTrue(e.getMessage().contains("Sync by location"));
        }
        verify(subjectTypeRepository, never()).save(any(SubjectType.class));
        verify(operationalSubjectTypeRepository, never()).save(any(OperationalSubjectType.class));
    }

    @Test
    public void editRefusesTurningSyncByLocationOffForIndividualType() {
        SubjectType existing = new SubjectType();
        existing.setType(Subject.Individual);
        existing.setShouldSyncByLocation(true);
        OperationalSubjectType operationalSubjectType = new OperationalSubjectType();
        operationalSubjectType.setSubjectType(existing);
        when(operationalSubjectTypeRepository.findOne(7L)).thenReturn(operationalSubjectType);

        try {
            controller.updateSubjectTypeForWeb(request(Subject.Individual, false), 7L);
            fail("Expected BadRequestError");
        } catch (BadRequestError e) {
            assertTrue(e.getMessage().contains("Sync by location"));
        }
        assertTrue(existing.isShouldSyncByLocation());
        verify(resetSyncService, never()).recordSyncAttributeChange(any(), any());
        verify(subjectTypeRepository, never()).save(any(SubjectType.class));
    }

    @Test
    public void createAcceptsUserTypeWithSyncByLocationOff() {
        when(subjectTypeRepository.save(any(SubjectType.class))).thenAnswer(inv -> inv.getArgument(0));
        User auditUser = new User();
        auditUser.setUsername("audit");
        when(operationalSubjectTypeRepository.save(any(OperationalSubjectType.class))).thenAnswer(inv -> {
            OperationalSubjectType o = inv.getArgument(0);
            o.setCreatedBy(auditUser);
            o.setLastModifiedBy(auditUser);
            return o;
        });
        controller.saveSubjectTypeForWeb(request(Subject.User, false));
        verify(subjectTypeRepository, atLeastOnce()).save(argThat(st -> !st.isShouldSyncByLocation()));
    }

    private SubjectTypeContractWeb request(Subject type, boolean shouldSyncByLocation) {
        SubjectTypeContractWeb request = new SubjectTypeContractWeb();
        request.setName("Study");
        request.setUUID("study-uuid");
        request.setType(type.toString());
        request.setShouldSyncByLocation(shouldSyncByLocation);
        request.setGroupRoles(java.util.Collections.emptyList());
        return request;
    }
}
