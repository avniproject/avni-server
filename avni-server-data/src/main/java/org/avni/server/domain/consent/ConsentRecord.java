package org.avni.server.domain.consent;

import org.avni.server.domain.Individual;
import org.avni.server.domain.ObservationCollection;
import org.avni.server.domain.SubjectType;
import org.joda.time.DateTime;

/**
 * What a consent and a withdrawal share when they are stored: the person they belong to, the columns copied from that
 * person, and the fields every route fills (avniproject/avni-server#1146).
 */
public interface ConsentRecord {
    String getUuid();

    Individual getIndividual();

    void setIndividual(Individual individual);

    DateTime getSavedDateTime();

    void setSavedDateTime(DateTime savedDateTime);

    String getSource();

    void setSource(String source);

    void setObservations(ObservationCollection observations);

    void setAddressId(Long addressId);

    void setSyncDisabled(boolean syncDisabled);

    void addConceptSyncAttributeValues(SubjectType subjectType, ObservationCollection observations);
}
