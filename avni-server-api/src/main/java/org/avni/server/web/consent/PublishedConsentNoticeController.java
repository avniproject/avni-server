package org.avni.server.web.consent;

import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.service.consent.PublishedConsentNoticeService;
import org.avni.server.web.RestControllerResourceProcessor;
import org.avni.server.web.response.consent.PublishedConsentNoticeResponse;
import org.avni.server.web.response.consent.PublishedConsentNoticeSummary;
import org.joda.time.DateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Published notices for phones (the sync pull) and for the Data Entry App. Only the sync route sits under
 * /publishedConsentNotice: the bare collection and the by-id address stay unmapped, so no published notice can be
 * read or written through an address the framework derives.
 */
@RestController
public class PublishedConsentNoticeController implements RestControllerResourceProcessor<PublishedConsentNotice> {
    static final String NO_LIVE_NOTICE = "No live notice for this subject type.";

    private final PublishedConsentNoticeService service;

    @Autowired
    public PublishedConsentNoticeController(PublishedConsentNoticeService service) {
        this.service = service;
    }

    @GetMapping("/publishedConsentNotice/search/lastModified")
    @PreAuthorize("hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public CollectionModel<EntityModel<PublishedConsentNotice>> getForSync(
            @RequestParam("lastModifiedDateTime") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime lastModifiedDateTime,
            @RequestParam("now") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime now,
            Pageable pageable) {
        return wrap(service.syncPage(lastModifiedDateTime, now, pageable));
    }

    /**
     * The live notice of the user's own organisation for the subject type.
     */
    @GetMapping("/web/publishedConsentNotice/live")
    @PreAuthorize("hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public ResponseEntity<?> live(@RequestParam String subjectTypeUuid) {
        return service.live(subjectTypeUuid)
                .<ResponseEntity<?>>map(notice -> ResponseEntity.ok(PublishedConsentNoticeResponse.from(notice)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("message", NO_LIVE_NOTICE)));
    }

    /**
     * Every published notice of the user's own organisation for the subject type, live and replaced, newest first,
     * without their text. An unknown subject type has none.
     */
    @GetMapping("/web/publishedConsentNotice")
    @PreAuthorize("hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public List<PublishedConsentNoticeSummary> list(@RequestParam String subjectTypeUuid) {
        return service.listFor(subjectTypeUuid).stream().map(PublishedConsentNoticeSummary::from).toList();
    }

    @Override
    public EntityModel<PublishedConsentNotice> process(EntityModel<PublishedConsentNotice> resource) {
        PublishedConsentNotice notice = resource.getContent();
        resource.removeLinks();
        resource.add(Link.of(notice.getSubjectType().getUuid(), "subjectTypeUUID"));
        return resource;
    }
}
