package org.avni.server.web;

import com.amazonaws.HttpMethod;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.io.FilenameUtils;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.StorageDataClass;
import org.avni.server.domain.User;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.FastSyncKeyService;
import org.avni.server.web.response.FastSyncTier;
import org.avni.server.web.response.FastSyncDownloadResponse;
import org.avni.server.service.S3Service;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.domain.ManagedContentNamespace;
import org.avni.server.domain.MediaFolder;
import org.avni.server.service.storage.StorageServiceProvider;
import org.avni.server.util.AvniFiles;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.util.ErrorBodyBuilder;
import org.avni.server.web.validation.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.List;

import static java.lang.String.format;

@RestController
public class MediaController {
    public static final int MAX_UPLOAD_URLS_PER_REQUEST = 50;

    private static final String INVALID_MEDIA_LINK_PAGE = "/#/invalid-media-link";
    private final Logger logger;
    private final S3Service s3Service;
    private final StorageServiceProvider storageServiceProvider;
    private final AccessControlService accessControlService;
    private final ErrorBodyBuilder errorBodyBuilder;
    private final GroupRepository groupRepository;
    private final UserGroupRepository userGroupRepository;
    private final FastSyncKeyService fastSyncKeyService;

    @Autowired
    public MediaController(S3Service s3Service, StorageServiceProvider storageServiceProvider,
                           AccessControlService accessControlService, ErrorBodyBuilder errorBodyBuilder,
                           GroupRepository groupRepository, UserGroupRepository userGroupRepository,
                           FastSyncKeyService fastSyncKeyService) {
        this.s3Service = s3Service;
        this.storageServiceProvider = storageServiceProvider;
        this.accessControlService = accessControlService;
        this.errorBodyBuilder = errorBodyBuilder;
        this.groupRepository = groupRepository;
        this.userGroupRepository = userGroupRepository;
        this.fastSyncKeyService = fastSyncKeyService;
        logger = LoggerFactory.getLogger(this.getClass());
    }

    private S3Service storageFor(String keyOrUrl) {
        return storageServiceProvider.forDataClass(StorageDataClass.dataClassForKey(keyOrUrl));
    }

    private String authorizedNamespacedKey(ManagedContentNamespace namespace, String fileName) {
        accessControlService.checkPrivilege(PrivilegeType.EditOrganisationConfiguration);
        if (!namespace.accepts(fileName)) {
            throw new BadRequestError("Invalid file name '%s' for '%s'. Expected %s.",
                    fileName, namespace.getPrefix(), namespace.getExpectedFileNameForm());
        }
        return namespace.relativeKeyFor(fileName);
    }

