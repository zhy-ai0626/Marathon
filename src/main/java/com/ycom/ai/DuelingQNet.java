package com.ycom.ai;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Pure-Java zero-dependency inference engine for the Endless v3 Dueling DQN policy.
 *
 * <p>Reads the compact float32 weights exported by {@code ai/export_java_weights.py}
 * from {@value #DEFAULT_RESOURCE} and evaluates the exact same network trunk, LayerNorm,
 * Dueling heads, and action masks as PyTorch on CPU.</p>
 */
public final class DuelingQNet {

    public static final String DEFAULT_RESOURCE = "/assets/ai/endless_v3_dueling.bin";
    public static final int FLAG_MASK_EDGE = 1;
    public static final int FLAG_MASK_AIRBORNE = 2;
    public static final int FLAG_MASK_ROOF_SIDESTEP = 4;

    private static final int LEFT_LANE_FEATURE = 1;
    private static final int RIGHT_LANE_FEATURE = 3;
    private static final int Y_NORM_FEATURE = 6;
    private static final int VEL_Y_NORM_FEATURE = 7;
    private static final int FLOOR_Y_NORM_FEATURE = 8;
    private static final int ON_ELEVATED_FEATURE = 12;
    private static final float ROOF_CLEARANCE_HEIGHT_M = 0.15f;

    private static final class DefaultHolder {
        static final DuelingQNet INSTANCE = loadFromResource(DEFAULT_RESOURCE);
    }

    private final int inputSize;
    private final int hiddenSize;
    private final int headHidden;
    private final int actionCount;
    private final int ticksPerAction;
    private final int flags;
    private final float layerNormEps;

    private final float[] w0, b0;
    private final float[] lnW, lnB;
    private final float[] w1, b1;
    private final float[] vW0, vB0, vW1, vB1;
    private final float[] aW0, aB0, aW1, aB1;

    private DuelingQNet(int inputSize, int hiddenSize, int headHidden, int actionCount,
                        int ticksPerAction, int flags, float layerNormEps,
                        float[] w0, float[] b0, float[] lnW, float[] lnB, float[] w1, float[] b1,
                        float[] vW0, float[] vB0, float[] vW1, float[] vB1,
                        float[] aW0, float[] aB0, float[] aW1, float[] aB1) {
        this.inputSize = inputSize;
        this.hiddenSize = hiddenSize;
        this.headHidden = headHidden;
        this.actionCount = actionCount;
        this.ticksPerAction = ticksPerAction;
        this.flags = flags;
        this.layerNormEps = layerNormEps;
        this.w0 = w0;
        this.b0 = b0;
        this.lnW = lnW;
        this.lnB = lnB;
        this.w1 = w1;
        this.b1 = b1;
        this.vW0 = vW0;
        this.vB0 = vB0;
        this.vW1 = vW1;
        this.vB1 = vB1;
        this.aW0 = aW0;
        this.aB0 = aB0;
        this.aW1 = aW1;
        this.aB1 = aB1;
    }

    /** Returns the shared default network loaded from {@value #DEFAULT_RESOURCE}. */
    public static DuelingQNet loadDefault() {
        return DefaultHolder.INSTANCE;
    }

    /** Loads a model from a classpath resource path. */
    public static DuelingQNet loadFromResource(String resourcePath) {
        InputStream in = DuelingQNet.class.getResourceAsStream(resourcePath);
        if (in == null) {
            throw new IllegalStateException("Missing AI weight resource: " + resourcePath);
        }
        try (in) {
            return load(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load AI weights from " + resourcePath, e);
        }
    }

    /** Reads a binary {@code YAI1} checkpoint exported by {@code ai/export_java_weights.py}. */
    public static DuelingQNet load(InputStream rawIn) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(rawIn));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!"YAI1".equals(new String(magic, StandardCharsets.US_ASCII))) {
            throw new IOException("Invalid AI weight header magic");
        }
        int formatVersion = in.readInt();
        if (formatVersion != 1) {
            throw new IOException("Unsupported AI weight formatVersion: " + formatVersion);
        }
        int inputSize = in.readInt();
        int hiddenSize = in.readInt();
        int headHidden = in.readInt();
        int actionCount = in.readInt();
        int ticksPerAction = in.readInt();
        int flags = in.readUnsignedByte();
        float lnEps = in.readFloat();

        float[] w0 = readFloats(in, hiddenSize * inputSize);
        float[] b0 = readFloats(in, hiddenSize);
        float[] lnW = readFloats(in, hiddenSize);
        float[] lnB = readFloats(in, hiddenSize);
        float[] w1 = readFloats(in, hiddenSize * hiddenSize);
        float[] b1 = readFloats(in, hiddenSize);
        float[] vW0 = readFloats(in, headHidden * hiddenSize);
        float[] vB0 = readFloats(in, headHidden);
        float[] vW1 = readFloats(in, headHidden);
        float[] vB1 = readFloats(in, 1);
        float[] aW0 = readFloats(in, headHidden * hiddenSize);
        float[] aB0 = readFloats(in, headHidden);
        float[] aW1 = readFloats(in, actionCount * headHidden);
        float[] aB1 = readFloats(in, actionCount);

        return new DuelingQNet(inputSize, hiddenSize, headHidden, actionCount, ticksPerAction, flags, lnEps,
                w0, b0, lnW, lnB, w1, b1, vW0, vB0, vW1, vB1, aW0, aB0, aW1, aB1);
    }

    private static float[] readFloats(DataInputStream in, int count) throws IOException {
        float[] out = new float[count];
        for (int i = 0; i < count; i++) {
            out[i] = in.readFloat();
        }
        return out;
    }

    public int inputSize() {
        return inputSize;
    }

    public int ticksPerAction() {
        return ticksPerAction;
    }

    public int actionCount() {
        return actionCount;
    }

    /** Evaluates raw unmasked Q-values for {@code state} (length must equal {@link #inputSize()}). */
    public float[] forwardRaw(float[] state) {
        if (state.length != inputSize) {
            throw new IllegalArgumentException("Expected state length " + inputSize + ", got " + state.length);
        }
        float[] h1 = linear(state, inputSize, w0, b0, hiddenSize);
        layerNormRelu(h1, lnW, lnB, layerNormEps);
        float[] h2 = linearRelu(h1, hiddenSize, w1, b1, hiddenSize);

        float[] vh = linearRelu(h2, hiddenSize, vW0, vB0, headHidden);
        float value = dot(vh, vW1, headHidden) + vB1[0];

        float[] ah = linearRelu(h2, hiddenSize, aW0, aB0, headHidden);
        float[] adv = linear(ah, headHidden, aW1, aB1, actionCount);
        float advSum = 0.0f;
        for (int a = 0; a < actionCount; a++) {
            advSum += adv[a];
        }
        float advMean = advSum / actionCount;

        float[] q = new float[actionCount];
        for (int a = 0; a < actionCount; a++) {
            q[a] = value + adv[a] - advMean;
        }
        return q;
    }

    /** Applies the configured edge, airborne, and roof-clearance action masks to {@code rawQ}. */
    public float[] maskValidActions(float[] rawQ, float[] state) {
        float[] masked = Arrays.copyOf(rawQ, rawQ.length);
        if ((flags & FLAG_MASK_EDGE) != 0) {
            if (state[LEFT_LANE_FEATURE] != 0.0f) {
                masked[1] = Float.NEGATIVE_INFINITY;
            }
            if (state[RIGHT_LANE_FEATURE] != 0.0f) {
                masked[2] = Float.NEGATIVE_INFINITY;
            }
        }
        if ((flags & FLAG_MASK_AIRBORNE) != 0) {
            float heightAboveFloor = (state[Y_NORM_FEATURE] - state[FLOOR_Y_NORM_FEATURE]) * 3.3f;
            float vy = state[VEL_Y_NORM_FEATURE] * 20.0f;
            if (vy > 0.1f || heightAboveFloor > 1.2f) {
                masked[3] = Float.NEGATIVE_INFINITY;
                masked[4] = Float.NEGATIVE_INFINITY;
            }
        }
        if ((flags & FLAG_MASK_ROOF_SIDESTEP) != 0 && state.length >= inputSize) {
            boolean onElevated = state[ON_ELEVATED_FEATURE] > 0.5f;
            float heightAboveFloor = (state[Y_NORM_FEATURE] - state[FLOOR_Y_NORM_FEATURE]) * 3.3f;
            if (onElevated && heightAboveFloor <= ROOF_CLEARANCE_HEIGHT_M) {
                masked[1] = Float.NEGATIVE_INFINITY;
                masked[2] = Float.NEGATIVE_INFINITY;
            }
        }
        return masked;
    }

    /** Chooses the greedy valid action index {@code 0..4} for {@code state}. */
    public int chooseAction(float[] state) {
        float[] masked = maskValidActions(forwardRaw(state), state);
        int best = 0;
        float bestVal = masked[0];
        for (int a = 1; a < masked.length; a++) {
            if (masked[a] > bestVal) {
                bestVal = masked[a];
                best = a;
            }
        }
        return best;
    }

    private static float[] linear(float[] x, int inDim, float[] weights, float[] bias, int outDim) {
        float[] out = new float[outDim];
        for (int o = 0; o < outDim; o++) {
            int rowOffset = o * inDim;
            float sum = bias[o];
            for (int i = 0; i < inDim; i++) {
                sum += weights[rowOffset + i] * x[i];
            }
            out[o] = sum;
        }
        return out;
    }

    private static float[] linearRelu(float[] x, int inDim, float[] weights, float[] bias, int outDim) {
        float[] out = new float[outDim];
        for (int o = 0; o < outDim; o++) {
            int rowOffset = o * inDim;
            float sum = bias[o];
            for (int i = 0; i < inDim; i++) {
                sum += weights[rowOffset + i] * x[i];
            }
            out[o] = sum > 0.0f ? sum : 0.0f;
        }
        return out;
    }

    private static float dot(float[] x, float[] w, int dim) {
        float sum = 0.0f;
        for (int i = 0; i < dim; i++) {
            sum += x[i] * w[i];
        }
        return sum;
    }

    private static void layerNormRelu(float[] x, float[] gamma, float[] beta, float eps) {
        int n = x.length;
        float meanSum = 0.0f;
        for (int i = 0; i < n; i++) {
            meanSum += x[i];
        }
        float mean = meanSum / n;

        float varSum = 0.0f;
        for (int i = 0; i < n; i++) {
            float d = x[i] - mean;
            varSum += d * d;
        }
        float invStd = (float) (1.0 / Math.sqrt((varSum / n) + eps));
        for (int i = 0; i < n; i++) {
            float y = ((x[i] - mean) * invStd) * gamma[i] + beta[i];
            x[i] = y > 0.0f ? y : 0.0f;
        }
    }
}
