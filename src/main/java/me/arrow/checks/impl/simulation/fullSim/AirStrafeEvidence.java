package me.arrow.checks.impl.simulation.fullSim;

/** Tracks a sustained lateral difference across clean airborne movement frames. */
public class AirStrafeEvidence {
    private static final double NOISE_FLOOR = 0.0002D;
    private int count, positive, negative, windows, windowDirection, gap;
    private double forward;
    private double mean, variance, lastMean, acceleration;

    public void reset() {
        count = positive = negative = windows = windowDirection = gap = 0;
        mean = variance = lastMean = acceleration = forward = 0.0D;
    }

    public void skip() {
        forward = Math.max(0.0D, forward - 0.025D);
        acceleration = Math.max(0.0D, acceleration - 0.025D);
        if (++gap > 40) reset();
    }

    public double getLastMean() { return lastMean; }

    // Repeated overspeed can be concentrated on one tick of each jump.
    // Keep evidence across legal carry ticks without relying on yaw changes.
    public boolean sampleSpeed(double actual, double limit) {
        gap = 0;
        double excess = actual - limit;
        if (excess > 0.0002D) forward += Math.min(1.0D, excess * 250.0D);
        else forward = Math.max(0.0D, forward - 0.025D);
        if (forward < 3.0D) return false;
        forward = 2.0D;
        return true;
    }

    // MovementMath already tried every key direction against drag and yaw.
    // Carry repeated impossible turns across landings, regardless of turn sign.
    public boolean sampleAcceleration(double speed, double speedChange, double error, double tolerance,
                               float yawChange, float previousYawChange) {
        gap = 0;
        boolean lockedTurn = speed > 0.15D && speedChange < 1.0E-7D && yawChange > 1.5F
                && yawChange != previousYawChange && error > NOISE_FLOOR;
        if (lockedTurn) acceleration += 1.0D;
        else if (speed > 0.2D && error > Math.max(0.0105D, tolerance)) {
            acceleration += Math.min(7.5D, Math.max(1.0D, error * 50.0D)) / 15.0D;
        } else acceleration = Math.max(0.0D, acceleration - 0.025D);
        if (acceleration < 3.0D) return false;
        acceleration = 2.0D;
        return true;
    }

    public boolean sample(double actualX, double actualZ, double predictedX, double predictedZ) {
        double speed = Math.hypot(predictedX, predictedZ);
        if (!Double.isFinite(speed) || speed < 0.03D) { skip(); return false; }
        double lateral = (predictedX * actualZ - predictedZ * actualX) / speed;
        if (!Double.isFinite(lateral) || Math.abs(lateral) > 0.003D) { skip(); return false; }
        gap = 0;
        if (lateral > NOISE_FLOOR) positive++;
        if (lateral < -NOISE_FLOOR) negative++;
        count++;
        double difference = lateral - mean;
        mean += difference / count;
        variance += difference * (lateral - mean);
        if (count < 96) return false;
        lastMean = mean;
        double error = Math.sqrt(Math.max(0.0D, variance) / (count * (count - 1.0D)));
        boolean consistent = Math.max(positive, negative) >= 86
                && Math.abs(mean) > NOISE_FLOOR + 6.0D * error;
        int direction = mean > 0.0D ? 1 : -1;
        windows = consistent ? (direction == windowDirection ? windows + 1 : 1) : 0;
        windowDirection = consistent ? direction : 0;
        count = positive = negative = 0;
        mean = variance = 0.0D;
        if (windows < 2) return false;
        windows = windowDirection = 0;
        return true;
    }
}
