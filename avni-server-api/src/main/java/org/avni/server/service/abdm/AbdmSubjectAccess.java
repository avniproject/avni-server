package org.avni.server.service.abdm;

import org.avni.server.dao.IndividualRepository;
import org.avni.server.domain.Individual;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.service.abdm.hip.AbdmRequestException;
import org.avni.server.service.accessControl.AccessControlService;
import org.springframework.stereotype.Component;

import java.util.Set;

// Which patients the signed-in user may see on the ABDM screens: those of the subject types they may view, as everywhere
// else in Avni. For web requests only: the background jobs act as the organisation's system user, whose own view of
// subjects must not decide what gets linked, so nothing they call checks this.
@Component
public class AbdmSubjectAccess {
    private final AccessControlService accessControlService;
    private final IndividualRepository individualRepository;
    private final AbdmOrgContext orgContext;

    public AbdmSubjectAccess(AccessControlService accessControlService, IndividualRepository individualRepository, AbdmOrgContext orgContext) {
        this.accessControlService = accessControlService;
        this.individualRepository = individualRepository;
        this.orgContext = orgContext;
    }

    // Empty when the user may view none.
    public Set<Long> viewableSubjectTypeIds() {
        return accessControlService.getSubjectTypeIdsWithPrivilege(PrivilegeType.ViewSubject);
    }

    // 404 when there is no such patient; 403 when the user may not view their subject type.
    public void requireViewable(String subjectUuid) {
        orgContext.inReadOnlyTransaction(() -> {
            Individual individual = individualRepository.findByUuid(subjectUuid);
            if (individual == null || individual.isVoided()) throw AbdmRequestException.notFound("Subject not found");
            accessControlService.checkSubjectPrivilege(PrivilegeType.ViewSubject, individual);
            return null;
        });
    }
}
