package org.avni.server.web;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.domain.User;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.importer.batch.JobService;
import org.avni.server.service.BulkUploadS3Service;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.*;

public class ImportControllerInputFileTest {
    private static final InputStream FILE = new ByteArrayInputStream(new byte[0]);
    private JobService jobService;
    private BulkUploadS3Service bulkUploadS3Service;
    private AccessControlService accessControlService;
    private ImportController controller;

    @Before
    public void setUp() {
        jobService = mock(JobService.class);
        bulkUploadS3Service = mock(BulkUploadS3Service.class);
        accessControlService = mock(AccessControlService.class);
        controller = new ImportController(jobService, bulkUploadS3Service, null, null, null, null, null, accessControlService, null, null);
    }

    @Test
    public void readsTheFileOfTheJob_andIgnoresAnyPath() throws Exception {
        when(jobService.getInputFileKey("job")).thenReturn("key");
        when(bulkUploadS3Service.downloadInputFile("key")).thenReturn(FILE);
        assertSame(FILE, controller.getInputDocument("job", "some/other/path").getBody().getInputStream());
        verify(bulkUploadS3Service, never()).downloadInputFileByPath(anyString());
    }

    @Test
    public void unknownJob_readsNothing() {
        when(jobService.getInputFileKey("job")).thenThrow(new EntityNotFoundException());
        assertThrows(EntityNotFoundException.class, () -> controller.getInputDocument("job", null));
        verifyNoInteractions(bulkUploadS3Service);
    }

    @Test
    public void pathAlone_goesThroughThePathCheck() throws Exception {
        when(bulkUploadS3Service.downloadInputFileByPath("path")).thenReturn(FILE);
        assertSame(FILE, controller.getInputDocument(null, "path").getBody().getInputStream());
        verify(bulkUploadS3Service, never()).downloadInputFile(any());
    }

    @Test
    public void noJobAndNoPath_isABadRequest() {
        assertThrows(BadRequestError.class, () -> controller.getInputDocument(null, null));
        verifyNoInteractions(bulkUploadS3Service);
    }

    @Test
    public void errorFile_isReadOnlyForAKnownUpload() throws Exception {
        when(bulkUploadS3Service.downloadErrorFile("job")).thenReturn(FILE);
        assertSame(FILE, controller.getDocument("job").getBody().getInputStream());

        doThrow(new EntityNotFoundException()).when(jobService).assertUploadExists("../other/job");
        assertThrows(EntityNotFoundException.class, () -> controller.getDocument("../other/job"));
        verify(bulkUploadS3Service, never()).downloadErrorFile("../other/job");
    }

    @Test
    public void withoutUploadPrivilege_readsNothing() {
        doThrow(AvniAccessException.createForNotAdmin(new User())).when(accessControlService).checkPrivilege(PrivilegeType.UploadMetadataAndData);
        assertThrows(AvniAccessException.class, () -> controller.getInputDocument("job", null));
        verifyNoInteractions(jobService, bulkUploadS3Service);
    }
}
