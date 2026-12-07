package com.ycom.ai;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DuelingQNetTest {

    private record GoldenCase(String name, float[] state, float[] rawQ, float[] maskedQ, int action) {}

    @Test
    void pureJavaInferenceMatchesPyTorchGoldenVectorsWithinFloatPrecision() throws Exception {
        DuelingQNet net = DuelingQNet.loadDefault();
        assertEquals(EndlessV3Observer.INPUT_SIZE, net.inputSize());
        assertEquals(3, net.ticksPerAction());
        assertEquals(EndlessV3Observer.ACTION_COUNT, net.actionCount());

        List<GoldenCase> cases = loadGoldenCases();
        assertEquals(6, cases.size());

        for (GoldenCase tc : cases) {
            float[] actualRaw = net.forwardRaw(tc.state());
            float[] actualMasked = net.maskValidActions(actualRaw, tc.state());
            int actualAction = net.chooseAction(tc.state());

            assertEquals(tc.rawQ().length, actualRaw.length, tc.name());
            for (int a = 0; a < actualRaw.length; a++) {
                final int actionIdx = a;
                float diff = Math.abs(actualRaw[actionIdx] - tc.rawQ()[actionIdx]);
                assertTrue(diff < 1e-5f,
                        () -> tc.name() + " rawQ[" + actionIdx + "] diff=" + diff
                                + " expected=" + tc.rawQ()[actionIdx] + " actual=" + actualRaw[actionIdx]);
                if (Float.isInfinite(tc.maskedQ()[actionIdx])) {
                    assertTrue(actualMasked[actionIdx] == Float.NEGATIVE_INFINITY,
                            () -> tc.name() + " expected -INF at action " + actionIdx);
                } else {
                    float mDiff = Math.abs(actualMasked[actionIdx] - tc.maskedQ()[actionIdx]);
                    assertTrue(mDiff < 1e-5f, () -> tc.name() + " maskedQ[" + actionIdx + "] diff=" + mDiff);
                }
            }
            assertEquals(tc.action(), actualAction, tc.name());
        }
    }

    @Test
    void roofSidestepMaskRespectsPhysicalHeightClearance() {
        DuelingQNet net = DuelingQNet.loadDefault();
        float[] state = new float[EndlessV3Observer.INPUT_SIZE];
        state[12] = 1.0f; // onElevated = true
        state[6] = 3.0f / 3.3f;
        state[8] = 3.0f / 3.3f;
        float[] q = {1.0f, 10.0f, 9.0f, 2.0f, 3.0f};

        float[] onRoof = net.maskValidActions(q, state);
        assertEquals(Float.NEGATIVE_INFINITY, onRoof[1]);
        assertEquals(Float.NEGATIVE_INFINITY, onRoof[2]);
        assertFalse(Float.isInfinite(onRoof[3]));

        // Above 0.15 m clearance (e.g., jumped off the roof) -> lateral actions unlocked.
        state[6] = 3.5f / 3.3f;
        float[] jumpedAboveRoof = net.maskValidActions(q, state);
        assertFalse(Float.isInfinite(jumpedAboveRoof[1]));
        assertFalse(Float.isInfinite(jumpedAboveRoof[2]));
    }

    private static List<GoldenCase> loadGoldenCases() throws Exception {
        InputStream in = DuelingQNetTest.class.getResourceAsStream("/ai/dueling_qnet_golden.txt");
        assertNotNull(in, "Missing /ai/dueling_qnet_golden.txt");
        List<GoldenCase> cases = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            String name = null;
            float[] state = null;
            float[] rawQ = null;
            float[] maskedQ = null;
            while ((line = br.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                if (line.startsWith("CASE ")) {
                    name = line.substring(5).trim();
                } else if (line.startsWith("STATE ")) {
                    state = parseFloats(line.substring(6));
                } else if (line.startsWith("RAW_Q ")) {
                    rawQ = parseFloats(line.substring(6));
                } else if (line.startsWith("MASKED_Q ")) {
                    maskedQ = parseFloats(line.substring(9));
                } else if (line.startsWith("ACTION ")) {
                    int action = Integer.parseInt(line.substring(7).trim());
                    cases.add(new GoldenCase(name, state, rawQ, maskedQ, action));
                }
            }
        }
        return cases;
    }

    private static float[] parseFloats(String body) {
        String[] parts = body.trim().split("\\s+");
        float[] out = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = "-INF".equals(parts[i]) ? Float.NEGATIVE_INFINITY : Float.parseFloat(parts[i]);
        }
        return out;
    }
}
