package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.EntityHitResult;
import org.lwjgl.glfw.GLFW;

/**
 * Toggles a player on the shared {@link FriendList} when the middle mouse button is pressed while
 * looking at them. The click itself is captured in {@code MixinMouse}, which calls
 * {@link #onMiddleClick()} so the module only has to care about the target.
 */
public class MiddleClickFriend extends Module {
    private final Setting<Boolean> notify = new Setting<>("Notify", true)
            .describe("Pokazuje komunikat na pasku akcji po zmianie listy znajomych.");
    private final Setting<Boolean> chat = new Setting<>("Chat Message", false)
            .describe("Wysyła informację także na czat.");

    public MiddleClickFriend() {
        super("Middle Click Friend", "Dodaje graczy do znajomych środkowym przyciskiem myszy",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(notify);
        addSetting(chat);
    }

    @Override
    public void onTick() {
        // Stateless; the click hook drives it.
    }

    /** Called from {@code MixinMouse} on a middle-button press. */
    public static void onMiddleClick() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.currentScreen != null) return;

        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return;
        MiddleClickFriend module = client.getModuleManager().getModule(MiddleClickFriend.class);
        if (module == null || !module.isEnabled()) return;

        if (!(mc.crosshairTarget instanceof EntityHitResult hit)) return;
        Entity entity = hit.getEntity();
        if (!(entity instanceof PlayerEntity player) || player == mc.player) return;

        String name = player.getName().getString();
        boolean friend = FriendList.toggle(name);
        module.message(Text.literal(friend
                ? name + " dodany do znajomych"
                : name + " usuniety ze znajomych"));

        if (client.getConfigManager() != null) client.getConfigManager().save();
    }

    private void message(Text text) {
        if (mc.player == null) return;
        if (notify.getValue()) mc.player.sendMessage(text, true);
        if (chat.getValue()) mc.player.sendMessage(text, false);
    }
}