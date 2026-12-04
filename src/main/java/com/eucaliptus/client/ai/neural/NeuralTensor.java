package com.eucaliptus.client.ai.neural;

import java.util.Arrays;

/**
 * Pure Java tensor and vector operations for the local neural engine.
 * Optimized for CPU inference with zero external dependencies and minimal allocations.
 */
public final class NeuralTensor {

    private NeuralTensor() {}

    public static float dot(float[] a, float[] b) {
        float sum = 0.0f;
        int len = Math.min(a.length, b.length);
        for (int i = 0; i < len; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    public static float[] matVecMul(float[][] matrix, float[] vec, float[] bias) {
        int rows = matrix.length;
        float[] out = new float[rows];
        for (int r = 0; r < rows; r++) {
            float sum = (bias != null && r < bias.length) ? bias[r] : 0.0f;
            float[] row = matrix[r];
            int cols = Math.min(row.length, vec.length);
            for (int c = 0; c < cols; c++) {
                sum += row[c] * vec[c];
            }
            out[r] = sum;
        }
        return out;
    }

    public static void matVecMulInPlace(float[][] matrix, float[] vec, float[] bias, float[] out) {
        int rows = Math.min(matrix.length, out.length);
        for (int r = 0; r < rows; r++) {
            float sum = (bias != null && r < bias.length) ? bias[r] : 0.0f;
            float[] row = matrix[r];
            int cols = Math.min(row.length, vec.length);
            for (int c = 0; c < cols; c++) {
                sum += row[c] * vec[c];
            }
            out[r] = sum;
        }
    }

    public static float[] add(float[] a, float[] b) {
        int len = Math.min(a.length, b.length);
        float[] out = new float[len];
        for (int i = 0; i < len; i++) {
            out[i] = a[i] + b[i];
        }
        return out;
    }

    public static void addInPlace(float[] target, float[] source) {
        int len = Math.min(target.length, source.length);
        for (int i = 0; i < len; i++) {
            target[i] += source[i];
        }
    }

    public static float[] scale(float[] a, float factor) {
        float[] out = new float[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[i] * factor;
        }
        return out;
    }

    public static void scaleInPlace(float[] a, float factor) {
        for (int i = 0; i < a.length; i++) {
            a[i] *= factor;
        }
    }

    public static float[] softmax(float[] x) {
        float[] out = new float[x.length];
        if (x.length == 0) return out;

        float max = x[0];
        for (int i = 1; i < x.length; i++) {
            if (x[i] > max) max = x[i];
        }

        float sum = 0.0f;
        for (int i = 0; i < x.length; i++) {
            float e = (float) Math.exp(x[i] - max);
            out[i] = e;
            sum += e;
        }

        if (sum > 0.0f) {
            float inv = 1.0f / sum;
            for (int i = 0; i < out.length; i++) {
                out[i] *= inv;
            }
        }
        return out;
    }

    public static float[] sigmoid(float[] x) {
        float[] out = new float[x.length];
        for (int i = 0; i < x.length; i++) {
            out[i] = 1.0f / (1.0f + (float) Math.exp(-x[i]));
        }
        return out;
    }

    public static float sigmoid(float val) {
        return 1.0f / (1.0f + (float) Math.exp(-val));
    }

    public static float[] gelu(float[] x) {
        float[] out = new float[x.length];
        for (int i = 0; i < x.length; i++) {
            float v = x[i];
            // Fast approximation: 0.5 * x * (1 + tanh(sqrt(2/pi) * (x + 0.044715 * x^3)))
            double inside = 0.7978845608 * (v + 0.044715 * v * v * v);
            out[i] = (float) (0.5 * v * (1.0 + Math.tanh(inside)));
        }
        return out;
    }

    public static float[] relu(float[] x) {
        float[] out = new float[x.length];
        for (int i = 0; i < x.length; i++) {
            out[i] = Math.max(0.0f, x[i]);
        }
        return out;
    }

    public static float[] layerNorm(float[] x, float[] gamma, float[] beta, float eps) {
        int n = x.length;
        if (n == 0) return new float[0];

        float sum = 0.0f;
        for (float v : x) sum += v;
        float mean = sum / n;

        float varSum = 0.0f;
        for (float v : x) {
            float diff = v - mean;
            varSum += diff * diff;
        }
        float var = varSum / n;
        float invStd = (float) (1.0 / Math.sqrt(var + eps));

        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float norm = (x[i] - mean) * invStd;
            float g = (gamma != null && i < gamma.length) ? gamma[i] : 1.0f;
            float b = (beta != null && i < beta.length) ? beta[i] : 0.0f;
            out[i] = norm * g + b;
        }
        return out;
    }

    public static int argmax(float[] x) {
        if (x.length == 0) return -1;
        int maxIdx = 0;
        float maxVal = x[0];
        for (int i = 1; i < x.length; i++) {
            if (x[i] > maxVal) {
                maxVal = x[i];
                maxIdx = i;
            }
        }
        return maxIdx;
    }

    public static float cosineSimilarity(float[] a, float[] b) {
        float dot = dot(a, b);
        float normA = (float) Math.sqrt(dot(a, a));
        float normB = (float) Math.sqrt(dot(b, b));
        if (normA <= 1e-7f || normB <= 1e-7f) return 0.0f;
        return dot / (normA * normB);
    }
}
