package org.avni.server.service.consent;

import org.avni.server.dao.OperatingIndividualScopeAwareRepository;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.Consent;
import org.avni.server.domain.sync.SyncEntityName;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.ScopeAwareService;
import org.joda.time.DateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Whether a phone has consents to pull for a subject type (avniproject/avni-server#1146).
 */
@Service
public class ConsentSyncService implements ScopeAwareService<Consent> {
    private final SubjectTypeRepository subjectTypeRepository;
    private final ConsentRepository repository;

    @Autowired
    public ConsentSyncService(SubjectTypeRepository subjectTypeRepository, ConsentRepository repository) {
        this.subjectTypeRepository = subjectTypeRepository;
        this.repository = repository;
    }

    @Override
    public boolean isScopeEntityChanged(DateTime lastModifiedDateTime, String subjectTypeUUID) {
        SubjectType subjectType = subjectTypeRepository.findByUuid(subjectTypeUUID);
        User user = UserContextHolder.getUserContext().getUser();
        return subjectType != null && isChangedBySubjectTypeRegistrationLocationType(user, lastModifiedDateTime, subjectType.getId(), subjectType, SyncEntityName.Consent);
    }

    @Override
    public OperatingIndividualScopeAwareRepository<Consent> repository() {
        return repository;
    }
}
