package com.example.mod;

import java.util.ArrayList;
import java.util.List;

/** Pure logic (no Minecraft classes): lamp maths, angles and the look sequence. */
public final class MirrorLogic {
    private MirrorLogic() {}

    public static final int LAMP_COUNT = 11;

    /**
     * Blocks the payload travels per batch, per axis (default 1 block per batch).
     * Change in game with /push. Lamp n pushes 2^(n-1) batches.
     */
    public static final double BLOCKS_PER_BATCH_X = 1.0;
    public static final double BLOCKS_PER_BATCH_Z = 1.0;

    public static final int DEFAULT_STEP_TICKS = 38;
    public static final int FAST_LAMP_TICKS = 30;
    public static final int PAUSE_DURATION_TICKS = 110;

    public record LookStep(float yaw, float pitch, int durationTicks, boolean isPause) {
        static LookStep look(float yaw, float pitch, int ticks) {
            return new LookStep(yaw, pitch, ticks, false);
        }

        static LookStep pause(int ticks) {
            return new LookStep(0f, 0f, ticks, true);
        }
    }

    /** Number of 10-TNT batches needed for a distance (rounded to nearest, 1..2047). */
    public static long batchesFor(double distanceBlocks, double blocksPerBatch) {
        long batches = Math.round(Math.abs(distanceBlocks) / blocksPerBatch);
        long max = (1L << LAMP_COUNT) - 1;
        if (batches > max) batches = max;
        if (batches < 1) batches = 1;
        return batches;
    }

    /** Lamps (1..11, ascending, space separated) whose pushes add up to the distance. */
    public static String lampsFor(double distanceBlocks, double blocksPerBatch) {
        long batches = batchesFor(distanceBlocks, blocksPerBatch);
        StringBuilder sb = new StringBuilder();
        for (int lamp = 1; lamp <= LAMP_COUNT; lamp++) {
            if (((batches >> (lamp - 1)) & 1L) == 1L) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(lamp);
            }
        }
        return sb.toString();
    }

    /** Where the payload should land on one axis, given the origin and the target. */
    public static double plannedLanding(double origin, double target, double blocksPerBatch) {
        long batches = batchesFor(target - origin, blocksPerBatch);
        double direction = target >= origin ? 1.0 : -1.0;
        return origin + direction * batches * blocksPerBatch;
    }

    public static float[] lampAngles(int lamp) {
        return switch (lamp) {
            case 1 -> new float[]{53.6f, 6.4f};
            case 2 -> new float[]{57.3f, 5.8f};
            case 3 -> new float[]{67.2f, 7.1f};
            case 4 -> new float[]{74.5f, 4.6f};
            case 5 -> new float[]{80.1f, 4.6f};
            case 6 -> new float[]{89.9f, 5.2f};
            case 7 -> new float[]{97.9f, 7.7f};
            case 8 -> new float[]{106.5f, 5.8f};
            case 9 -> new float[]{115.1f, 7.7f};
            case 10 -> new float[]{123.1f, 5.2f};
            case 11 -> new float[]{128.0f, 5.2f};
            default -> new float[]{-0.4f, 3.4f};
        };
    }

    public static boolean isFastLamp(int lamp) {
        return lamp == 1 || lamp == 2 || lamp == 4 || lamp == 5 || lamp == 7 || lamp == 9;
    }

    /** Builds the steps for an argument like "1 3 / 2 5" (X lamps / Z lamps). */
    public static List<LookStep> buildSequence(String args) {
        List<LookStep> seq = new ArrayList<>();
        String[] parts = args.split("/");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;

            seq.add(LookStep.look(-0.4f, 3.4f, DEFAULT_STEP_TICKS));
            seq.add(LookStep.look(88.0f, -90.0f, DEFAULT_STEP_TICKS));

            for (String token : part.split("\\s+")) {
                try {
                    int lamp = Integer.parseInt(token);
                    float[] a = lampAngles(lamp);
                    seq.add(LookStep.look(a[0], a[1], isFastLamp(lamp) ? FAST_LAMP_TICKS : DEFAULT_STEP_TICKS));
                } catch (NumberFormatException ignored) {
                    // skip anything that is not a lamp number
                }
            }

            seq.add(LookStep.look(-0.4f, 3.4f, DEFAULT_STEP_TICKS));
            seq.add(LookStep.look(88.0f, -90.0f, DEFAULT_STEP_TICKS));
            seq.add(LookStep.look(86.8f, 90.0f, DEFAULT_STEP_TICKS));

            if (i < parts.length - 1) {
                seq.add(LookStep.pause(PAUSE_DURATION_TICKS));
            }
        }
        return seq;
    }
}
