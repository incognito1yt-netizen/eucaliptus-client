package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import org.lwjgl.glfw.GLFW;

import java.util.UUID;

/**
 * Anonymises other players for screenshots/streams: their displayed name is replaced by a single
 * fake name and their skin is swapped for the default one.
 *
 * <p>The name hook is a static helper the nametag modules call, so no rendering code has to know
 * about this module. The skin swap lives in {@code MixinPlayerListEntry}, which returns the
 * vanilla default texture for anonymised profiles.
 */
public class Protect extends Module {
    private final Setting<Boolean> hideNames = new Setting<>("Hide Names", true)
            .describe("Zamienia nazwy innych graczy na wspólną.");
    private final Setting<String> fakeName = new Setting<>("Fake Name", "Player")
            .describe("Nazwa pokazywana zamiast prawdziwych nicków.");
    private final Setting<Boolean> hideSkins = new Setting<>("Hide Skins", true)
            .describe("Zamienia skina innych graczy na domyślnego.");
    private final Setting<Boolean> includeSelf = new Setting<>("Include Self", false)
            .describe("Anonimizuj także własną postać.");

    public Protect() {
        super("Protect", "Anonimizuje nazwy i skiny graczy",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(hideNames);
        addSetting(fakeName);
        addSetting(hideSkins);
        addSetting(includeSelf);
    }

    @Override
    public void onTick() {
        // Stateless; the render/mixin hooks query the settings.
    }

    private static Protect instance() {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return null;
        Protect module = client.getModuleManager().getModule(Protect.class);
        return module != null && module.isEnabled() ? module : null;
    }

    /** True when the given player's name should be replaced. */
    public static boolean hidesName(PlayerEntity player) {
        Protect module = instance();
        if (module == null || !module.hideNames.getValue()) return false;
        return module.applies(player);
    }

    /**
     * Display name for a player, anonymised when Protect is active. A {@code null} player means
     * "an unknown player" (a logout spot), which is anonymised whenever Hide Names is on.
     */
    public static String displayName(PlayerEntity player, String original) {
        Protect module = instance();
        if (module == null || !module.hideNames.getValue()) return original;
        if (player != null && !module.applies(player)) return original;
        String fake = module.fakeName.getValue();
        return fake == null || fake.isBlank() ? "Player" : fake;
    }

    /** Used by the skin mixin: true when this profile's texture should be replaced. */
    public static boolean hidesSkin(UUID uuid) {
        Protect module = instance();
        if (module == null || !module.hideSkins.getValue() || uuid == null) return false;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null && mc.player.getUuid().equals(uuid) && !module.includeSelf.getValue()) {
            return false;
        }
        return true;
    }

    private boolean applies(PlayerEntity player) {
        if (player == null) return false;
        if (mc.player != null && player == mc.player && !includeSelf.getValue()) return false;
        return true;
    }
}