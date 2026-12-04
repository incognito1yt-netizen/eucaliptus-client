package com.eucaliptus.client.ai.neural;

import java.util.Random;

/**
 * Multi-Head Self-Attention layer written from scratch in pure Java.
 * Computes scaled dot-product attention across multiple attention heads.
 */
public class MultiHeadAttention {

    private final int dModel;
    private final int numHeads;
    private final int headDim;
    private final float scale;

    // Weights: [dModel][dModel]
    private final float[][] wQ;
    private final float[][] wK;
    private final float[][] wV;
    private final float[][] wO;

    // Biases: [dModel]
    private final float[] bQ;
    private final float[] bK;
    private final float[] bV;
    private final float[] bO;

    // LayerNorm params
    private final float[] lnGamma;
    private final float[] lnBeta;

    public MultiHeadAttention(int dModel, int numHeads, long seed) {
        if (dModel % numHeads != 0) {
            throw new IllegalArgumentException("dModel must be divisible by numHeads");
        }
        this.dModel = dModel;
        this.numHeads = numHeads;
        this.headDim = dModel / numHeads;
        this.scale = 1.0f / (float) Math.sqrt(headDim);

        Random rng = new Random(seed);
        float std = (float) Math.sqrt(2.0 / (dModel + dModel));

        this.wQ = initMatrix(dModel, dModel, rng, std);
        this.wK = initMatrix(dModel, dModel, rng, std);
        this.wV = initMatrix(dModel, dModel, rng, std);
        this.wO = initMatrix(dModel, dModel, rng, std);

        this.bQ = new float[dModel];
        this.bK = new float[dModel];
        this.bV = new float[dModel];
        this.bO = new float[dModel];

        this.lnGamma = new float[dModel];
        for (int i = 0; i < dModel; i++) lnGamma[i] = 1.0f;
        this.lnBeta = new float[dModel];
    }

    private static float[][] initMatrix(int rows, int cols, Random rng, float std) {
        float[][] m = new float[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                m[r][c] = (float) (rng.nextGaussian() * std);
            }
        }
        return m;
    }

    /**
     * Forward pass of multi-head self-attention with residual connection and LayerNorm.
     * @param x Input sequence of embeddings: shape [seqLen][dModel]
     * @return Output sequence: shape [seqLen][dModel]
     */
    public float[][] forward(float[][] x) {
        int seqLen = x.length;
        if (seqLen == 0) return new float[0][dModel];

        // 1. Compute Q, K, V projections for all tokens
        float[][] q = new float[seqLen][dModel];
        float[][] k = new float[seqLen][dModel];
        float[][] v = new float[seqLen][dModel];

        for (int i = 0; i < seqLen; i++) {
            q[i] = NeuralTensor.matVecMul(wQ, x[i], bQ);
            k[i] = NeuralTensor.matVecMul(wK, x[i], bK);
            v[i] = NeuralTensor.matVecMul(wV, x[i], bV);
        }

        // 2. Multi-head scaled dot-product attention
        float[][] attnOut = new float[seqLen][dModel];

        for (int h = 0; h < numHeads; h++) {
            int headOffset = h * headDim;

            // Attention scores: [seqLen][seqLen]
            float[][] scores = new float[seqLen][seqLen];
            for (int i = 0; i < seqLen; i++) {
                for (int j = 0; j < seqLen; j++) {
                    float dot = 0.0f;
                    for (int d = 0; d < headDim; d++) {
                        dot += q[i][headOffset + d] * k[j][headOffset + d];
                    }
                    scores[i][j] = dot * scale;
                }
                scores[i] = NeuralTensor.softmax(scores[i]);
            }

            // Weighted sum of V
            for (int i = 0; i < seqLen; i++) {
                for (int d = 0; d < headDim; d++) {
                    float val = 0.0f;
                    for (int j = 0; j < seqLen; j++) {
                        val += scores[i][j] * v[j][headOffset + d];
                    }
                    attnOut[i][headOffset + d] = val;
                }
            }
        }

        // 3. Final projection W_o
        float[][] projected = new float[seqLen][dModel];
        for (int i = 0; i < seqLen; i++) {
            projected[i] = NeuralTensor.matVecMul(wO, attnOut[i], bO);
        }

        // 4. Residual connection + Layer Normalization
        float[][] output = new float[seqLen][dModel];
        for (int i = 0; i < seqLen; i++) {
            float[] res = NeuralTensor.add(x[i], projected[i]);
            output[i] = NeuralTensor.layerNorm(res, lnGamma, lnBeta, 1e-5f);
        }

        return output;
    }
}
