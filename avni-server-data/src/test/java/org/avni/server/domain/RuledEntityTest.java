package org.avni.server.domain;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RuledEntityTest {

    @Test
    void equalsAndHashCode_basedOnUuidAndType() {
        RuledEntity a = new RuledEntity();
        a.setUuid("my-uuid");
        a.setType(RuledEntityType.Checklists);

        RuledEntity b = new RuledEntity();
        b.setUuid("my-uuid");
        b.setType(RuledEntityType.Checklists);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());

        // different uuid
        RuledEntity c = new RuledEntity();
        c.setUuid("other-uuid");
        c.setType(RuledEntityType.Checklists);
        assertNotEquals(a, c);

        // different type
        RuledEntity d = new RuledEntity();
        d.setUuid("my-uuid");
        d.setType(RuledEntityType.ViewFilter);
        assertNotEquals(a, d);

        // both null
        RuledEntity e = new RuledEntity();
        assertEquals(a, e); // both have null uuid and null type; equals returns true if both fields equal null
        // Actually Objects.equals handles null; a.hashCode() uses Objects.hash(uuid,type) => 0 if both null;
        // So equals should be true per our implementation
        assertEquals(a.hashCode(), e.hashCode());
    }
}
