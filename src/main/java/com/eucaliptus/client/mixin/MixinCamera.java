package com.eucaliptus.client.mixin;

import com.eucaliptus.client.bot.BotManager;
import com.eucaliptus.client.module.modules.misc.Freecam;
import com.eucaliptus.client.module.modules.render.FreeLook;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Bot view: after {@link Camera#update} has placed the camera on the focused entity, move it to
 * the watched bot's real position and rotation whenever that bot has no player entity in the
 * local world.
 *
 * <p>{@code update} runs once per frame from {@code GameRenderer.updateCamera}, and the render
 * pass reads only the camera's position and rotation, so overriding both here makes the world
 * render from the bot's eyes. When the bot entity <em>is</em> present, the mixin does nothing and
 * the normal entity-follow camera (with its interpolation) is kept.
 */
@Mixin(Camera.class)
public abstract class MixinCamera {

    @Shadow
    protected abstract void setPos(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "update", at = @At("RETURN"))
    private void eucaliptus$botViewCamera(World area, Entity focusedEntity, boolean thirdPerson,
                                          boolean inverseView, float tickProgress, CallbackInfo ci) {
        BotManager.ViewPose pose = BotManager.get().detachedViewPose();
        if (pose == null) return;
        setPos(pose.x(), pose.y(), pose.z());
        setRotation(pose.yaw(), pose.pitch());
    }

    /** Freecam: render from the detached position while the body stays where it is. */
    @Inject(method = "update", at = @At("RETURN"))
    private void eucaliptus$freecam(World area, Entity focusedEntity, boolean thirdPerson,
                                    boolean inverseView, float tickProgress, CallbackInfo ci) {
        Vec3d pos = Freecam.cameraPos();
        if (pos == null) return;
        setPos(pos.x, pos.y, pos.z);
        setRotation(Freecam.cameraYaw(), Freecam.cameraPitch());
    }

    /** Free Look: keep the body's camera position but apply the mouse-only angles. */
    @Inject(method = "update", at = @At("RETURN"))
    private void eucaliptus$freeLook(World area, Entity focusedEntity, boolean thirdPerson,
                                     boolean inverseView, float tickProgress, CallbackInfo ci) {
        if (!FreeLook.isActive()) return;
        setRotation(FreeLook.cameraYaw(), FreeLook.cameraPitch());
    }
}