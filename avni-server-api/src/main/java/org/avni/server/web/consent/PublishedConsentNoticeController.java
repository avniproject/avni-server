package org.avni.server.web.consent;

import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.service.consent.PublishedConsentNoticeService;
import org.avni.server.web.RestControllerResourceProcessor;
import org.joda.time.DateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Published notices for phones (the sync pull) and for the Data Entry App. Only the sync route sits under
 * /publishedConsentNotice: the bare collection and the by-id address stay unmapped, so no published notice can be
 * read or written through an address the framework derives.
 */
@RestController
public class PublishedConsentNoticeController implements RestControllerResourceProcessor<PublishedConsentNotice> {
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

    @Override
    public EntityModel<PublishedConsentNotice> process(EntityModel<PublishedConsentNotice> resource) {
        PublishedConsentNotice notice = resource.getContent();
        resource.removeLinks();
        resource.add(Link.of(notice.getSubjectType().getUuid(), "subjectTypeUUID"));
        return resource;
    }
}
