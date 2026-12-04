package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.movement.TargetStrafe;
import net.minecraft.client.input.Input;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * TargetStrafe steering.
 *
 * <p>In 1.21.11 the old public {@code movementForward}/{@code movementSideways}
 * pair was replaced by the protected {@code Input.movementVector}, which
 * {@code KeyboardInput.tick()} rebuilds from the key bindings every tick and
 * which vanilla only reads back through {@link Input#getMovementInput()}.
 * {@code TargetStrafe} cannot rewrite the protected field from another class,
 * so the computed orbit vector is served through this getter instead.</p>
 */
@Mixin(Input.class)
public abstract class MixinInput {

    @Inject(method = "getMovementInput", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$forcedMovementInput(CallbackInfoReturnable<Vec2f> cir) {
        Vec2f forced = TargetStrafe.getForcedInput();
        if (forced != null) {
            cir.setReturnValue(forced);
        }
    }
}
