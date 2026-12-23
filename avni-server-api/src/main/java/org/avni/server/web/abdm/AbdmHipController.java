package org.avni.server.web.abdm;

import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.service.abdm.AbdmAccess;
import org.avni.server.service.abdm.AbdmSubjectAccess;
import org.avni.server.service.abdm.eka.EkaHipService;
import org.avni.server.service.abdm.hip.AbdmHipLinkingService;
import org.avni.server.service.accessControl.AccessControlService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

// The webapp's HIP screens: patients with an ABHA, their visits as care contexts, linking them through Eka, and queueing
// again visits given up when their tries ran out.
// Each endpoint checks ShareAbdmRecords, then answers 404 unless the organisation's record sharing is on (AbdmAccess). A
// patient is listed, opened and linked only by a user who may view their subject type (AbdmSubjectAccess).
// Not @Transactional: linking calls Eka, and its webhook must see what was written before the call.
@RestController
public class AbdmHipController {
    private final AbdmHipLinkingService linkingService;
    private final EkaHipService ekaHipService;
    private final AccessControlService accessControlService;
    private final AbdmAccess access;
    private final AbdmSubjectAccess subjectAccess;

    public AbdmHipController(AbdmHipLinkingService linkingService, EkaHipService ekaHipService,
                             AccessControlService accessControlService, AbdmAccess access, AbdmSubjectAccess subjectAccess) {
        this.linkingService = linkingService;
        this.ekaHipService = ekaHipService;
        this.accessControlService = accessControlService;
        this.access = access;
        this.subjectAccess = subjectAccess;
    }

    @GetMapping("/web/abdm/hip/patients")
    @PreAuthorize("hasAnyAuthority('user')")
    public List<Map<String, Object>> patients() {
        accessControlService.checkPrivilege(PrivilegeType.ShareAbdmRecords);
        access.requireRecordSharingOn();
        return linkingService.patientsWithAbha(subjectAccess.viewableSubjectTypeIds());
    }

    @GetMapping("/web/abdm/hip/subjects/{uuid}/care-contexts")
    @PreAuthorize("hasAnyAuthority('user')")
    public List<Map<String, Object>> careContexts(@PathVariable("uuid") String uuid) {
        accessControlService.checkPrivilege(PrivilegeType.ShareAbdmRecords);
        access.requireRecordSharingOn();
        subjectAccess.requireViewable(uuid);
        return linkingService.careContexts(uuid);
    }

    @PostMapping("/web/abdm/hip/subjects/{uuid}/link")
    @PreAuthorize("hasAnyAuthority('user')")
    public List<Map<String, Object>> link(@PathVariable("uuid") String uuid) {
        accessControlService.checkPrivilege(PrivilegeType.ShareAbdmRecords);
        access.requireRecordSharingOn();
        subjectAccess.requireViewable(uuid);
        return ekaHipService.linkCareContexts(uuid);
    }

    // The status page's action: visits given up when their tries ran out, as when Eka failed for everyone, are queued
    // again; {requeued: how many}.
    @PostMapping("/web/abdm/hip/requeue-failed")
    @PreAuthorize("hasAnyAuthority('user')")
    public Map<String, Integer> requeueFailed() {
        accessControlService.checkPrivilege(PrivilegeType.ShareAbdmRecords);
        access.requireRecordSharingOn();
        return Map.of("requeued", linkingService.requeueGivenUp());
    }
}
