package org.avni.server.service;

import org.avni.server.application.Subject;
import org.avni.server.dao.AddressLevelTypeRepository;
import org.avni.server.dao.AvniJobRepository;
import org.avni.server.dao.OperationalSubjectTypeRepository;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.attendance.AttendanceTypeRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.common.BulkItemSaveException;
import org.avni.server.service.batch.BatchJobService;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.SubjectTypeContract;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.mockito.MockitoAnnotations.initMocks;

public class SubjectTypeSyncByLocationValidationTest {
    @Mock
    private SubjectTypeRepository subjectTypeRepository;
    @Mock
    private OperationalSubjectTypeRepository operationalSubjectTypeRepository;
    @Mock
    private AvniJobRepository avniJobRepository;
    @Mock
    private ConceptService conceptService;
    @Mock
    private OrganisationConfigService organisationConfigService;
    @Mock
    private AddressLevelTypeRepository addressLevelTypeRepository;
    @Mock
    private UserService userService;
    @Mock
    private LocationHierarchyService locationHierarchyService;
    @Mock
    private BatchJobService batchJobService;
    @Mock
    private AttendanceTypeRepository attendanceTypeRepository;

    private SubjectTypeService service;

    @Before
    public void setUp() {
        initMocks(this);
        service = new SubjectTypeService(subjectTypeRepository, operationalSubjectTypeRepository,
                null, null, null, null, avniJobRepository, conceptService, organisationConfigService,
                addressLevelTypeRepository, userService, locationHierarchyService, batchJobService,
                attendanceTypeRepository);
        when(subjectTypeRepository.save(any(SubjectType.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    public void refusesEveryTypeOtherThanUserWithSyncByLocationOff() {
        for (Subject type : Subject.values()) {
            if (type == Subject.User) continue;
            try {
                service.saveSubjectType(request(type, false));
                fail("Expected BadRequestError for " + type);
            } catch (BadRequestError e) {
                assertTrue(e.getMessage().contains("Sync by location"));
                assertTrue(e.getMessage().contains("Study"));
            }
        }
        verify(subjectTypeRepository, never()).save(any(SubjectType.class));
    }

    @Test
    public void bundleUploadRefusesTypeWithSyncByLocationOff() {
        try {
            service.saveSubjectTypesFromBundle(new SubjectTypeContract[]{request(Subject.Person, false)});
            fail("Expected BulkItemSaveException");
        } catch (BulkItemSaveException e) {
            assertTrue(e.getCause() instanceof BadRequestError);
        }
        verify(subjectTypeRepository, never()).save(any(SubjectType.class));
    }

    @Test
    public void savesUserTypeWithSyncByLocationOff() {
        SubjectType saved = service.saveSubjectType(request(Subject.User, false)).getSubjectType();
        assertFalse(saved.isShouldSyncByLocation());
    }

    @Test
    public void savesVoidedTypeWithSyncByLocationOff() {
        SubjectTypeContract request = request(Subject.Person, false);
        request.setVoided(true);
        assertTrue(service.saveSubjectType(request).getSubjectType().isVoided());
    }

    @Test
    public void savesTypeWithSyncByLocationOn() {
        assertTrue(service.saveSubjectType(request(Subject.Individual, true)).getSubjectType().isShouldSyncByLocation());
    }

    @Test
    public void requestWithoutSyncByLocationSavesItOn() throws Exception {
        SubjectTypeContract request = new ObjectMapper().readValue("{\"uuid\":\"study-uuid\",\"name\":\"Study\",\"type\":\"Person\"}", SubjectTypeContract.class);
        assertTrue(service.saveSubjectType(request).getSubjectType().isShouldSyncByLocation());
    }

    @Test
    public void userRequestWithoutSyncByLocationSavesItOff() throws Exception {
        SubjectTypeContract request = new ObjectMapper().readValue("{\"uuid\":\"study-uuid\",\"name\":\"Study\",\"type\":\"User\"}", SubjectTypeContract.class);
        assertFalse(service.saveSubjectType(request).getSubjectType().isShouldSyncByLocation());
    }

    @Test
    public void requestWithNullSyncByLocationSavesItOn() throws Exception {
        SubjectTypeContract request = new ObjectMapper().readValue("{\"uuid\":\"study-uuid\",\"name\":\"Study\",\"type\":\"Person\",\"shouldSyncByLocation\":null}", SubjectTypeContract.class);
        assertTrue(service.saveSubjectType(request).getSubjectType().isShouldSyncByLocation());
    }

    private SubjectTypeContract request(Subject type, boolean shouldSyncByLocation) {
        SubjectTypeContract request = new SubjectTypeContract();
        request.setUuid("study-uuid");
        request.setName("Study");
        request.setType(type.toString());
        request.setShouldSyncByLocation(shouldSyncByLocation);
        return request;
    }
}
