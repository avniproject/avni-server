package org.avni.server.dao.consent;

import jakarta.persistence.criteria.*;
import org.avni.server.dao.OperatingIndividualScopeAwareRepository;
import org.avni.server.dao.SyncParameters;
import org.avni.server.domain.CHSEntity;
import org.avni.server.domain.Individual;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.framework.security.UserContextHolder;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.avni.server.dao.sync.TransactionDataCriteriaBuilderUtil.joinUserSubjectAssignment;

/**
 * Which consents and withdrawals a phone receives for a subject type (avniproject/avni-server#1146): those of people
 * of that subject type, in the user's registration addresses and sync concept values, read from the columns the record
 * copies from the person, so a record follows the person when they move.
 * <p>
 * For a directly assignable subject type, only people with a live assignment to the user, and a record is new to the
 * phone when either it or the assignment changed since the last sync. A person newly assigned to the user so brings
 * their older records, and an unchanged pull returns nothing.
 */
class ConsentSyncSpecification {
    private ConsentSyncSpecification() {
    }

    static <T extends CHSEntity> Specification<T> strategy(OperatingIndividualScopeAwareRepository<T> repository, SyncParameters syncParameters) {
        return (Root<T> root, CriteriaQuery<?> query, CriteriaBuilder cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            SubjectType subjectType = syncParameters.getSubjectType();
            Join<T, Individual> individual = root.join("individual");
            predicates.add(cb.equal(individual.get("subjectType").get("id"), syncParameters.getTypeId()));
            if (subjectType.isShouldSyncByLocation()) {
                List<Long> addressLevels = syncParameters.getAddressLevels();
                if (!addressLevels.isEmpty()) {
                    CriteriaBuilder.In<Long> inAddresses = cb.in(root.get("addressId"));
                    addressLevels.forEach(inAddresses::value);
                    predicates.add(inAddresses);
                } else {
                    predicates.add(cb.equal(root.get("id"), cb.literal(0)));
                }
            }
            if (subjectType.isDirectlyAssignable()) {
                User user = UserContextHolder.getUserContext().getUser();
                Join<Object, Object> assignment = joinUserSubjectAssignment(individual);
                predicates.add(cb.equal(assignment.get("user"), user));
                predicates.add(cb.equal(assignment.get("isVoided"), false));
                Expression<Date> changed = cb.function("greatest", Date.class, root.get("lastModifiedDateTime"), assignment.get("lastModifiedDateTime"));
                predicates.add(cb.between(changed, cb.literal(syncParameters.getLastModifiedDateTime().toDate()), cb.literal(syncParameters.getNow().toDate())));
                query.orderBy(cb.asc(changed), cb.asc(root.get("id")));
            }
            repository.addSyncAttributeConceptPredicate(cb, predicates, root, syncParameters, "syncConcept1Value", "syncConcept2Value");
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    // The base audit filter drops the time filter for a directly assignable subject type; the strategy holds it instead.
    static boolean usesStrategyTimeFilter(SyncParameters syncParameters) {
        return syncParameters.getSubjectType() != null && syncParameters.getSubjectType().isDirectlyAssignable();
    }

    static <T extends CHSEntity> Specification<T> noFilter() {
        return (root, query, cb) -> cb.conjunction();
    }
}