    @RequestMapping(value = "/media/uploadUrl/{fileName:.+}", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateUploadUrl(@PathVariable String fileName) {
        logger.info("getting media upload url");
        return uploadUrlResponse(fileName);
    }

    private ResponseEntity<String> getFileUrlResponse(String fileName, HttpMethod method) {
        return getFileUrlResponse(fileName, method, s3Service);
    }

    private ResponseEntity<String> getFileUrlResponse(String fileName, HttpMethod method, S3Service storageService) {
        try {
            URL url = storageService.generateMediaUploadUrl(fileName, method);
            logger.debug(format("Generating pre-signed url: %s", url.toString()));
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(url.toString());
        } catch (AccessDeniedException e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBodyBuilder.getErrorMessageBody(e));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    @RequestMapping(value = "/media/mobileDatabaseBackupUrl/upload", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateMobileDatabaseBackupUploadUrl() {
        logger.info("getting mobile database backup upload url");
        try {
            return getFileUrlResponse(mobileDatabaseBackupFile(), HttpMethod.PUT);
        } catch (ValidationException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }

    private String mobileDatabaseBackupFile() {
        User user = UserContextHolder.getUserContext().getUser();
        if (user.getCatchment() == null) {
            throw new ValidationException("NoCatchmentFound");
        }
        return FastSyncKeyService.realmCatchmentKey(user.getCatchment().getUuid());
    }

    // A migrated user must never be offered the Realm dump: the client's restoreDump falls through
    // to the Realm path whenever no SQLite artifact exists, and the file is the wrong format.
    static boolean realmDumpIsOfferable(boolean inSqliteMigrationGroup) {
        return !inSqliteMigrationGroup;
    }

    @RequestMapping(value = "/media/mobileDatabaseBackupUrl/download", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateMobileDatabaseBackupDownloadUrl() {
        logger.info("getting mobile database backup download url");
        try {
            return getFileUrlResponse(mobileDatabaseBackupFile(), HttpMethod.GET);
        } catch (ValidationException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }

    @RequestMapping(value = "/media/mobileDatabaseBackupUrl/exists", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> mobileDatabaseBackupExists() {
        logger.info("checking whether mobile database backup url exists");
        try {
            boolean offerable = realmDumpIsOfferable(currentUserIsInSqliteMigrationGroup())
                    && s3Service.fileExists(mobileDatabaseBackupFile());
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(Boolean.toString(offerable));
        } catch (ValidationException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }

    @RequestMapping(value = "/media/mobileDatabaseSqliteSnapshotUrl/exists", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> mobileDatabaseSqliteSnapshotExists() {
        logger.info("checking whether sqlite snapshot exists");
        try {
            boolean eligible = currentUserIsInSqliteMigrationGroup()
                && s3Service.fileExists(sqliteSnapshotRelativeKey());
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(Boolean.toString(eligible));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    @RequestMapping(value = "/media/mobileDatabaseSqliteSnapshotUrl/download", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateMobileDatabaseSqliteSnapshotDownloadUrl() {
        logger.info("getting sqlite snapshot download url");
        try {
            URL url = s3Service.generateMediaUploadUrl(sqliteSnapshotRelativeKey(), HttpMethod.GET);
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(url.toString());
        } catch (AccessDeniedException e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBodyBuilder.getErrorMessageBody(e));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    private boolean currentUserIsInSqliteMigrationGroup() {
        User user = UserContextHolder.getUserContext().getUser();
        Group group = groupRepository.findByNameAndOrganisationId(Group.SQLITE_MIGRATION, UserContextHolder.getUserContext().getOrganisationId());
        if (group == null) {
            return false;
        }
        return userGroupRepository.findByUserAndGroupAndIsVoidedFalse(user, group) != null;
    }

    private String sqliteSnapshotRelativeKey() {
        User user = UserContextHolder.getUserContext().getUser();
        return snapshotKeyFor(user);
    }

    private static String snapshotKeyFor(User user) {
        return format("snapshots/%s/snapshot.db", FastSyncKeyService.safeSegment(user.getUsername()));
    }

    // Static and parameterised so the key decision is testable without a Spring context or a
    // UserContextHolder. The route below supplies the authenticated user and their catchment.
    // BadRequestError carries the 400 the caller should see; ValidationException is mapped to a 500
    // by the routes in this controller.
    static String fastSyncUploadKeyFor(User user, String catchmentUuid, FastSyncKeyService keyService) {
        if (keyService.isPerUser(user)) {
            return keyService.perUserKey(user);
        }
        // Only the catchment branch needs it, so a per-user user with no catchment is still fine.
        if (catchmentUuid == null) {
            throw new BadRequestError("NoCatchmentFound");
        }
        return FastSyncKeyService.sqliteCatchmentKey(catchmentUuid);
    }

    private String fastSyncUploadKey() {
        User user = UserContextHolder.getUserContext().getUser();
        String catchmentUuid = user.getCatchment() == null ? null : user.getCatchment().getUuid();
        return fastSyncUploadKeyFor(user, catchmentUuid, fastSyncKeyService);
    }

    @RequestMapping(value = "/media/fastSyncUpload", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateFastSyncUploadUrl() {
        logger.info("getting fast sync upload url");
        try {
            if (!currentUserIsInSqliteMigrationGroup()) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body("NotInSqliteMigrationGroup");
            }
            return getFileUrlResponse(fastSyncUploadKey(), HttpMethod.PUT);
        } catch (BadRequestError e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        } catch (ValidationException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }

    // The key and the tier travel together so they cannot drift: the tier is bound to a candidate
    // when it is built, not re-derived from the winning key afterwards.
    record FastSyncArtifact(String key, FastSyncTier tier) {
    }

    // The order is the whole contract, so it is expressed once, here, and both routes use it.
    // `present` is injected rather than calling s3Service directly so the ordering is testable
    // without stubbing storage.
    static java.util.Optional<FastSyncArtifact> fastSyncDownloadKeyFor(User user, String catchmentUuid,
                                                                       FastSyncKeyService keyService,
                                                                       java.util.function.Predicate<String> present) {
        java.util.List<FastSyncArtifact> candidates = new java.util.ArrayList<>();
        if (keyService.isPerUser(user)) {
            candidates.add(new FastSyncArtifact(keyService.perUserKey(user), FastSyncTier.PER_USER));
        } else if (catchmentUuid != null) {
            // With a null catchment the key would be "MobileDbBackupSqlite-null", a real and
            // writable object shared by every catchmentless user. Download degrades to the next
            // tier rather than erroring, unlike upload.
            candidates.add(new FastSyncArtifact(FastSyncKeyService.sqliteCatchmentKey(catchmentUuid), FastSyncTier.CATCHMENT));
        }
        candidates.add(new FastSyncArtifact(snapshotKeyFor(user), FastSyncTier.SNAPSHOT));
        return candidates.stream().filter(candidate -> present.test(candidate.key())).findFirst();
    }

    private java.util.Optional<FastSyncArtifact> resolveFastSyncDownloadKey() {
        User user = UserContextHolder.getUserContext().getUser();
        String catchmentUuid = user.getCatchment() == null ? null : user.getCatchment().getUuid();
        return fastSyncDownloadKeyFor(user, catchmentUuid, fastSyncKeyService, s3Service::fileExists);
    }

    // Extracted so the group gate is tested independently of storage and UserContextHolder.
    static boolean fastSyncEligible(boolean inSqliteMigrationGroup,
                                    java.util.Optional<FastSyncArtifact> resolved) {
        return inSqliteMigrationGroup && resolved.isPresent();
    }

    @RequestMapping(value = "/media/fastSyncDownload/exists", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> fastSyncDownloadExists() {
        logger.info("checking whether a fast sync database exists");
        try {
            boolean eligible = fastSyncEligible(
                    currentUserIsInSqliteMigrationGroup(), resolveFastSyncDownloadKey());
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(Boolean.toString(eligible));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    @RequestMapping(value = "/media/fastSyncDownload", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<?> generateFastSyncDownloadUrl() {
        logger.info("getting fast sync download url");
        try {
            if (!currentUserIsInSqliteMigrationGroup()) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body("NotInSqliteMigrationGroup");
            }
            java.util.Optional<FastSyncArtifact> artifact = resolveFastSyncDownloadKey();
            if (artifact.isEmpty()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body("NoFastSyncDatabase");
            }
            URL url = s3Service.generateMediaUploadUrl(artifact.get().key(), HttpMethod.GET);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                    .body(new FastSyncDownloadResponse(url.toString(), artifact.get().tier()));
        } catch (AccessDeniedException e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBodyBuilder.getErrorMessageBody(e));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    @RequestMapping(value = "/media/signedUrl", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateDownloadUrl(@RequestParam String url) {
        try {
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(storageFor(url).generateMediaDownloadUrl(url).toString());
        } catch (AccessDeniedException e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBodyBuilder.getErrorMessageBody(e));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    @RequestMapping(value = "/media/signedUrls", method = RequestMethod.POST)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public ResponseEntity generateDownloadUrls(@RequestBody List<String> urls) {
        try {
            Map<String, String> signedUrls = urls.stream()
                .collect(Collectors.toMap(
                    url -> url,
                    url -> storageFor(url).generateMediaDownloadUrl(url).toString()
                ));
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(signedUrls);
        } catch (AccessDeniedException e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBodyBuilder.getErrorMessageBody(e));
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(e));
        }
    }

    // The device knows only the relative key, so it cannot use /media/signedUrl. The path keeps its
    // original name so devices already in the field carry on working.
    @RequestMapping(value = "/media/modelBlobUrl", method = RequestMethod.GET)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<String> generateModelBlobUrl(@RequestParam String key) {
        ManagedContentNamespace namespace = ManagedContentNamespace.forRelativeKey(key)
                .orElseThrow(() -> new BadRequestError(
                        "Invalid content key '%s'. Expected one of %s.", key, ManagedContentNamespace.expectedKeyForms()));
        Organisation organisation = UserContextHolder.getOrganisation();
        S3Service backend = storageServiceProvider.forDataClass(namespace.getDataClass());
        URL url = backend.getURLForExtensions(key, organisation);
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(url.toString());
    }

    private static String prefixOf(String key) {
        int separator = key == null ? -1 : key.indexOf('/');
        return separator < 0 ? "" : key.substring(0, separator);
    }

    //unprotected endpoint
    @RequestMapping(value = "/web/media", method = RequestMethod.GET)
    @Transactional(readOnly = true, rollbackFor = Exception.class)
    public void downloadFile(@RequestParam String url, HttpServletRequest request, HttpServletResponse response) throws UnsupportedEncodingException {
        User user = UserContextHolder.getUser();
        if (user == null) {
            String originalUrl = format("/web/media?url=%s", URLEncoder.encode(request.getParameter("url"), "UTF-8"));
            String redirectUrl = format("/?redirect_url=%s", URLEncoder.encode(originalUrl, "UTF-8"));
            response.setHeader("Location", redirectUrl);
        } else {
            response.setHeader("Location", signedMediaUrlOrInvalidLinkPage(url));
        }
        response.setStatus(HttpServletResponse.SC_MOVED_TEMPORARILY);
    }

    private String signedMediaUrlOrInvalidLinkPage(String url) {
        try {
            return storageFor(url).generateMediaDownloadUrl(url).toString();
        } catch (AccessDeniedException | IllegalArgumentException e) {
            logger.warn("Cannot open media link '{}': {}", url.replaceAll("[\\r\\n]", "_"), e.getMessage());
            return INVALID_MEDIA_LINK_PAGE;
        }
    }

    @PostMapping("/web/uploadMedia")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public ResponseEntity<?> uploadMedia(@RequestParam MultipartFile file,
                                         @RequestParam(value = "parentFolder", required = false) String parentFolder) {
        User user = UserContextHolder.getUserContext().getUser();
        String targetFilePath;
        if (parentFolder != null && !parentFolder.isEmpty()) {
            ManagedContentNamespace namespace = ManagedContentNamespace.forPrefix(parentFolder)
                    .orElseThrow(() -> new BadRequestError("Unsupported parentFolder '%s'.", parentFolder));
            targetFilePath = authorizedNamespacedKey(namespace, FilenameUtils.getName(file.getOriginalFilename()));
        } else {
            String uuid = UUID.randomUUID().toString();
            String fileExtension = FilenameUtils.getExtension(file.getOriginalFilename());
            targetFilePath = format("%s.%s", uuid, fileExtension);
        }
        try {
            File tempSourceFile = AvniFiles.convertMultiPartToFile(file, "");
            URL s3FileUrl = storageFor(targetFilePath).uploadImageFile(tempSourceFile, targetFilePath);
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(s3FileUrl.toString());
        } catch (Exception e) {
            logger.error(format("Media upload failed.  file:'%s', user:'%s'", file.getOriginalFilename(), user.getUsername()), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(format("Unable to upload media. %s", e.getMessage())));
        }
    }

    @PostMapping("/media/saveImage")
    public ResponseEntity<?> saveImage(@RequestParam MultipartFile file, @RequestParam String folderName) {
        MediaFolder folder = MediaFolder.imageFolderOfLabel(folderName);
        if (folder == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.TEXT_PLAIN).body(String.format("Unsupported folderName %s", folderName));
        }

        File tempSourceFile;
        try {
            tempSourceFile = AvniFiles.convertMultiPartToFile(file, "");
            AvniFiles.ImageType imageType = AvniFiles.guessImageType(tempSourceFile);
            if (AvniFiles.ImageType.Unknown.equals(imageType)) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.TEXT_PLAIN)
                        .body(String.format("Unsupported file. File type: %s. Use .bmp, .jpg, .jpeg, .png, .gif file.", imageType));
            }
            if (folder.equals(MediaFolder.ICONS) && isInvalidDimension(tempSourceFile, imageType)) {
                accessControlService.checkHasAnyOfSpecificPrivileges(Arrays.asList(
                    PrivilegeType.EditSubjectType,
                    PrivilegeType.EditOfflineDashboardAndReportCard
                ));
                Dimension imageDimension = AvniFiles.getImageDimension(tempSourceFile, imageType);
                String dimension = imageDimension.getWidth() + " X " + imageDimension.getHeight();
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.TEXT_PLAIN)
                        .body(String.format("Unsupported file. Image size: %s. Use image of size 75 X 75 or smaller.", dimension));
            }
            if (folder.equals(MediaFolder.NEWS) && isInvalidImageSize(file)) {
                double sizeInKB = AvniFiles.getSizeInKB(file);
                accessControlService.checkPrivilege(PrivilegeType.EditNews);
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.TEXT_PLAIN)
                        .body(String.format("Unsupported file. File size: %s. Use image of size 500KB or smaller.", sizeInKB));
            }
            if (folder.equals(MediaFolder.PROFILE_PICS)) {
                // not checking privileges for specific subject type here as that will be checked while saving the entity
                accessControlService.checkHasAnyOfSpecificPrivileges(Arrays.asList(
                    PrivilegeType.RegisterSubject,
                    PrivilegeType.EditSubject
                ));
            }
            String uuid = UUID.randomUUID().toString();
            String targetFilePath = format("%s/%s%s", folderName, uuid, imageType.EXT);
            URL s3FileUrl = s3Service.uploadImageFile(tempSourceFile, targetFilePath);
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(s3FileUrl.toString());
        } catch (Exception e) {
            User user = UserContextHolder.getUserContext().getUser();
            logger.error(format("Image upload failed. folderName: '%s' file:'%s', user:'%s'", folderName, file.getOriginalFilename(), user.getUsername()), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(format("Unable to save Image. %s", e.getMessage())));
        }
    }

    @PostMapping("/media/saveVideo")
    public ResponseEntity<?> saveVideo(@RequestParam MultipartFile file, @RequestParam String folderName) {
        MediaFolder folder = MediaFolder.valueOfLabel(folderName);
        if (folder != MediaFolder.MetaData) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.TEXT_PLAIN).body(String.format("Unsupported folderName %s", folderName));
        }

        File tempSourceFile;
        try {
            String mimeType = AvniFiles.detectMimeType(file);
            if (mimeType == null || !mimeType.startsWith("video/")) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.TEXT_PLAIN)
                        .body(String.format("Unsupported file. File type: %s. Use video file.", mimeType));
            }
            tempSourceFile = AvniFiles.convertMultiPartToFile(file, "");

            String uuid = UUID.randomUUID().toString();
            String targetFilePath = AvniFiles.buildVideoTargetFilePath(folderName, mimeType, uuid);
            URL s3FileUrl = s3Service.uploadImageFile(tempSourceFile, targetFilePath);
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(s3FileUrl.toString());
        } catch (Exception e) {
            User user = UserContextHolder.getUserContext().getUser();
            logger.error(format("Video upload failed. folderName: '%s' file:'%s', user:'%s'", folderName, file.getOriginalFilename(), user.getUsername()), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBodyBuilder.getErrorBody(format("Unable to save Video. %s", e.getMessage())));
        }
    }

    private boolean isInvalidImageSize(MultipartFile file) {
        return AvniFiles.getSizeInKB(file) > 500;
    }

    private boolean isInvalidDimension(File tempSourceFile, AvniFiles.ImageType imageType) throws IOException {
        Dimension dimension = AvniFiles.getImageDimension(tempSourceFile, imageType);
        return dimension.getHeight() > 75 || dimension.getWidth() > 75;
    }

    @GetMapping("/web/media/downloadStream")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true, rollbackFor = Exception.class)
    public ResponseEntity<InputStreamResource> downloadFile(@RequestParam String s3Url, @RequestParam String fileName) throws IOException {
        S3Service storage = storageFor(s3Url);
        try {
            checkMediaBelongsToCurrentOrganisation(storage, s3Url);
        } catch (AccessDeniedException e) {
            logger.error(e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        InputStreamResource resource = new InputStreamResource(storage.getObjectContentFromUrl(s3Url));

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment;filename=" + fileName)
                .contentType(MediaType.parseMediaType("application/octet-stream"))
                .body(resource);
    }

    @RequestMapping(value = "/media/uploadUrls", method = RequestMethod.POST)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<?> generateUploadUrls(@RequestBody List<String> fileNames) {
        if (fileNames == null) {
            throw new BadRequestError("Expected a list of file names.");
        }
        logger.info("getting {} media upload urls", fileNames.size());
        if (fileNames.size() > MAX_UPLOAD_URLS_PER_REQUEST) {
            throw new BadRequestError("At most %d file names per request, got %d.", MAX_UPLOAD_URLS_PER_REQUEST, fileNames.size());
        }
        fileNames.forEach(this::validateUploadFileName);
        Map<String, String> uploadUrls = new LinkedHashMap<>();
        for (String fileName : fileNames) {
            ResponseEntity<String> response = uploadUrlResponse(fileName);
            if (!response.getStatusCode().is2xxSuccessful()) {
                return response;
            }
            uploadUrls.put(fileName, response.getBody());
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(uploadUrls);
    }

    private ResponseEntity<String> uploadUrlResponse(String fileName) {
        validateUploadFileName(fileName);
        // A namespace reserved for admin-managed content must not be writable via the media presign.
        Optional<ManagedContentNamespace> namespace = ManagedContentNamespace.forRelativeKey(fileName);
        if (namespace.isPresent()) {
            String key = authorizedNamespacedKey(namespace.get(), FilenameUtils.getName(fileName));
            return getFileUrlResponse(key, HttpMethod.PUT, storageServiceProvider.forDataClass(namespace.get().getDataClass()));
        }
        return getFileUrlResponse(fileName, HttpMethod.PUT, s3Service);
    }

    private void validateUploadFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new BadRequestError("File name is missing.");
        }
        if (ManagedContentNamespace.forRelativeKey(fileName).isPresent()) {
            return;
        }
        if (ManagedContentNamespace.forPrefix(prefixOf(fileName)).isPresent()) {
            throw new BadRequestError("Invalid file name '%s'. Expected %s.", fileName, ManagedContentNamespace.expectedKeyForms());
        }
        if (!fileName.equals(FilenameUtils.getName(fileName)) || fileName.equals(".") || fileName.equals("..")) {
            throw new BadRequestError("Invalid file name '%s'. Expected a file name without a folder.", fileName);
        }
    }

    private void checkMediaBelongsToCurrentOrganisation(S3Service storage, String url) {
        storage.generateMediaDownloadUrl(url);
    }
}
