package org.avni.server.service.consent;

import org.avni.server.dao.OperatingIndividualScopeAwareRepository;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentWithdrawalRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentWithdrawal;
import org.avni.server.domain.sync.SyncEntityName;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.ScopeAwareService;
import org.joda.time.DateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Whether a phone has withdrawals to pull for a subject type (avniproject/avni-server#1146).
 */
@Service
public class ConsentWithdrawalSyncService implements ScopeAwareService<ConsentWithdrawal> {
    private final SubjectTypeRepository subjectTypeRepository;
    private final ConsentWithdrawalRepository repository;

    @Autowired
    public ConsentWithdrawalSyncService(SubjectTypeRepository subjectTypeRepository, ConsentWithdrawalRepository repository) {
        this.subjectTypeRepository = subjectTypeRepository;
        this.repository = repository;
    }

    @Override
    public boolean isScopeEntityChanged(DateTime lastModifiedDateTime, String subjectTypeUUID) {
        SubjectType subjectType = subjectTypeRepository.findByUuid(subjectTypeUUID);
        User user = UserContextHolder.getUserContext().getUser();
        return subjectType != null && isChangedBySubjectTypeRegistrationLocationType(user, lastModifiedDateTime, subjectType.getId(), subjectType, SyncEntityName.ConsentWithdrawal);
    }

    @Override
    public OperatingIndividualScopeAwareRepository<ConsentWithdrawal> repository() {
        return repository;
    }
}
