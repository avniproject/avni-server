package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.consent.ConsentTemplateSet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RepositoryRestResource(collectionResourceRel = "consentTemplateSet", path = "consentTemplateSet", exported = false)
public interface ConsentTemplateSetRepository extends CHSRepository<ConsentTemplateSet> {
    ConsentTemplateSet findByName(String name);

    List<ConsentTemplateSet> findAllByIsVoidedFalseOrderByNameAsc();

    ConsentTemplateSet findFirstByStatusAndIsVoidedFalseOrderByReleasedDateTimeDescIdDesc(ConsentTemplateSet.Status status);

    default ConsentTemplateSet findLatestReleased() {
        return findFirstByStatusAndIsVoidedFalseOrderByReleasedDateTimeDescIdDesc(ConsentTemplateSet.Status.released);
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ConsentTemplateSet s where s.uuid = :uuid")
    ConsentTemplateSet findByUuidForUpdate(@Param("uuid") String uuid);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ConsentTemplateSet s where s.name = :name")
    ConsentTemplateSet findByNameForUpdate(@Param("name") String name);
}
