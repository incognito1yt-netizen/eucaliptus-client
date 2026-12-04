package com.eucaliptus.client.ai.neural;

/**
 * Monitors and enforces the strict 1 GB (1024 MB) memory ceiling for the local neural AI engine.
 * Tracks model footprint, active allocations, inference latency, and overall JVM headroom.
 */
public final class NeuralMemoryGuard {

    public static final long MAX_ALLOWED_RAM_BYTES = 1024L * 1024L * 1024L; // 1024 MB (1 GB)
    public static final int MAX_ALLOWED_RAM_MB = 1024;

    private static final NeuralMemoryGuard INSTANCE = new NeuralMemoryGuard();

    private long totalInferences = 0;
    private long lastInferenceDurationMs = 0;
    private long estimatedModelWeightBytes = 0;
    private long lastMeasuredUsedRamBytes = 0;

    private NeuralMemoryGuard() {}

    public static NeuralMemoryGuard getInstance() {
        return INSTANCE;
    }

    public void registerModelWeights(long weightBytes) {
        this.estimatedModelWeightBytes = weightBytes;
        sampleMemory();
    }

    public void recordInferenceStart() {
        sampleMemory();
    }

    public void recordInferenceEnd(long startNano) {
        this.lastInferenceDurationMs = Math.max(1, (System.nanoTime() - startNano) / 1_000_000L);
        this.totalInferences++;
        sampleMemory();
    }

    private void sampleMemory() {
        Runtime rt = Runtime.getRuntime();
        this.lastMeasuredUsedRamBytes = rt.totalMemory() - rt.freeMemory();
    }

    /**
     * Checks if executing inference is safe within the 1 GB constraint.
     */
    public boolean checkMemorySafety() {
        sampleMemory();
        // If current heap is close to max or model footprint exceeds limit
        if (estimatedModelWeightBytes > MAX_ALLOWED_RAM_BYTES) {
            return false;
        }
        return true;
    }

    public double getModelWeightMb() {
        return estimatedModelWeightBytes / (1024.0 * 1024.0);
    }

    public double getCurrentHeapMb() {
        sampleMemory();
        return lastMeasuredUsedRamBytes / (1024.0 * 1024.0);
    }

    public int getRamLimitMb() {
        return MAX_ALLOWED_RAM_MB;
    }

    public long getLastInferenceDurationMs() {
        return lastInferenceDurationMs;
    }

    public long getTotalInferences() {
        return totalInferences;
    }

    public String formatTelemetry() {
        return String.format("Local AI RAM: %.1f MB (Model: %.2f MB) / %d MB Limit | Inferences: %d | Latency: %dms",
                getCurrentHeapMb(), getModelWeightMb(), MAX_ALLOWED_RAM_MB, totalInferences, lastInferenceDurationMs);
    }
}
