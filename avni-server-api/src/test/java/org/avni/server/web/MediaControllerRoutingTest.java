package org.avni.server.web;

import com.amazonaws.HttpMethod;
import com.amazonaws.services.s3.model.AmazonS3Exception;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.StorageDataClass;
import org.avni.server.domain.Group;
import org.avni.server.web.response.FastSyncTier;
import org.avni.server.web.response.FastSyncDownloadResponse;
import org.avni.server.domain.User;
import org.avni.server.domain.UserContext;
import org.avni.server.domain.UserGroup;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.factory.TestOrganisationBuilder;
import org.avni.server.domain.factory.UserContextBuilder;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.FastSyncKeyService;
import org.avni.server.service.S3Service;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.service.storage.StorageServiceProvider;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.util.ErrorBodyBuilder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.ByteArrayInputStream;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.MockitoAnnotations.initMocks;

public class MediaControllerRoutingTest {

    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String MODEL_FILE = SHA + ".bin";
    private static final String MODEL_REL_KEY = "models/" + MODEL_FILE;
    private static final String MODEL_URL =
            "https://bucket.s3.ap-south-1.amazonaws.com/orgdir/models/" + MODEL_FILE;
    private static final String NORMAL_URL =
            "https://bucket.s3.ap-south-1.amazonaws.com/orgdir/photo.jpg";

    @Mock
    private S3Service defaultS3Service;
    @Mock
    private S3Service modelBackend;
    @Mock
    private StorageServiceProvider storageServiceProvider;
    @Mock
    private AccessControlService accessControlService;
    @Mock
    private ErrorBodyBuilder errorBodyBuilder;
    @Mock
    private GroupRepository groupRepository;
    @Mock
    private UserGroupRepository userGroupRepository;
    @Mock
    private FastSyncKeyService fastSyncKeyService;

    private MediaController controller;

    @Before
    public void setUp() throws Exception {
        initMocks(this);
        controller = new MediaController(defaultS3Service, storageServiceProvider, accessControlService,
                errorBodyBuilder, groupRepository, userGroupRepository, fastSyncKeyService);

        when(storageServiceProvider.forDataClass(StorageDataClass.MODEL)).thenReturn(modelBackend);
        when(storageServiceProvider.forDataClass(StorageDataClass.DEFAULT)).thenReturn(defaultS3Service);

        when(modelBackend.generateMediaDownloadUrl(anyString())).thenReturn(new URL("https://gcs/model"));
        when(defaultS3Service.generateMediaDownloadUrl(anyString())).thenReturn(new URL("https://s3/default"));
        when(modelBackend.uploadImageFile(any(), anyString())).thenReturn(new URL("https://gcs/uploaded"));
        when(defaultS3Service.uploadImageFile(any(), anyString())).thenReturn(new URL("https://s3/uploaded"));
        when(modelBackend.generateMediaUploadUrl(anyString(), any(HttpMethod.class)))
                .thenReturn(new URL("https://gcs/put"));
        when(defaultS3Service.generateMediaUploadUrl(anyString(), any(HttpMethod.class)))
                .thenReturn(new URL("https://s3/put"));
        when(modelBackend.getURLForExtensions(anyString(), any(Organisation.class)))
                .thenReturn(new URL("https://gcs/model-blob"));
        when(defaultS3Service.getURLForExtensions(anyString(), any(Organisation.class)))
                .thenReturn(new URL("https://s3/default-blob"));

        Organisation organisation = new TestOrganisationBuilder().setId(1L).build();
        User user = new User();
        user.setId(7L);
        user.setUsername("device-user@org");
        UserContext userContext = new UserContextBuilder().withOrganisation(organisation).build();
        userContext.setUser(user);
        UserContextHolder.create(userContext);
    }

    @After
    public void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    public void serveOfAModelObjectSignsOnTheResolvedModelBackend() {
        ResponseEntity<String> response = controller.generateDownloadUrl(MODEL_URL);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://gcs/model", response.getBody());
        verify(storageServiceProvider).forDataClass(StorageDataClass.MODEL);
        verify(modelBackend).generateMediaDownloadUrl(MODEL_URL);
        verify(defaultS3Service, never()).generateMediaDownloadUrl(anyString());
    }

