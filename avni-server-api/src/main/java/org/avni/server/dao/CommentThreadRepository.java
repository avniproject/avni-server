package org.avni.server.dao;

import jakarta.persistence.criteria.*;
import org.avni.server.domain.AddressLevel;
import org.avni.server.domain.Comment;
import org.avni.server.domain.CommentThread;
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
@RepositoryRestResource(collectionResourceRel = "commentThread", path = "commentThread", exported = false)
public interface CommentThreadRepository extends TransactionalDataRepository<CommentThread>, FindByLastModifiedDateTime<CommentThread>, OperatingIndividualScopeAwareRepository<CommentThread>, SubjectTreeItemRepository {

    default Specification<CommentThread> syncStrategySpecification(SyncParameters syncParameters) {
        return (Root<CommentThread> root, CriteriaQuery<?> query, CriteriaBuilder cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Join<CommentThread, Comment> commentJoin = root.join("comments", JoinType.LEFT);
            Join<Comment, Individual> individualJoin = commentJoin.join("subject");
            predicates.add(cb.equal(individualJoin.get("subjectType").get("id"), syncParameters.getTypeId()));
            addSyncStrategyPredicates(syncParameters, cb, predicates, individualJoin, query);
            sortByIdWithinAnAssignedSubject(syncParameters, root, query, cb);
            predicates.add(isFirstCommentOfThreadOnSubject(query, cb, commentJoin));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * The join gives one row per comment. This keeps one of them, so that a thread with several comments is not repeated.
     * DISTINCT cannot be used, because for directly assignable subject types the sort is on a column that is not selected.
     */
    private static Predicate isFirstCommentOfThreadOnSubject(CriteriaQuery<?> query, CriteriaBuilder cb, Join<CommentThread, Comment> commentJoin) {
        Subquery<Long> earlierComment = query.subquery(Long.class);
        Root<Comment> earlier = earlierComment.from(Comment.class);
        earlierComment.select(cb.literal(1L)).where(
                cb.equal(earlier.get("subject"), commentJoin.get("subject")),
                cb.equal(earlier.get("commentThread"), commentJoin.get("commentThread")),
                cb.lessThan(earlier.<Long>get("id"), commentJoin.<Long>get("id")));
        return cb.not(cb.exists(earlierComment));
    }

    @Override
    default boolean isEntityChanged(SyncParameters syncParameters){
        return count(syncEntityChangedAuditSpecification(syncParameters)
                .and(syncStrategySpecification(syncParameters))
                .and(syncDisabledSpecification())
        ) > 0;
    }

    List<CommentThread> findDistinctByIsVoidedFalseAndCommentsIsVoidedFalseAndComments_SubjectOrderByOpenDateTimeDescIdDesc(Individual subject);

    /**
     * Sends the thread again with a comment on it, because another phone may not have the thread.
     * Call it before saving the comment, so that the thread is not dated after the comment.
     * Nothing on a subject with sync disabled is sent, and the database refuses the update if the thread is not marked so too.
     */
    default void setChangedForSync(CommentThread commentThread, Individual subject) {
        if (subject.isSyncDisabled()) return;
        commentThread.updateAudit();
        saveAndFlush(commentThread);
    }

    // No offset by id as in the other entities, so that a thread is never dated after its comments.
    @Modifying(clearAutomatically = true)
    @Query(value = "update comment_thread ct set last_modified_date_time = current_timestamp, last_modified_by_id = :lastModifiedById" +
            " from comment c where c.comment_thread_id = ct.id and c.subject_id = :individualId and c.sync_disabled = false", nativeQuery = true)
    void setChangedForSync(Long individualId, Long lastModifiedById);
    default void setChangedForSync(Individual individual) {
        this.setChangedForSync(individual.getId(), UserContextHolder.getUserId());
    }

    @Modifying
    @Query(value = "update comment_thread e set is_voided = true, last_modified_date_time = (current_timestamp + random() * 5000 * (interval '1 millisecond')), last_modified_by_id = :lastModifiedById " +
            "from individual i, comment c" +
            " where c.subject_id = i.id and i.address_id = :addressId and e.id = c.comment_thread_id and e.is_voided = false", nativeQuery = true)
    void voidSubjectItemsAt(Long addressId, Long lastModifiedById);
    default void voidSubjectItemsAt(AddressLevel address) {
        this.voidSubjectItemsAt(address.getId(), UserContextHolder.getUserId());
    }
}
