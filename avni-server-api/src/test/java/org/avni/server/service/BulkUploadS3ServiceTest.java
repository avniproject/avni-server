package org.avni.server.service;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.builder.OrganisationBuilder;
import org.avni.server.domain.UserContext;
import org.avni.server.framework.security.UserContextHolder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class BulkUploadS3ServiceTest {
    private static final InputStream FILE = new ByteArrayInputStream(new byte[0]);
    private S3Service s3Service;
    private BulkUploadS3Service bulkUploadS3Service;

    @Before
    public void setUp() {
        s3Service = mock(S3Service.class);
        when(s3Service.getObjectContent(anyString())).thenReturn(FILE);
        bulkUploadS3Service = new BulkUploadS3Service(s3Service);
        UserContext userContext = new UserContext();
        userContext.setOrganisation(new OrganisationBuilder().withMediaPath("example").build());
        UserContextHolder.create(userContext);
    }

    @After
    public void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    public void byPath_ownUpload_isRead() {
        assertSame(FILE, bulkUploadS3Service.downloadInputFileByPath("bulkuploads/input/example/uuid-subjects.csv"));
        verify(s3Service).getObjectContent("bulkuploads/input/example/uuid-subjects.csv");
    }

    @Test
    public void byPath_ownUploadWithTwoDotsInItsName_isRead() {
        assertSame(FILE, bulkUploadS3Service.downloadInputFileByPath("bulkuploads/input/example/uuid-subjects..csv"));
    }

    @Test
    public void byPath_uploadOfAnotherOrganisation_isRefused() {
        assertRefused("bulkuploads/input/other/uuid-subjects.csv");
        assertRefused("bulkuploads/input/example2/uuid-subjects.csv");
    }

    @Test
    public void byPath_photo_isRefused() {
        assertRefused("example/photo.jpg");
        assertRefused("other/photo.jpg");
    }

    @Test
    public void byPath_export_isRefused() {
        assertRefused("exports/example/export.csv");
        assertRefused("exports/other/export.csv");
    }

    @Test
    public void byPath_fastSyncFile_isRefused() {
        assertRefused("example/fastsync/db.zip");
        assertRefused("other/fastsync/db.zip");
    }

    @Test
    public void byPath_parentFolder_isRefused() {
        assertRefused("bulkuploads/input/example/../other/uuid-subjects.csv");
        assertRefused("../bulkuploads/input/example/uuid-subjects.csv");
    }

    @Test
    public void byPath_unusualStart_isRefused() {
        assertRefused("");
        assertRefused("/bulkuploads/input/example/uuid-subjects.csv");
        assertRefused(" bulkuploads/input/example/uuid-subjects.csv");
        assertRefused("./bulkuploads/input/example/uuid-subjects.csv");
        assertRefused("BulkUploads/input/example/uuid-subjects.csv");
    }

    private void assertRefused(String path) {
        assertThrows(path, EntityNotFoundException.class, () -> bulkUploadS3Service.downloadInputFileByPath(path));
        verify(s3Service, never()).getObjectContent(anyString());
    }
}
