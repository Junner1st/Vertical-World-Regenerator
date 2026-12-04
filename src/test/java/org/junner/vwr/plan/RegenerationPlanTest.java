package org.junner.vwr.plan;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegenerationPlanTest {
    private final Gson gson = new Gson();

    @Test
    void omitsHeightUntilItIsExplicitlyConfigured() {
        RegenerationPlan plan = new RegenerationPlan();
        String json = gson.toJson(plan);
        assertFalse(json.contains("\"min_y\""));
        assertFalse(json.contains("\"max_y\""));
        assertTrue(json.contains("\"max_inflight_chunks\":64"));
        assertTrue(json.contains("\"checkpoint_interval_seconds\":30"));
        RegenerationPlan restored = gson.fromJson(json, RegenerationPlan.class);
        restored.validate();
        assertThrows(IllegalArgumentException.class, restored::requireHeightRange);
    }

    @Test
    void acceptsAnExplicitHeightRange() {
        RegenerationPlan plan = new RegenerationPlan();
        plan.regeneration.minY = 64;
        plan.regeneration.maxY = 80;
        plan.regeneration.heightSelected = true;
        plan.validate();
        plan.requireHeightRange();
        assertEquals(64, gson.fromJson(gson.toJson(plan), RegenerationPlan.class).regeneration.minY);
    }

    @Test
    void rejectsAPartialHeightRange() {
        RegenerationPlan plan = new RegenerationPlan();
        plan.regeneration.minY = 64;
        assertThrows(IllegalArgumentException.class, plan::validate);
    }

    @Test
    void requiresLegacyPlansToConfirmTheirSavedHeight() {
        RegenerationPlan plan = gson.fromJson("{\"regeneration\":{\"min_y\":272,\"max_y\":527}}", RegenerationPlan.class);
        plan.validate();
        assertThrows(IllegalArgumentException.class, plan::requireHeightRange);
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

    @Test
    void validatesStructureConflictModes() {
        RegenerationPlan plan = new RegenerationPlan();
        assertTrue(gson.toJson(plan).contains("\"structure_conflict_mode\":\"fail\""));
        for (String mode : new String[]{"fail", "force", "erode"}) {
            plan.regeneration.structureConflictMode = mode;
            plan.validate();
        }
        plan.regeneration.structureConflictMode = "unknown";
        assertThrows(IllegalArgumentException.class, plan::validate);
        plan.regeneration.structureConflictMode = "erode";
        plan.regeneration.mergeStructures = false;
        assertThrows(IllegalArgumentException.class, plan::validate);
    }
}