    @Test
    public void serveOfANormalObjectSignsOnTheDefaultBackendUnchanged() {
        ResponseEntity<String> response = controller.generateDownloadUrl(NORMAL_URL);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://s3/default", response.getBody());
        verify(storageServiceProvider).forDataClass(StorageDataClass.DEFAULT);
        verify(defaultS3Service).generateMediaDownloadUrl(NORMAL_URL);
        verify(modelBackend, never()).generateMediaDownloadUrl(anyString());
    }

    @Test
    public void uploadOfAModelObjectGoesToTheModelBackendWithTheModelsKey() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", MODEL_FILE, "application/octet-stream", new byte[]{1, 2, 3, 4});

        ResponseEntity<?> response = controller.uploadMedia(file, StorageDataClass.MODEL_NAMESPACE);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(accessControlService).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
        verify(storageServiceProvider).forDataClass(StorageDataClass.MODEL);
        verify(modelBackend).uploadImageFile(any(), eq(MODEL_REL_KEY));
        verify(defaultS3Service, never()).uploadImageFile(any(), anyString());
    }

    @Test
    public void modelUploadByANonAdminIsRejected() {
        doThrow(AvniAccessException.createNoPrivilegeException(PrivilegeType.EditOrganisationConfiguration))
                .when(accessControlService).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
        MockMultipartFile file = new MockMultipartFile(
                "file", MODEL_FILE, "application/octet-stream", new byte[]{1, 2, 3, 4});

        assertThrows(AvniAccessException.class,
                () -> controller.uploadMedia(file, StorageDataClass.MODEL_NAMESPACE));
        verify(modelBackend, never()).uploadImageFile(any(), anyString());
    }

    @Test
    public void modelUploadWithANonShaFileNameIsRejected() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "foo.bin", "application/octet-stream", new byte[]{1, 2, 3, 4});

        assertThrows(BadRequestError.class,
                () -> controller.uploadMedia(file, StorageDataClass.MODEL_NAMESPACE));
        verify(modelBackend, never()).uploadImageFile(any(), anyString());
    }

    @Test
    public void modelUploadWithATraversalFileNameIsRejected() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "../x.bin", "application/octet-stream", new byte[]{1, 2, 3, 4});

        assertThrows(BadRequestError.class,
                () -> controller.uploadMedia(file, StorageDataClass.MODEL_NAMESPACE));
        verify(modelBackend, never()).uploadImageFile(any(), anyString());
    }

    @Test
    public void uploadWithAnUnknownParentFolderIsRejected() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.jpg", "image/jpeg", new byte[]{1, 2, 3, 4});

        assertThrows(BadRequestError.class,
                () -> controller.uploadMedia(file, "something-else"));
        verify(modelBackend, never()).uploadImageFile(any(), anyString());
        verify(defaultS3Service, never()).uploadImageFile(any(), anyString());
    }

    @Test
    public void uploadOfANormalObjectGoesToTheDefaultBackendWithAUuidKey() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.jpg", "image/jpeg", new byte[]{1, 2, 3, 4});

        ResponseEntity<?> response = controller.uploadMedia(file, null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(storageServiceProvider).forDataClass(StorageDataClass.DEFAULT);
        verify(accessControlService, never()).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
        org.mockito.ArgumentCaptor<String> keyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(defaultS3Service).uploadImageFile(any(), keyCaptor.capture());
        assertTrue("default key must keep the original extension", keyCaptor.getValue().endsWith(".jpg"));
        assertTrue("default key must NOT be in the models/ namespace",
                StorageDataClass.dataClassForKey(keyCaptor.getValue()) == StorageDataClass.DEFAULT);
        verify(modelBackend, never()).uploadImageFile(any(), anyString());
    }

    @Test
    public void presignedPutOfAModelKeyRoutesToTheModelBackend() {
        ResponseEntity<String> response = controller.generateUploadUrl(MODEL_REL_KEY);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://gcs/put", response.getBody());
        verify(accessControlService).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
        verify(storageServiceProvider).forDataClass(StorageDataClass.MODEL);
        verify(modelBackend).generateMediaUploadUrl(MODEL_REL_KEY, HttpMethod.PUT);
    }

    @Test
    public void presignedPutOfAModelKeyByANonAdminIsRejected() {
        doThrow(AvniAccessException.createNoPrivilegeException(PrivilegeType.EditOrganisationConfiguration))
                .when(accessControlService).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);

        assertThrows(AvniAccessException.class, () -> controller.generateUploadUrl(MODEL_REL_KEY));
        verify(modelBackend, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void modelBlobUrlSignsTheRelativeKeyOnTheResolvedModelBackend() {
        ResponseEntity<String> response = controller.generateModelBlobUrl(MODEL_REL_KEY);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://gcs/model-blob", response.getBody());
        verify(storageServiceProvider).forDataClass(StorageDataClass.MODEL);
        verify(modelBackend).getURLForExtensions(eq(MODEL_REL_KEY), any(Organisation.class));
        verify(defaultS3Service, never()).getURLForExtensions(anyString(), any(Organisation.class));
    }

    @Test
    public void modelBlobUrlWithANonModelsKeyIsRejected() {
        assertThrows(BadRequestError.class, () -> controller.generateModelBlobUrl("photos/" + MODEL_FILE));
        verify(modelBackend, never()).getURLForExtensions(anyString(), any(Organisation.class));
    }

    @Test
    public void modelBlobUrlWithANonHexFileNameIsRejected() {
        assertThrows(BadRequestError.class,
                () -> controller.generateModelBlobUrl("models/zzzz.bin"));
        verify(modelBackend, never()).getURLForExtensions(anyString(), any(Organisation.class));
    }

    @Test
    public void modelBlobUrlWithATraversalKeyIsRejected() {
        assertThrows(BadRequestError.class,
                () -> controller.generateModelBlobUrl("models/../" + MODEL_FILE));
        verify(modelBackend, never()).getURLForExtensions(anyString(), any(Organisation.class));
    }

    @Test
    public void presignedPutOfANormalKeyRoutesToTheDefaultBackend() {
        ResponseEntity<String> response = controller.generateUploadUrl("somefile.png");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://s3/put", response.getBody());
        verify(accessControlService, never()).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
        verify(defaultS3Service).generateMediaUploadUrl("somefile.png", HttpMethod.PUT);
    }

    // --- the SQLite Migration group gate on the three fast-sync routes ---
    // The gate is what makes "removed from the SQLite group" work. Each route is exercised with a
    // user outside the group AND with one inside it, so deleting the gate turns a test red.

    private static final String PER_USER_KEY = "fastsync/device-user@org/fastsync.db";

    private void inMigrationGroup() {
        Group group = new Group();
        group.setName(Group.SQLITE_MIGRATION);
        when(groupRepository.findByNameAndOrganisationId(eq(Group.SQLITE_MIGRATION), any()))
                .thenReturn(group);
        when(userGroupRepository.findByUserAndGroupAndIsVoidedFalse(any(User.class), eq(group)))
                .thenReturn(new UserGroup());
    }

    private void anArtifactExists() {
        when(fastSyncKeyService.isPerUser(any(User.class))).thenReturn(true);
        when(fastSyncKeyService.perUserKey(any(User.class))).thenReturn(PER_USER_KEY);
        when(defaultS3Service.fileExists(PER_USER_KEY)).thenReturn(true);
    }

    @Test
    public void fastSyncUploadIsRefusedOutsideTheMigrationGroup() {
        anArtifactExists();

        ResponseEntity<String> response = controller.generateFastSyncUploadUrl();

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals("NotInSqliteMigrationGroup", response.getBody());
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void fastSyncUploadIsSignedInsideTheMigrationGroup() {
        anArtifactExists();
        inMigrationGroup();

        ResponseEntity<String> response = controller.generateFastSyncUploadUrl();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("https://s3/put", response.getBody());
        verify(defaultS3Service).generateMediaUploadUrl(PER_USER_KEY, HttpMethod.PUT);
    }

    @Test
    public void fastSyncDownloadIsRefusedOutsideTheMigrationGroup() {
        anArtifactExists();

        ResponseEntity<?> response = controller.generateFastSyncDownloadUrl();

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals("NotInSqliteMigrationGroup", response.getBody());
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void fastSyncDownloadIsSignedInsideTheMigrationGroup() {
        anArtifactExists();
        inMigrationGroup();

        ResponseEntity<?> response = controller.generateFastSyncDownloadUrl();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(new FastSyncDownloadResponse("https://s3/put", FastSyncTier.PER_USER), response.getBody());
        verify(defaultS3Service).generateMediaUploadUrl(PER_USER_KEY, HttpMethod.GET);
    }

    @Test
    public void fastSyncExistsIsFalseOutsideTheMigrationGroupEvenWhenTheArtifactIsThere() {
        anArtifactExists();

        ResponseEntity<String> response = controller.fastSyncDownloadExists();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("false", response.getBody());
    }

    @Test
    public void fastSyncExistsIsTrueInsideTheMigrationGroupWhenTheArtifactIsThere() {
        anArtifactExists();
        inMigrationGroup();

        ResponseEntity<String> response = controller.fastSyncDownloadExists();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("true", response.getBody());
    }

    @Test
    public void batchOfUploadUrlsSignsEachFileOnItsOwnBackend() {
        ResponseEntity<?> response = controller.generateUploadUrls(Arrays.asList("photo1.jpg", MODEL_REL_KEY, "photo2.jpg"));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("photo1.jpg", "https://s3/put");
        expected.put(MODEL_REL_KEY, "https://gcs/put");
        expected.put("photo2.jpg", "https://s3/put");
        assertEquals(expected, response.getBody());
        verify(defaultS3Service).generateMediaUploadUrl("photo1.jpg", HttpMethod.PUT);
        verify(defaultS3Service).generateMediaUploadUrl("photo2.jpg", HttpMethod.PUT);
        verify(modelBackend).generateMediaUploadUrl(MODEL_REL_KEY, HttpMethod.PUT);
        verify(accessControlService, times(1)).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
    }

    @Test
    public void batchOfUploadUrlsAtTheCapIsSigned() {
        List<String> fileNames = new ArrayList<>();
        for (int i = 0; i < MediaController.MAX_UPLOAD_URLS_PER_REQUEST; i++) fileNames.add("photo" + i + ".jpg");

        ResponseEntity<?> response = controller.generateUploadUrls(fileNames);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(MediaController.MAX_UPLOAD_URLS_PER_REQUEST, ((Map<?, ?>) response.getBody()).size());
    }

    @Test
    public void batchOfUploadUrlsOverTheCapIsRejectedWithoutSigningAny() {
        List<String> fileNames = new ArrayList<>();
        for (int i = 0; i <= MediaController.MAX_UPLOAD_URLS_PER_REQUEST; i++) fileNames.add("photo" + i + ".jpg");

        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(fileNames));
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void batchWithAModelKeyByANonAdminIsRejected() {
        doThrow(AvniAccessException.createNoPrivilegeException(PrivilegeType.EditOrganisationConfiguration))
                .when(accessControlService).checkPrivilege(PrivilegeType.EditOrganisationConfiguration);

        assertThrows(AvniAccessException.class, () -> controller.generateUploadUrls(Arrays.asList("photo1.jpg", MODEL_REL_KEY)));
        verify(modelBackend, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void batchWithAKeyInAReservedFolderIsRejected() {
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("photo1.jpg", "models/not-a-sha.bin")));
    }

    @Test
    public void batchReturnsForbiddenWhenTheStorageRefusesAFile() {
        when(defaultS3Service.generateMediaUploadUrl(eq("photo2.jpg"), any(HttpMethod.class))).thenThrow(new AccessDeniedException("denied"));

        ResponseEntity<?> response = controller.generateUploadUrls(Arrays.asList("photo1.jpg", "photo2.jpg"));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    public void emptyBatchReturnsNoUrls() {
        ResponseEntity<?> response = controller.generateUploadUrls(new ArrayList<>());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(new LinkedHashMap<>(), response.getBody());
    }

    @Test
    public void batchWithAFileInAnAdminManagedFolderIsRejectedWithoutSigningAny() {
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("photo1.jpg", "extensions/index.html")));
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("photo1.jpg", "icons/logo.png")));
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void batchWithATraversalOrBackslashNameIsRejected() {
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("../otherOrg/photo.jpg")));
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("..")));
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("extensions\\index.html")));
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void batchWithAMissingFileNameIsRejected() {
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("photo1.jpg", null)));
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(Arrays.asList("photo1.jpg", " ")));
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrls(null));
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void batchAcceptsAFileNameWithDotsInIt() {
        ResponseEntity<?> response = controller.generateUploadUrls(Arrays.asList("photo..v2.jpg"));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(defaultS3Service).generateMediaUploadUrl("photo..v2.jpg", HttpMethod.PUT);
    }

    @Test
    public void presignedPutOfANameWithAFolderIsRejected() {
        assertThrows(BadRequestError.class, () -> controller.generateUploadUrl("extensions/index.html"));
        verify(defaultS3Service, never()).generateMediaUploadUrl(anyString(), any(HttpMethod.class));
    }

    @Test
    public void downloadStreamOfAnotherOrganisationsObjectIsRefusedWithoutReadingIt() throws Exception {
        String otherOrganisationUrl = "https://bucket.s3.ap-south-1.amazonaws.com/otherorgdir/photo.jpg";
        doThrow(new AccessDeniedException("not authorized")).when(defaultS3Service).generateMediaDownloadUrl(otherOrganisationUrl);

        assertEquals(HttpStatus.FORBIDDEN, controller.downloadFile(otherOrganisationUrl, "photo.jpg").getStatusCode());
        verify(defaultS3Service, never()).getObjectContentFromUrl(anyString());
    }

    @Test
    public void downloadStreamOfTheOrganisationsOwnObjectIsRead() throws Exception {
        when(defaultS3Service.getObjectContentFromUrl(NORMAL_URL)).thenReturn(new ByteArrayInputStream(new byte[0]));

        assertEquals(HttpStatus.OK, controller.downloadFile(NORMAL_URL, "photo.jpg").getStatusCode());
        verify(defaultS3Service).generateMediaDownloadUrl(NORMAL_URL);
        verify(defaultS3Service).getObjectContentFromUrl(NORMAL_URL);
    }

    @Test
    public void signedOutMediaLinkReturnsToSignInWithTheFileAddressIntact() throws Exception {
        UserContextHolder.clear();
        String fileWithSpacePlusAndAmpersand = "https://s3.ap-south-1.amazonaws.com/bucket/org/a b+c&d.png";
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setParameter("url", fileWithSpacePlusAndAmpersand);
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.downloadFile(fileWithSpacePlusAndAmpersand, request, response);

        assertEquals(302, response.getStatus());
        String location = response.getHeader("Location");
        assertTrue(location.startsWith("/?redirect_url="));
        String redirectUrl = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("redirect_url");
        UriComponents mediaLink = UriComponentsBuilder.fromUriString(URLDecoder.decode(redirectUrl, "UTF-8")).build();
        assertEquals("/web/media", mediaLink.getPath());
        List<String> urlValues = mediaLink.getQueryParams().get("url");
        assertEquals(1, urlValues.size());
        assertEquals(Set.of("url"), mediaLink.getQueryParams().keySet());
        assertEquals(fileWithSpacePlusAndAmpersand, URLDecoder.decode(urlValues.get(0), "UTF-8"));
        verify(defaultS3Service, never()).generateMediaDownloadUrl(anyString());
    }

    @Test
    public void signedInMediaLinkOpensTheSignedFile() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.downloadFile(NORMAL_URL, new MockHttpServletRequest(), response);

        assertEquals(302, response.getStatus());
        assertEquals("https://s3/default", response.getHeader("Location"));
    }

    @Test
    public void mediaLinkTheUserMayNotOpenGoesToTheInvalidLinkPage() throws Exception {
        when(defaultS3Service.generateMediaDownloadUrl(NORMAL_URL)).thenThrow(new AccessDeniedException("not your organisation"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.downloadFile(NORMAL_URL, new MockHttpServletRequest(), response);

        assertEquals(302, response.getStatus());
        assertEquals("/#/invalid-media-link", response.getHeader("Location"));
    }

    @Test
    public void addressThatIsNotStorageGoesToTheInvalidLinkPage() throws Exception {
        String notStorage = "https://evil.example/phish";
        when(defaultS3Service.generateMediaDownloadUrl(notStorage)).thenThrow(new IllegalArgumentException("Invalid S3 URI"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.downloadFile(notStorage, new MockHttpServletRequest(), response);

        assertEquals(302, response.getStatus());
        assertEquals("/#/invalid-media-link", response.getHeader("Location"));
    }

    @Test
    public void storageFailureOnAValidLinkIsAServerErrorNotAnInvalidLink() throws Exception {
        when(defaultS3Service.generateMediaDownloadUrl(NORMAL_URL)).thenThrow(new AmazonS3Exception("Slow Down"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(AmazonS3Exception.class, () -> controller.downloadFile(NORMAL_URL, new MockHttpServletRequest(), response));
        assertEquals(null, response.getHeader("Location"));
    }
}
