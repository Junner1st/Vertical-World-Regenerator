package org.junner.vwr.plan;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegenerationPlanTest {
    private final Gson gson = new Gson();

    @Test
    void writesTheDocumentedNestedConfiguration() {
        RegenerationPlan plan = new RegenerationPlan();
        String json = gson.toJson(plan);
        assertTrue(json.contains("\"min_y\":272"));
        assertTrue(json.contains("\"max_inflight_chunks\":64"));
        assertTrue(json.contains("\"checkpoint_interval_seconds\":30"));
        assertEquals(272, gson.fromJson(json, RegenerationPlan.class).regeneration.minY);
    }

    @Test
    void rejectsDisablingRequiredSafetySteps() {
        RegenerationPlan plan = new RegenerationPlan();
        plan.safety.backup = false;
        assertThrows(IllegalArgumentException.class, plan::validate);
    }

    @Test
    void rejectsMissingSelectionAsInvalidConfiguration() {
        RegenerationPlan plan = gson.fromJson("{\"selection\":null}", RegenerationPlan.class);
        assertThrows(IllegalArgumentException.class, plan::validate);
    }

    @Test
    void rejectsMissingDimensionAsInvalidConfiguration() {
        RegenerationPlan plan = gson.fromJson("{\"dimension\":null}", RegenerationPlan.class);
        assertThrows(IllegalArgumentException.class, plan::validate);
    }
}
