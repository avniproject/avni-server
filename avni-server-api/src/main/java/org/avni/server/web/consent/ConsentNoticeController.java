package org.avni.server.web.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.service.consent.ConsentNoticeDomainSample;
import org.avni.server.service.consent.ConsentNoticeTree;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.service.consent.NoticeChangeListService;
import org.avni.server.service.consent.NoticeSaveRefused;
import org.avni.server.service.consent.NoticeSaveResult;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.ReactAdminUtil;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * A subject type's notice versions for the Consent Notices page (avni-webapp#1868). Reads need a signed-in user;
 * every write needs Edit consent notice, checked in ConsentNoticeVersionService. avniproject/avni-server#1140 extends
 * the create and single-version responses with the notice's parts.
 */
@RestController
@RequestMapping("/web/consentNoticeVersion")
public class ConsentNoticeController {
    private final ConsentNoticeVersionService versionService;
    private final ConsentNoticeTreeService treeService;
    private final ConsentNoticeDomainSample domainSample;
    private final NoticeChangeListService changeListService;

    public ConsentNoticeController(ConsentNoticeVersionService versionService, ConsentNoticeTreeService treeService, ConsentNoticeDomainSample domainSample,
                                   NoticeChangeListService changeListService) {
        this.versionService = versionService;
        this.treeService = treeService;
        this.domainSample = domainSample;
        this.changeListService = changeListService;
    }

    @GetMapping
    @Transactional(readOnly = true)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public List<Map<String, Object>> list(@RequestParam String subjectTypeUuid) {
        List<ConsentNoticeVersion> versions = versionService.list(subjectTypeUuid);
        Map<Long, PublishedConsentNotice> notices = versionService.publishedNotices(versions);
        return versions.stream().map(version -> summary(version, notices.get(version.getId()))).collect(Collectors.toList());
    }

    @PostMapping
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public Map<String, Object> createDraft(@RequestParam String subjectTypeUuid, @RequestParam(required = false) String domain) {
        ConsentNoticeVersion draft = versionService.createDraft(subjectTypeUuid);
        if (domain != null) domainSample.fill(draft, domain);
        ConsentNoticeTree tree = treeService.read(draft);
        return withTree(draft, null, tree, treeService.warnings(tree));
    }

    @GetMapping("/{uuid}")
    @Transactional(readOnly = true)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public Map<String, Object> get(@PathVariable String uuid) {
        ConsentNoticeVersion version = versionService.get(uuid);
        ConsentNoticeTree tree = treeService.read(version);
        return withTree(version, versionService.publishedNotices(List.of(version)).get(version.getId()), tree, treeService.warnings(tree));
    }

    /**
     * Saves the draft's parts whole (avniproject/avni-server#1140). A refusal over items answers every problem in
     * {@code problems}, each naming its element and field.
     */
    @PutMapping("/{uuid}")
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public Map<String, Object> save(@PathVariable String uuid, @RequestBody ConsentNoticeTreeContract contract) {
        ConsentNoticeTreeService.SavedTree saved = treeService.save(uuid, contract);
        return withTree(saved.tree().version(), null, saved.tree(), saved.warnings());
    }

    /**
     * What changed in a draft since the live notice, item by item, with the suggested label and consent-again choice,
     * for the publish dialog (avniproject/avni-server#1155). With no live notice: no changes, {@code <year>.1.0}, and
     * ask people again. A published version is refused.
     */
    @GetMapping("/{uuid}/changes")
    @Transactional(readOnly = true)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public NoticeChangeListService.ChangeList changes(@PathVariable String uuid) {
        return changeListService.changes(uuid);
    }

    @PostMapping("/{uuid}/clone")
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public Map<String, Object> cloneToDraft(@PathVariable String uuid) {
        return summary(versionService.cloneToDraft(uuid), null);
    }

    @PostMapping("/{uuid}/publish")
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public Map<String, Object> publish(@PathVariable String uuid, @RequestBody PublishRequest request) {
        if (request.reconsentRequired() == null) throw new BadRequestError("Choose whether people must consent again");
        PublishedConsentNotice notice = versionService.publish(uuid, request.versionLabel(), request.reconsentRequired(), request.version());
        return summary(notice.getConsentNoticeVersion(), notice);
    }

    /**
     * version: optional; the draft's version the publish dialog showed. When given and the draft has changed since,
     * the publish is refused.
     */
    public record PublishRequest(String versionLabel, Boolean reconsentRequired, Integer version) {
    }

    /**
     * The summary, then the version's parts and the warnings about them (avniproject/avni-server#1140).
     */
    private static Map<String, Object> withTree(ConsentNoticeVersion version, PublishedConsentNotice notice, ConsentNoticeTree tree,
                                                List<NoticeSaveResult.NoticeWarning> warnings) {
        Map<String, Object> answer = summary(version, notice);
        ConsentNoticeTreeJson.addTo(answer, tree, warnings);
        return answer;
    }

    /**
     * One shape for every answer. status is draft for a draft, and its notice's live or superseded once published.
     */
    private static Map<String, Object> summary(ConsentNoticeVersion version, PublishedConsentNotice notice) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("uuid", version.getUuid());
        summary.put("subjectTypeUuid", version.getSubjectType().getUuid());
        summary.put("status", notice == null ? ConsentNoticeVersion.Status.draft.name() : notice.getStatus().name());
        summary.put("versionLabel", version.getVersionLabel());
        summary.put("versionOrder", version.getVersionOrder());
        summary.put("clonedFromUuid", version.getClonedFrom() == null ? null : version.getClonedFrom().getUuid());
        summary.put("templateSetUuid", version.getTemplateSet().getUuid());
        summary.put("publishedDateTime", notice == null ? null : notice.getPublishedDateTime());
        summary.put("publishedNoticeUuid", notice == null ? null : notice.getUuid());
        summary.put("reconsentRequired", notice == null ? null : notice.isReconsentRequired());
        summary.put("completeLanguages", notice == null ? null : notice.getCompleteLanguages());
        summary.put("version", version.getVersion());
        return summary;
    }

    /**
     * Local, as ConsentTemplateSetController and OrganisationConfigController do: ErrorInterceptors answers these with
     * a stack trace or an empty body, so the page could not show why a write was refused. {message} is what it reads.
     */
    @ExceptionHandler(BadRequestError.class)
    public ResponseEntity<Object> badRequest(BadRequestError e) {
        return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }

    @ExceptionHandler(NoticeSaveRefused.class)
    public ResponseEntity<Object> saveRefused(NoticeSaveRefused e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", e.getMessage());
        body.put("problems", e.getProblems());
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(AvniAccessException.class)
    public ResponseEntity<Object> forbidden(AvniAccessException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Object> notFound(EntityNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }
}
