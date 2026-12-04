package com.eucaliptus.client.render;

import com.eucaliptus.client.module.modules.render.Sky;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.LightType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * Procedural sky dome used by the shader modes of the Sky module (nebula,
 * aurora, galaxy, sunset, polar, ember).
 *
 * <p>A static unit-sphere dome is drawn inside the vanilla sky pass, after the
 * flat sky disc, and paints every pixel of the sky. All of the actual look
 * (domain-warped plasma, aurora curtains, star field) lives in
 * {@code assets/eucaliptus/shaders/core/sky_nebula}. Per-frame values travel
 * through the shared dynamic uniform block:
 * {@code ColorModulator = (phase, intensity, stars, style)}, {@code ModelOffset =
 * accent tint} and the first column of {@code TextureMat = (pattern scale, glow,
 * twinkle, star density)}. The texture matrix is unused by this shader, so it
 * doubles as four extra scalar parameters.
 *
 * <p>The dome is opaque rather than additive: the flat vanilla disc and the
 * frame clear colour stay underneath, and whenever the camera flies above the
 * terrain their bright daylight colour leaked through the transparent horizon
 * as a hard band under the dark sky. Covering the whole sphere (the shader no
 * longer fades out at {@code dir.y = 0}) keeps the custom sky everywhere.
 *
 * <p>The pipeline is deliberately <em>not</em> registered with
 * {@link RenderPipelines#register}: the shader loader requires every registered
 * pipeline to compile during resource reload, and a typo in a custom shader
 * would abort the whole reload. Compiling on demand through the render pass
 * cache keeps a broken shader contained to this feature.
 */
public final class SkyNebulaRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger("Eucaliptus-Sky");

    private static final Identifier SHADER = Identifier.of("eucaliptus", "core/sky_nebula");
    private static final Identifier PIPELINE_ID = Identifier.of("eucaliptus", "pipeline/sky_nebula");

    private static final int RINGS = 32;
    private static final int SEGMENTS = 96;
    private static final float RADIUS = 8.0f;

    private static RenderPipeline pipeline;
    private static GpuBuffer domeBuffer;
    private static int domeVertexCount;
    private static boolean failed;

    private static float phase;
    private static long lastNanos;

    private SkyNebulaRenderer() {
    }

    public static void render(Sky sky) {
        if (failed || sky == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.getFramebuffer() == null) return;
        // The dome is fully occluded only underground or in a sealed cave. Checking
        // for a full 15 sky light would also hide it under every tree, roof or
        // overhang, so only skip when the player has no sky access at all. The
        // fragment shader is the most expensive thing in the client, so do not
        // shade pixels nobody can see.
        if (mc.player == null
                || mc.world.getLightLevel(LightType.SKY, mc.player.getBlockPos()) <= 0) {
            return;
        }

        try {
            draw(sky, mc);
        } catch (Throwable t) {
            failed = true;
            LOGGER.error("Disabling procedural sky after a render failure", t);
        }
    }

    private static void draw(Sky sky, MinecraftClient mc) {
        ensureBuilt();

        float speed = sky.getAnimationSpeed();
        float currentPhase = advancePhase(speed);

        Vector4f params = new Vector4f(
                currentPhase,
                sky.getIntensity(),
                sky.isStarsEnabled() ? 1.0f : 0.0f,
                sky.getStyleId()
        );
        float[] tint = sky.getTint();
        Vector3f tintVec = new Vector3f(tint[0], tint[1], tint[2]);

        // The shader needs a few more knobs than the packed ColorModulator provides.
        // The shared dynamic block has an otherwise unused TextureMat slot, so its
        // first column (GLSL TextureMat[0].xyzw) carries (scale, glow, twinkle, density).
        Matrix4f extras = new Matrix4f()
                .m00(sky.getPatternScale())
                .m01(sky.getGlow())
                .m02(sky.getTwinkle())
                .m03(sky.getStarDensity());

        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
                .write(RenderSystem.getModelViewMatrix(), params, tintVec, extras);

        try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(() -> "Eucaliptus procedural sky",
                        mc.getFramebuffer().getColorAttachmentView(), OptionalInt.empty(),
                        mc.getFramebuffer().getDepthAttachmentView(), OptionalDouble.empty())) {
            pass.setPipeline(pipeline());
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setVertexBuffer(0, domeBuffer);
            pass.draw(0, domeVertexCount);
        }
    }

    private static RenderPipeline pipeline() {
        if (pipeline == null) {
            pipeline = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
                    .withLocation(PIPELINE_ID)
                    .withVertexShader(SHADER)
                    .withFragmentShader(SHADER)
                    .withVertexFormat(VertexFormats.POSITION, VertexFormat.DrawMode.TRIANGLES)
                    .withDepthWrite(false)
                    .withCull(false)
                    .build();
        }
        return pipeline;
    }

    private static void ensureBuilt() {
        if (domeBuffer != null) return;

        int vertexCount = RINGS * SEGMENTS * 6;
        int byteSize = vertexCount * VertexFormats.POSITION.getVertexSize();

        try (BufferAllocator allocator = BufferAllocator.fixedSized(byteSize)) {
            BufferBuilder builder = new BufferBuilder(allocator, VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION);

            for (int ring = 0; ring < RINGS; ring++) {
                float lat0 = MathHelper.lerp((ring + 1) / (float) RINGS, -MathHelper.HALF_PI, MathHelper.HALF_PI);
                float lat1 = MathHelper.lerp(ring / (float) RINGS, -MathHelper.HALF_PI, MathHelper.HALF_PI);

                for (int segment = 0; segment < SEGMENTS; segment++) {
                    float lon0 = (segment / (float) SEGMENTS) * MathHelper.TAU;
                    float lon1 = ((segment + 1) / (float) SEGMENTS) * MathHelper.TAU;

                    float[] p00 = domePoint(lat0, lon0);
                    float[] p01 = domePoint(lat0, lon1);
                    float[] p11 = domePoint(lat1, lon1);
                    float[] p10 = domePoint(lat1, lon0);

                    vertex(builder, p00);
                    vertex(builder, p01);
                    vertex(builder, p11);
                    vertex(builder, p00);
                    vertex(builder, p11);
                    vertex(builder, p10);
                }
            }

            try (BuiltBuffer built = builder.end()) {
                domeVertexCount = built.getDrawParameters().vertexCount();
                domeBuffer = RenderSystem.getDevice().createBuffer(
                        () -> "Eucaliptus sky dome", GpuBuffer.USAGE_VERTEX, built.getBuffer());
            }
        }
    }

    private static void vertex(BufferBuilder builder, float[] pos) {
        builder.vertex(pos[0], pos[1], pos[2]);
    }

    private static float[] domePoint(float latitude, float longitude) {
        float cosLat = MathHelper.cos(latitude);
        return new float[] {
                cosLat * MathHelper.cos(longitude) * RADIUS,
                MathHelper.sin(latitude) * RADIUS,
                cosLat * MathHelper.sin(longitude) * RADIUS
        };
    }

    private static float advancePhase(float speed) {
        long now = System.nanoTime();
        if (lastNanos != 0L) {
            float delta = (now - lastNanos) / 1_000_000_000.0f;
            if (delta > 0.0f && delta < 1.0f) {
                phase += delta * 0.6f * speed;
            }
        }
        lastNanos = now;
        phase %= 512.0f;
        return phase;
    }
}
