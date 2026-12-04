package com.eucaliptus.client.render;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat.DrawMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.GpuSampler;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * Liquid-glass material for the click GUI.
 *
 * <p>The Minecraft 1.21.11 GUI is <em>deferred</em>: every {@code DrawContext} call is recorded
 * into a {@code GuiRenderState} and only drawn later by the {@code GuiRenderer}. A panel that
 * refracts what is behind it therefore cannot be expressed as a normal recorded quad, because it
 * has to sample the already-rendered framebuffer. So this class draws the glass immediately, from
 * inside {@code Screen.render}, through its own {@link RenderPass}. The framebuffer at that moment
 * holds the freshly rendered world (the GUI itself has not been flushed yet), which is exactly the
 * backdrop the glass should distort. Everything the screen records afterwards (rail, cards, text)
 * is flushed on top of the finished glass, in the right order.
 *
 * <p>Two custom shaders do the work: {@code gui_blit} copies the framebuffer into an off-screen
 * texture once per frame, and {@code liquid_glass} turns that copy into the refractive sheet. The
 * pipeline is built lazily and never registered with {@link RenderPipelines#register}; a broken
 * shader then only disables the glass instead of aborting a resource reload.
 */
public final class LiquidGlass {

    private static final Identifier GLASS_SHADER = Identifier.of("eucaliptus", "core/liquid_glass");
    private static final Identifier BLIT_SHADER = Identifier.of("eucaliptus", "core/gui_blit");

    /** Mode passed in {@code uState.w}: the liquid-glass material. */
    private static final float MODE_GLASS = 0.0f;
    /** Mode {@code -1}: a plain anti-aliased solid sheet (the screen darkening scrim). */
    private static final float MODE_SOLID = -1.0f;

    private static final int DATA_BYTES = 144;

    private static final RenderPipeline GLASS = RenderPipeline
            .builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
            .withLocation(Identifier.of("eucaliptus", "pipeline/liquid_glass"))
            .withVertexShader(GLASS_SHADER)
            .withFragmentShader(GLASS_SHADER)
            .withVertexFormat(VertexFormats.EMPTY, DrawMode.TRIANGLES)
            .withUniform("LiquidGlassData", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0")
            .withBlend(BlendFunction.TRANSLUCENT)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withCull(false)
            .build();

    private static final RenderPipeline BLIT = RenderPipeline.builder()
            .withLocation(Identifier.of("eucaliptus", "pipeline/gui_blit"))
            .withVertexShader(BLIT_SHADER)
            .withFragmentShader(BLIT_SHADER)
            .withVertexFormat(VertexFormats.EMPTY, DrawMode.TRIANGLES)
            .withSampler("Sampler0")
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withCull(false)
            .build();

    private static final Vector4f COLOR_MODULATOR = new Vector4f(1.0f, 1.0f, 1.0f, 1.0f);
    private static final Vector3f MODEL_OFFSET = new Vector3f(0.0f, 0.0f, 0.0f);
    private static final Matrix4f TEXTURE_MATRIX = new Matrix4f();

    private static GpuBuffer uniformBuffer;
    private static GpuBuffer dummyVertexBuffer;
    private static ByteBuffer dataBuffer;
    private static GpuTexture sourceTexture;
    private static GpuTextureView sourceTextureView;
    private static int sourceWidth;
    private static int sourceHeight;
    private static TextureFormat sourceFormat;
    private static boolean initialized;
    private static boolean failed;
    private static boolean loggedFirstDraw;
    private static boolean loggedFirstGlass;

    private LiquidGlass() {
    }

    /** {@code true} once a shader/runtime failure disabled the effect for the session. */
    public static boolean isFailed() {
        return failed;
    }

    /**
     * Copies the current framebuffer colour attachment into the glass source texture.
     *
     * <p>Call once per frame, before the first glass panel is drawn. While the click GUI is open
     * the framebuffer holds the world and nothing of the GUI yet, so the copy is the clean
     * backdrop every panel refracts.
     */
    public static void capture() {
        if (failed) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        Framebuffer framebuffer = mc.getFramebuffer();
        if (framebuffer == null || framebuffer.getColorAttachment() == null) return;

        try {
            init();
            ensureSource(framebuffer.textureWidth, framebuffer.textureHeight,
                    framebuffer.getColorAttachment().getFormat());

            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            GpuSampler sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
            try (RenderPass pass = encoder.createRenderPass(
                    () -> "Eucaliptus liquid glass capture",
                    sourceTextureView, OptionalInt.empty(), null, OptionalDouble.empty())) {
                pass.setPipeline(BLIT);
                pass.setVertexBuffer(0, dummyVertexBuffer);
                pass.bindTexture("Sampler0", framebuffer.getColorAttachmentView(), sampler);
                pass.draw(0, 6);
            }
        } catch (Throwable t) {
            failed = true;
            System.out.println("[LiquidGlass] capture failed: " + t);
        }
    }

    /**
     * Draws one liquid-glass panel, transforming {@code x/y/w/h} through the current GUI matrix so
     * the caller can keep working in the screen's own (scaled) coordinate space.
     *
     * @return {@code true} if the panel was drawn; {@code false} means the caller should fall back
     *         to its flat background (shader unavailable or a render failure).
     */
    public static boolean drawAt(DrawContext context, float x, float y, float width, float height,
                                 float radius, float blur, float distortion, float shine,
                                 float alpha, int tintArgb) {
        return drawAt(context, x, y, width, height, radius, blur, distortion, shine, alpha, tintArgb, 0f);
    }

    /**
     * As {@link #drawAt}, plus {@code smoke}: {@code 0} keeps the clear milky glass (click GUI),
     * {@code 1} turns it into a dark smoked sheet. The HUD has no full-screen scrim behind it, so a
     * little smoke keeps its light text readable on a bright sky.
     */
    public static boolean drawAt(DrawContext context, float x, float y, float width, float height,
                                 float radius, float blur, float distortion, float shine,
                                 float alpha, int tintArgb, float smoke) {
        if (failed || alpha <= 0.01f || width <= 0.5f || height <= 0.5f) return false;
        MinecraftClient mc = MinecraftClient.getInstance();
        Framebuffer framebuffer = mc.getFramebuffer();
        if (framebuffer == null || framebuffer.getColorAttachment() == null) return false;
        if (sourceTextureView == null) {
            capture();
        }
        if (sourceTextureView == null) return false;

        try {
            Matrix3x2fStack matrices = context.getMatrices();
            Vector2f topLeft = matrices.transformPosition(x, y, new Vector2f());
            float sx = (float) Math.sqrt(matrices.m00() * matrices.m00() + matrices.m01() * matrices.m01());
            float sy = (float) Math.sqrt(matrices.m10() * matrices.m10() + matrices.m11() * matrices.m11());

            int screenWidth = mc.getWindow().getScaledWidth();
            int screenHeight = mc.getWindow().getScaledHeight();
            Matrix4f ortho = new Matrix4f().setOrtho(0.0f, screenWidth, screenHeight, 0.0f, -1000.0f, 1000.0f);

            drawInternal(ortho, topLeft.x, topLeft.y, width * sx, height * sy,
                    radius * Math.min(sx, sy),
                    Math.max(0.75f, blur * Math.max(sx, sy)),
                    distortion * Math.max(sx, sy),
                    shine, tintArgb, alpha, 0.0f, MODE_GLASS, smoke);
            return true;
        } catch (Throwable t) {
            failed = true;
            System.out.println("[LiquidGlass] drawAt failed: " + t);
            return false;
        }
    }

    /**
     * Draws an anti-aliased solid rounded sheet. Used for the darkening scrim behind the GUI so
     * the same pipeline (and therefore the same rounded silhouette) covers the whole screen.
     */
    public static boolean drawSolid(DrawContext context, float x, float y, float width, float height,
                                    float radius, float alpha, int argb) {
        if (failed || alpha <= 0.01f || width <= 0.5f || height <= 0.5f) return false;
        try {
            Matrix3x2fStack matrices = context.getMatrices();
            Vector2f topLeft = matrices.transformPosition(x, y, new Vector2f());
            float sx = (float) Math.sqrt(matrices.m00() * matrices.m00() + matrices.m01() * matrices.m01());
            float sy = (float) Math.sqrt(matrices.m10() * matrices.m10() + matrices.m11() * matrices.m11());

            int screenWidth = MinecraftClient.getInstance().getWindow().getScaledWidth();
            int screenHeight = MinecraftClient.getInstance().getWindow().getScaledHeight();
            Matrix4f ortho = new Matrix4f().setOrtho(0.0f, screenWidth, screenHeight, 0.0f, -1000.0f, 1000.0f);

            drawInternal(ortho, topLeft.x, topLeft.y, width * sx, height * sy,
                    radius, 0.0f, 0.0f, 0.0f, argb, alpha, 0.0f, MODE_SOLID, 0f);
            return true;
        } catch (Throwable t) {
            failed = true;
            return false;
        }
    }

    private static void drawInternal(Matrix4f matrix, float x, float y, float width, float height,
                                     float radius, float blur, float distortion, float shine,
                                     int tintArgb, float alpha, float z, float mode, float smoke) {
        MinecraftClient mc = MinecraftClient.getInstance();
        Framebuffer framebuffer = mc.getFramebuffer();
        if (framebuffer == null || framebuffer.getColorAttachment() == null) return;

        init();
        int screenWidth = mc.getWindow().getScaledWidth();
        int screenHeight = mc.getWindow().getScaledHeight();

        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        prepareData(matrix, x, y, width, height, screenWidth, screenHeight,
                radius, blur, distortion, shine, tintArgb, alpha, z, mode, smoke);
        encoder.writeToBuffer(uniformBuffer.slice(), dataBuffer);

        GpuSampler sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
                .write(RenderSystem.getModelViewMatrix(), COLOR_MODULATOR, MODEL_OFFSET, TEXTURE_MATRIX);

        try (RenderPass pass = encoder.createRenderPass(
                () -> "Eucaliptus liquid glass",
                framebuffer.getColorAttachmentView(), OptionalInt.empty(), null, OptionalDouble.empty())) {
            pass.setPipeline(GLASS);
            pass.setVertexBuffer(0, dummyVertexBuffer);
            if (sourceTextureView != null) {
                pass.bindTexture("Sampler0", sourceTextureView, sampler);
            }
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setUniform("LiquidGlassData", uniformBuffer);
            pass.draw(0, 6);
            boolean solid = mode < -0.5f;
            if (solid ? !loggedFirstDraw : !loggedFirstGlass) {
                if (solid) {
                    loggedFirstDraw = true;
                } else {
                    loggedFirstGlass = true;
                }
                System.out.println("[LiquidGlass] " + (solid ? "scrim" : "glass") + " draw ok: rect="
                        + width + "x" + height + " blur=" + blur + " distortion=" + distortion
                        + " mode=" + mode + " screen=" + screenWidth + "x" + screenHeight);
            }
        }
    }

    private static void ensureSource(int width, int height, TextureFormat format) {
        if (sourceTexture != null && width == sourceWidth && height == sourceHeight && format == sourceFormat) {
            return;
        }
        if (sourceTextureView != null) {
            sourceTextureView.close();
            sourceTextureView = null;
        }
        if (sourceTexture != null) {
            sourceTexture.close();
            sourceTexture = null;
        }

        sourceTexture = RenderSystem.getDevice().createTexture(
                () -> "eucaliptus:liquid_glass_source",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING,
                format, Math.max(1, width), Math.max(1, height), 1, 1);
        sourceTextureView = RenderSystem.getDevice().createTextureView(sourceTexture);
        sourceWidth = width;
        sourceHeight = height;
        sourceFormat = format;
    }

    private static void prepareData(Matrix4f matrix, float x, float y, float width, float height,
                                    int screenWidth, int screenHeight, float radius, float blur,
                                    float distortion, float shine, int tintArgb, float alpha,
                                    float z, float mode, float smoke) {
        float red = ((tintArgb >> 16) & 0xFF) / 255.0f;
        float green = ((tintArgb >> 8) & 0xFF) / 255.0f;
        float blue = (tintArgb & 0xFF) / 255.0f;
        float tintAlpha = ((tintArgb >>> 24) & 0xFF) / 255.0f;
        float time = (System.currentTimeMillis() % 100000L) / 1000.0f;

        dataBuffer.clear();
        dataBuffer.putFloat(matrix.m00()).putFloat(matrix.m01()).putFloat(matrix.m02()).putFloat(matrix.m03());
        dataBuffer.putFloat(matrix.m10()).putFloat(matrix.m11()).putFloat(matrix.m12()).putFloat(matrix.m13());
        dataBuffer.putFloat(matrix.m20()).putFloat(matrix.m21()).putFloat(matrix.m22()).putFloat(matrix.m23());
        dataBuffer.putFloat(matrix.m30()).putFloat(matrix.m31()).putFloat(matrix.m32()).putFloat(matrix.m33());
        dataBuffer.putFloat(x).putFloat(y).putFloat(width).putFloat(height);
        dataBuffer.putFloat(screenWidth).putFloat(screenHeight).putFloat(smoke).putFloat(0.0f);
        dataBuffer.putFloat(radius).putFloat(blur).putFloat(distortion).putFloat(shine);
        dataBuffer.putFloat(red).putFloat(green).putFloat(blue).putFloat(tintAlpha);
        dataBuffer.putFloat(alpha).putFloat(z).putFloat(time).putFloat(mode);
        dataBuffer.flip();
        ensureBuffer();
    }

    private static void ensureBuffer() {
        int size = dataBuffer.remaining();
        if (uniformBuffer == null || uniformBuffer.size() < size) {
            if (uniformBuffer != null) {
                uniformBuffer.close();
            }
            uniformBuffer = RenderSystem.getDevice().createBuffer(
                    () -> "eucaliptus:liquid_glass_uniform",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, DATA_BYTES);
        }
    }

    private static void init() {
        if (initialized) return;
        dataBuffer = MemoryUtil.memAlloc(DATA_BYTES);
        ByteBuffer dummy = MemoryUtil.memAlloc(4);
        dummy.putInt(0).flip();
        dummyVertexBuffer = RenderSystem.getDevice().createBuffer(
                () -> "eucaliptus:liquid_glass_dummy", GpuBuffer.USAGE_VERTEX, dummy);
        MemoryUtil.memFree(dummy);
        initialized = true;
    }

    /** Releases every GPU resource. Called when the client shuts down. */
    public static void shutdown() {
        if (uniformBuffer != null) {
            uniformBuffer.close();
            uniformBuffer = null;
        }
        if (dummyVertexBuffer != null) {
            dummyVertexBuffer.close();
            dummyVertexBuffer = null;
        }
        if (dataBuffer != null) {
            MemoryUtil.memFree(dataBuffer);
            dataBuffer = null;
        }
        if (sourceTextureView != null) {
            sourceTextureView.close();
            sourceTextureView = null;
        }
        if (sourceTexture != null) {
            sourceTexture.close();
            sourceTexture = null;
        }
        initialized = false;
        failed = false;
        sourceWidth = 0;
        sourceHeight = 0;
        sourceFormat = null;
    }
}