package com.eucaliptus.client.ai.neural;

import java.util.Random;

/**
 * Local Transformer Encoder model built from scratch.
 * Encodes natural language token sequences into high-dimensional semantic representations.
 */
public class LocalTransformerEncoder {

    private final int vocabSize;
    private final int dModel;
    private final int maxSeqLen;
    private final int numLayers;

    private final float[][] tokenEmbeddings; // [vocabSize][dModel]
    private final float[][] posEmbeddings;   // [maxSeqLen][dModel]

    private final MultiHeadAttention[] attnLayers;
    private final FeedForwardLayer[] ffnLayers;

    public LocalTransformerEncoder(int vocabSize, int dModel, int maxSeqLen, int numLayers, long seed) {
        this.vocabSize = vocabSize;
        this.dModel = dModel;
        this.maxSeqLen = maxSeqLen;
        this.numLayers = numLayers;

        Random rng = new Random(seed);
        this.tokenEmbeddings = new float[vocabSize][dModel];
        float embStd = (float) Math.sqrt(1.0 / dModel);

        for (int v = 0; v < vocabSize; v++) {
            for (int d = 0; d < dModel; d++) {
                tokenEmbeddings[v][d] = (float) (rng.nextGaussian() * embStd);
            }
        }

        // Sinusoidal positional embeddings
        this.posEmbeddings = new float[maxSeqLen][dModel];
        for (int pos = 0; pos < maxSeqLen; pos++) {
            for (int i = 0; i < dModel; i++) {
                double freq = 1.0 / Math.pow(10000.0, (2.0 * (i / 2)) / dModel);
                if (i % 2 == 0) {
                    posEmbeddings[pos][i] = (float) Math.sin(pos * freq);
                } else {
                    posEmbeddings[pos][i] = (float) Math.cos(pos * freq);
                }
            }
        }

        this.attnLayers = new MultiHeadAttention[numLayers];
        this.ffnLayers = new FeedForwardLayer[numLayers];

        for (int l = 0; l < numLayers; l++) {
            attnLayers[l] = new MultiHeadAttention(dModel, 4, seed + 101L * (l + 1));
            ffnLayers[l] = new FeedForwardLayer(dModel, dModel * 4, seed + 202L * (l + 1));
        }

        // Calibrate semantic clusters for client vocabulary
        calibrateSemanticEmbeddings();
    }

    /**
     * Seeds semantic relationships in embedding space for zero-shot Minecraft cheat intents.
     */
    private void calibrateSemanticEmbeddings() {
        // Semantic dimensions:
        // 0..15: Aggression / Rage / HvH vs Legit / Stealth
        // 16..31: Target scope (Combat / Aura vs Trap / Crystal vs Visuals / Render)
        // 32..47: Visual aesthetic (Pastel / Soft vs Neon / Cyber vs Clean / Minimal vs Red)
        // 48..63: Modifiers / Numeric tuning intent

        applyCategoryBias(new String[]{"rage", "blatant", "hvh", "anarchia", "walls", "sciany"}, 0, 1.5f);
        applyCategoryBias(new String[]{"legit", "closet", "safe", "bezpieczny", "craftcube", "hypixel", "grim"}, 0, -1.5f);

        applyCategoryBias(new String[]{"aura", "killaura", "ka", "bicie", "hit", "atak", "weapon", "miecz"}, 16, 1.8f);
        applyCategoryBias(new String[]{"trap", "autotrap", "klatka", "obsydian", "crystal", "cpvp"}, 22, 1.8f);
        applyCategoryBias(new String[]{"visual", "render", "esp", "ring", "attackring", "chinahat", "targetesp", "fullbright"}, 28, 1.8f);

        applyCategoryBias(new String[]{"pastel", "roz", "pink", "fiolet", "purple", "lawenda", "soul", "pretty", "ladny"}, 32, 2.0f);
        applyCategoryBias(new String[]{"neon", "cyan", "cyjan", "niebieski", "blue", "cyber"}, 36, 2.0f);
        applyCategoryBias(new String[]{"clean", "czysty", "minimal", "minimalistyczny", "prosty"}, 40, 2.0f);
        applyCategoryBias(new String[]{"red", "czerwony", "blood", "krew"}, 44, 2.0f);

        applyCategoryBias(new String[]{"speed", "fast", "szybki", "tempo", "rotacja", "obrot"}, 48, 1.5f);
        applyCategoryBias(new String[]{"range", "zasieg", "dist", "odleglosc"}, 54, 1.5f);
        applyCategoryBias(new String[]{"delay", "opoznienie", "hurt", "ticks"}, 58, 1.5f);
    }

    private void applyCategoryBias(String[] tokens, int dimStart, float weight) {
        for (String t : tokens) {
            int id = NeuralTokenizer.getTokenId(t);
            if (id != NeuralTokenizer.UNK_TOKEN && id < vocabSize) {
                for (int d = 0; d < 8 && (dimStart + d) < dModel; d++) {
                    tokenEmbeddings[id][dimStart + d] += weight * (0.8f + 0.05f * d);
                }
            }
        }
    }

    /**
     * Encodes a token ID sequence and returns a pooled sequence context vector of size [dModel].
     */
    public float[] encode(int[] tokenIds) {
        int seqLen = Math.min(tokenIds.length, maxSeqLen);
        if (seqLen == 0) return new float[dModel];

        // 1. Embed tokens + positional encoding
        float[][] hidden = new float[seqLen][dModel];
        for (int i = 0; i < seqLen; i++) {
            int id = tokenIds[i];
            float[] emb = (id >= 0 && id < vocabSize) ? tokenEmbeddings[id] : tokenEmbeddings[NeuralTokenizer.UNK_TOKEN];
            for (int d = 0; d < dModel; d++) {
                hidden[i][d] = emb[d] + posEmbeddings[i][d];
            }
        }

        // 2. Transformer Encoder layers
        for (int l = 0; l < numLayers; l++) {
            hidden = attnLayers[l].forward(hidden);
            hidden = ffnLayers[l].forward(hidden);
        }

        // 3. Context pooling (Attention-weighted sequence pooling)
        float[] pooled = new float[dModel];
        float totalWeight = 0.0f;

        for (int i = 0; i < seqLen; i++) {
            // Give higher weight to content tokens (skip BOS/EOS if multiple tokens)
            float tokenWeight = (seqLen > 2 && (i == 0 || i == seqLen - 1)) ? 0.3f : 1.0f;
            for (int d = 0; d < dModel; d++) {
                pooled[d] += hidden[i][d] * tokenWeight;
            }
            totalWeight += tokenWeight;
        }

        if (totalWeight > 0.0f) {
            float inv = 1.0f / totalWeight;
            for (int d = 0; d < dModel; d++) {
                pooled[d] *= inv;
            }
        }

        return pooled;
    }
}
