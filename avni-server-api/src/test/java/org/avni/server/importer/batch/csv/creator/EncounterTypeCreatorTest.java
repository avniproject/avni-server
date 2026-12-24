package org.avni.server.importer.batch.csv.creator;

import org.avni.server.dao.EncounterTypeRepository;
import org.avni.server.importer.batch.csv.RowRejectedException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;

public class EncounterTypeCreatorTest {
    private final EncounterTypeCreator encounterTypeCreator = new EncounterTypeCreator(mock(EncounterTypeRepository.class));

    @Test
    public void aMissingEncounterTypeRejectsTheRow() {
        RowRejectedException exception = assertThrows(RowRejectedException.class, () -> encounterTypeCreator.getEncounterType("", "Encounter Type"));

        assertEquals("'Encounter Type' is required", exception.getMessage());
    }

    @Test
    public void anUnknownEncounterTypeRejectsTheRow() {
        RowRejectedException exception = assertThrows(RowRejectedException.class, () -> encounterTypeCreator.getEncounterType("Unknown", "Encounter Type"));

        assertEquals("'Encounter Type' 'Unknown' is required", exception.getMessage());
    }
}
