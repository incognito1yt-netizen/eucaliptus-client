package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import org.lwjgl.glfw.GLFW;

/**
 * AutoReset - jesli hity przestaja wchodzic (ghost hity), wylacza i wlacza
 * wybrane moduly automatycznie, aby przywrocic poprawne trafienia.
 */
public class AutoReset extends Module {
    private final Setting<Integer> ghostHits = new Setting<>("Ghost Hits", 3, 1, 10)
            .describe("Ile nietrafionych ciosow z rzedu uruchamia reset.");
    private final Setting<Integer> window = new Setting<>("Check Window (ms)", 350, 100, 1000)
            .describe("Po jakim czasie bez obrazen cios uznawany jest za nietrafiony.");
    private final Setting<Integer> cooldown = new Setting<>("Reset Cooldown (ms)", 2000, 50, 10000)
            .describe("Minimalna przerwa miedzy resetami.");
    private final Setting<Boolean> killAura = new Setting<>("Kill Aura", true)
            .describe("Resetuj Kill Aure.");
    private final Setting<Boolean> backtrack = new Setting<>("Backtrack", true)
            .describe("Resetuj Backtrack.");
    private final Setting<Boolean> shieldBreaker = new Setting<>("Shield Breaker", true)
            .describe("Resetuj Shield Breaker.");
    private final Setting<Boolean> maceAura = new Setting<>("Mace Aura", true)
            .describe("Resetuj Mace Aure.");
    private final Setting<Boolean> triggerBot = new Setting<>("Trigger Bot", false)
            .describe("Resetuj Trigger Bota.");

    private int pendingId = -1;
    private long pendingTime = 0L;
    private int ghostCount = 0;
    private long lastResetTime = 0L;

    public AutoReset() {
        super("Auto Reset", "Resets modules automatically when hits stop landing", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(ghostHits);
        addSetting(window);
        addSetting(cooldown);
        addSetting(killAura);
        addSetting(backtrack);
        addSetting(shieldBreaker);
        addSetting(maceAura);
        addSetting(triggerBot);
    }

    @Override
    public void onEnable() {
        ghostCount = 0;
        pendingId = -1;
    }

    @Override
    public void onDisable() {
        pendingId = -1;
        ghostCount = 0;
    }

    /** Called from the attack mixin whenever we attack an entity. */
    public void onAttack(Entity target) {
        if (!isEnabled()) return;
        if (!(target instanceof LivingEntity)) return;
        pendingId = target.getId();
        pendingTime = System.currentTimeMillis();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (pendingId == -1) return;

        long now = System.currentTimeMillis();
        if (now - pendingTime < window.getValue()) return;

        Entity target = mc.world.getEntityById(pendingId);
        boolean landed = false;
        if (target instanceof LivingEntity living && target != mc.player && living.isAlive()) {
            landed = living.hurtTime > 0;
        }
        pendingId = -1;

        if (landed) {
            ghostCount = 0;
            return;
        }

        ghostCount++;
        if (ghostCount < ghostHits.getValue()) return;
        if (now - lastResetTime < cooldown.getValue()) return;

        quality();
        doReset();
        ghostCount = 0;
        lastResetTime = System.currentTimeMillis();
    }

    private void quality() {
        EucaliptusClient.LOGGER.debug("[AutoReset] {} ghost hits detected, resetting combat modules", ghostCount);
    }

    private void doReset() {
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;

        onDisable();
        toggleModule(mm, KillAura.class, killAura);
        toggleModule(mm, Backtrack.class, backtrack);
        toggleModule(mm, ShieldBreaker.class, shieldBreaker);
        toggleModule(mm, MaceAura.class, maceAura);
        toggleModule(mm, TriggerBot.class, triggerBot);
        onEnable();
    }

    private void toggleModule(ModuleManager mm, Class<? extends Module> clazz, Setting<Boolean> setting) {
        if (!setting.getValue()) return;
        Module m = mm.getModule(clazz);
        if (m != null && m.isEnabled()) {
            m.disable();
            m.enable();
        }
    }
}