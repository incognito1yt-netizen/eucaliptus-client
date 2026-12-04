package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Disconnects the moment something that would kill you shows up: a player inside the configured
 * range or health below the threshold.
 *
 * <p>Only runs in multiplayer - a singleplayer world has no one to log out from.</p>
 */
public class AutoLogout extends Module {
    private final Setting<Double> range = new Setting<>("Range", 24.0, 4.0, 128.0)
            .describe("Zasieg, w ktorym gracz powoduje wylogowanie.");
    private final Setting<Boolean> onPlayer = new Setting<>("On Player", true)
            .describe("Wyloguj, gdy inny gracz jest w zasiegu.");
    private final Setting<Boolean> onHealth = new Setting<>("On Health", true)
            .describe("Wyloguj przy krytycznym HP.");
    private final Setting<Double> minHealth = new Setting<>("Min Health", 6.0, 1.0, 20.0)
            .describe("Prog HP (1 = pol serca).");
    private final Setting<Boolean> ignoreFriends = new Setting<>("Ignore Friends", true)
            .describe("Nie wylogowuj z powodu osob z listy znajomych.");
    private final Setting<Integer> grace = new Setting<>("Grace (ms)", 1500, 0, 10000)
            .describe("Opóźnienie po wlaczeniu modulu, zeby nie wywalic od razu po wejsciu.");

    private long enabledAt = 0L;

    public AutoLogout() {
        super("Auto Logout", "Rozlacza przy graczu w zasiegu lub krytycznym HP", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(onPlayer);
        addSetting(onHealth);
        addSetting(minHealth);
        addSetting(ignoreFriends);
        addSetting(grace);
    }

    @Override
    public void onEnable() {
        enabledAt = System.currentTimeMillis();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null || mc.getNetworkHandler() == null) return;
        if (mc.isInSingleplayer()) return;
        if (mc.player.isSpectator() || mc.player.isDead()) return;
        if (System.currentTimeMillis() - enabledAt < grace.getValue()) return;

        if (onHealth.getValue()) {
            float health = mc.player.getHealth() + mc.player.getAbsorptionAmount();
            if (health > 0.0f && health <= minHealth.getValue().floatValue()) {
                disconnect("krytyczne HP (" + String.format(java.util.Locale.ROOT, "%.1f", health) + ")");
                return;
            }
        }

        if (!onPlayer.getValue()) return;
        double maxSq = range.getValue() * range.getValue();
        for (AbstractClientPlayerEntity other : mc.world.getPlayers()) {
            if (other == mc.player || other.isSpectator() || other.isDead()) continue;
            if (other.getUuid().equals(mc.player.getUuid())) continue;
            if (ignoreFriends.getValue() && FriendList.isFriend(other.getName().getString())) continue;
            if (other.squaredDistanceTo(mc.player) > maxSq) continue;
            disconnect("gracz " + other.getName().getString() + " w zasiegu");
            return;
        }
    }

    private void disconnect(String why) {
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        setEnabled(false);
        mc.getNetworkHandler().getConnection().disconnect(Text.literal("[AutoLogout] " + why));
    }

    /** Unused but kept to mirror the other modules' shape. */
    @SuppressWarnings("unused")
    private boolean isPlayer(PlayerEntity entity) {
        return entity instanceof AbstractClientPlayerEntity;
    }
}