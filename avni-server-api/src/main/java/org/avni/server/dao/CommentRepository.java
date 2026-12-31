package org.avni.server.dao;

import jakarta.persistence.criteria.*;
import org.avni.server.domain.AddressLevel;
import org.avni.server.domain.Comment;
import org.avni.server.domain.Individual;
import org.avni.server.framework.security.UserContextHolder;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

@Repository
@RepositoryRestResource(collectionResourceRel = "comment", path = "comment", exported = false)
public interface CommentRepository extends TransactionalDataRepository<Comment>, FindByLastModifiedDateTime<Comment>, OperatingIndividualScopeAwareRepository<Comment>, SubjectTreeItemRepository {

    List<Comment> findByIsVoidedFalseAndCommentThreadIdOrderByLastModifiedDateTimeAscIdAsc(Long threadId);

    default Specification<Comment> syncStrategySpecification(SyncParameters syncParameters) {
        return (Root<Comment> root, CriteriaQuery<?> query, CriteriaBuilder cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Join<Comment, Individual> individualJoin = root.join("subject");
            predicates.add(cb.equal(individualJoin.get("subjectType").get("id"), syncParameters.getTypeId()));
            addSyncStrategyPredicates(syncParameters, cb, predicates, individualJoin, query);
            sortByIdWithinAnAssignedSubject(syncParameters, root, query, cb);
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    @Override
    default boolean isEntityChanged(SyncParameters syncParameters){
        return count(syncEntityChangedAuditSpecification(syncParameters)
                .and(syncStrategySpecification(syncParameters))
                .and(syncDisabledSpecification())
        ) > 0;
    }

    @Modifying(clearAutomatically = true)
    @Query(value = "update comment c set last_modified_date_time = (current_timestamp + c.id * (interval '1 millisecond')/1000), last_modified_by_id = :lastModifiedById" +
            " where c.subject_id = :individualId", nativeQuery = true)
    void setChangedForSync(Long individualId, Long lastModifiedById);
    default void setChangedForSync(Individual individual) {
        this.setChangedForSync(individual.getId(), UserContextHolder.getUserId());
    }

    @Modifying
    @Query(value = "update comment e set is_voided = true, last_modified_date_time = (current_timestamp + random() * 5000 * (interval '1 millisecond')), last_modified_by_id = :lastModifiedById " +
            "from individual i" +
            " where i.address_id = :addressId and i.id = e.subject_id and e.is_voided = false", nativeQuery = true)
    void voidSubjectItemsAt(Long addressId, Long lastModifiedById);
    default void voidSubjectItemsAt(AddressLevel address) {
        this.voidSubjectItemsAt(address.getId(), UserContextHolder.getUserId());
    }
}
