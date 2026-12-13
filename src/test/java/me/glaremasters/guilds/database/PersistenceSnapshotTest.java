package me.glaremasters.guilds.database;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PersistenceSnapshotTest {

    @Test
    void copiesSerializedRecordsAtCaptureTime() {
        Map<String, String> guilds = new LinkedHashMap<>();
        guilds.put("guild-id", "{\"name\":\"before\"}");
        List<me.glaremasters.guilds.cooldowns.Cooldown> cooldowns = new ArrayList<>();
        PersistenceSnapshot snapshot = new PersistenceSnapshot(guilds, Map.of(), Map.of(), cooldowns);

        guilds.put("guild-id", "{\"name\":\"after\"}");
        guilds.put("another-id", "{}");
        cooldowns.clear();

        assertEquals(Map.of("guild-id", "{\"name\":\"before\"}"), snapshot.getGuilds());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.getGuilds().put("later", "{}"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.getCooldowns().clear());
    }
}
