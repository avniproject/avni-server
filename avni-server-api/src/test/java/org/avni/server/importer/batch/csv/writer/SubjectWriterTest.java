package org.avni.server.importer.batch.csv.writer;

import org.avni.server.domain.AddressLevelTypes;
import org.avni.server.domain.Individual;
import org.avni.server.importer.batch.csv.RowRejectedException;
import org.avni.server.importer.batch.csv.creator.AddressLevelCreator;
import org.avni.server.importer.batch.model.Row;
import org.junit.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SubjectWriterTest {
    private final AddressLevelCreator addressLevelCreator = mock(AddressLevelCreator.class);
    private final SubjectWriter subjectWriter = new SubjectWriter(null, null, null, null, null, null, null, null, addressLevelCreator, null, null, null);
    private final List<String> errorMessages = new ArrayList<>();

    @Test
    public void anAddressThatIsNotFoundIsAddedToTheRowsErrors() {
        when(addressLevelCreator.findAddressLevel(any(), any())).thenThrow(new RowRejectedException("'Address' not found: Village"));

        setAddressLevel();

        assertEquals(List.of("'Address' not found: Village"), errorMessages);
    }

    @Test
    public void anUnexpectedErrorWhileFindingTheAddressIsNotTurnedIntoARowError() {
        when(addressLevelCreator.findAddressLevel(any(), any())).thenThrow(new QueryTimeoutException("timed out"));

        assertThrows(QueryTimeoutException.class, this::setAddressLevel);
    }

    private void setAddressLevel() {
        ReflectionTestUtils.invokeMethod(subjectWriter, "setAddressLevel",
                new Row(new String[]{}, new String[]{}), new Individual(), new AddressLevelTypes(), errorMessages);
    }
}
