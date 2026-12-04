package com.eucaliptus.client.ai.neural;

import java.util.Random;

/**
 * Feed-forward transformer block with GELU non-linearity, residual connection and LayerNorm.
 */
public class FeedForwardLayer {

    private final int dModel;
    private final int dFf;

    // Weights: W1 [dFf][dModel], W2 [dModel][dFf]
    private final float[][] w1;
    private final float[] b1;
    private final float[][] w2;
    private final float[] b2;

    // LayerNorm params
    private final float[] lnGamma;
    private final float[] lnBeta;

    public FeedForwardLayer(int dModel, int dFf, long seed) {
        this.dModel = dModel;
        this.dFf = dFf;

        Random rng = new Random(seed);
        float std1 = (float) Math.sqrt(2.0 / (dModel + dFf));
        float std2 = (float) Math.sqrt(2.0 / (dFf + dModel));

        this.w1 = initMatrix(dFf, dModel, rng, std1);
        this.b1 = new float[dFf];

        this.w2 = initMatrix(dModel, dFf, rng, std2);
        this.b2 = new float[dModel];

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
     * Forward pass of Feed-Forward Network:
     * Output = LayerNorm(x + W2 * GELU(W1 * x + b1) + b2)
     */
    public float[][] forward(float[][] x) {
        int seqLen = x.length;
        if (seqLen == 0) return new float[0][dModel];

        float[][] output = new float[seqLen][dModel];

        for (int i = 0; i < seqLen; i++) {
            float[] hidden = NeuralTensor.matVecMul(w1, x[i], b1);
            float[] activated = NeuralTensor.gelu(hidden);
            float[] projected = NeuralTensor.matVecMul(w2, activated, b2);

            float[] res = NeuralTensor.add(x[i], projected);
            output[i] = NeuralTensor.layerNorm(res, lnGamma, lnBeta, 1e-5f);
        }

        return output;
    }
}
