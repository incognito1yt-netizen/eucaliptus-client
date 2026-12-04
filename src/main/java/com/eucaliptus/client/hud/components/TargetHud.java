package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.HudEditorScreen;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.modules.combat.KillAura;
import com.eucaliptus.client.module.modules.combat.MaceAura;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;

import java.util.Locale;

/**
 * Shows the entity under the crosshair: head, name, distance, an eased health bar
 * and the armour value. The card lingers for a moment after the crosshair leaves
 * the target so a fight does not make it flicker, and it renders a preview row in
 * the HUD editor so it can be positioned without a mob nearby.
 */
public class TargetHud extends HudElement {
    private static final int WIDTH = 150;
    private static final int HEIGHT = 40;
    private static final int PAD = 5;
    private static final int HEAD = 20;
    private static final long LINGER_MS = 350L;

    private LivingEntity target;
    private long lastSeen;
    private float smoothHealth;

    /** Truncating a long name allocates substrings; cache the fitted result. */
    private String fitInput;
    private int fitMaxW = -1;
    private String fitOutput = "";

    public TargetHud() {
        super("Target HUD", 250f, 20f);
        setBounds(WIDTH, HEIGHT);
    }

    private boolean inEditor() {
        return mc.currentScreen instanceof HudEditorScreen;
    }

    @Override
    protected boolean b() {
        if (inEditor()) return true;
        return target != null && target.isAlive() && (resolveTarget() == target
                || System.currentTimeMillis() - lastSeen < LINGER_MS);
    }

    @Override
    protected void update() {
        LivingEntity seen = resolveTarget();
        if (seen != null) {
            if (seen != target) {
                target = seen;
                smoothHealth = seen.getHealth();
            }
            lastSeen = System.currentTimeMillis();
            smoothHealth += (seen.getHealth() - smoothHealth) * 0.3f;
            if (Math.abs(seen.getHealth() - smoothHealth) < 0.01f) smoothHealth = seen.getHealth();
        } else if (System.currentTimeMillis() - lastSeen > LINGER_MS || (target != null && !target.isAlive())) {
            target = null;
        }
    }

    private LivingEntity resolveTarget() {
        if (mc.targetedEntity instanceof LivingEntity living && living != mc.player && living.isAlive()) {
            return living;
        }
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return null;
        ModuleManager mm = client.getModuleManager();

        KillAura ka = mm.getModule(KillAura.class);
        if (ka != null && ka.isEnabled() && ka.getCurrentTarget() instanceof LivingEntity living
                && living != mc.player && living.isAlive()) {
            return living;
        }
        MaceAura mace = mm.getModule(MaceAura.class);
        if (mace != null && mace.isEnabled() && mace.getCurrentTarget() instanceof LivingEntity living
                && living != mc.player && living.isAlive()) {
            return living;
        }
        return null;
    }

    @Override
    public void render(DrawContext c, float delta) {
        int x = getRenderX();
        int y = getRenderY();
        renderBackground(c, WIDTH, HEIGHT);

        LivingEntity t = target;
        boolean preview = t == null;
        String name = preview ? "Target" : t.getName().getString();
        float maxHp = preview ? 20f : Math.max(1f, t.getMaxHealth());
        float hp = preview ? Math.min(13.5f, maxHp) : Math.max(0f, smoothHealth);
        float ratio = Math.max(0f, Math.min(1f, hp / maxHp));
        int armor = preview ? 9 : t.getArmor();
        String dist = preview
                ? "2.4 m"
                : String.format(Locale.ROOT, "%.1f m", mc.player == null ? 0f : mc.player.distanceTo(t));

        drawHead(c, t, x + PAD, y + PAD + 2);

        int textX = x + PAD + HEAD + 5;
        int right = x + WIDTH - 6;
        int distW = DText.width(dist, 10, Style.SUISSE);
        DText.draw(c, fit(name, 13, Style.LOHISEK, right - textX - distW - 6),
                textX, y + 7, 13, HudStyle.TEXT, Style.LOHISEK);
        DText.right(c, dist, right, y + 10, 10, HudStyle.GRAY, Style.SUISSE);

        int barX = textX;
        int barY = y + 24;
        int barW = right - barX;
        HudStyle.chip(c, barX, barY, barW, 4, 2, HudStyle.SLOT);
        int fill = Math.round(barW * ratio);
        if (fill > 0) {
            HudStyle.aa(c, barX, barY, Math.max(3, fill), 4, 2, healthColor(ratio));
            if (fill > 6) {
                c.fill(barX + 2, barY, barX + fill - 2, barY + 1, 0x40FFFFFF);
            }
        }

        String hpText = preview
                ? "13.5 / 20"
                : String.format(Locale.ROOT, "%.1f / %.0f", t.getHealth(), maxHp);
        DText.draw(c, "HP " + hpText, textX, y + 30, 9, HudStyle.GRAY, Style.SUISSE);
        DText.right(c, "ARM " + armor, right, y + 30 + DText.fontHeight(9) / 2, 9,
                armor > 0 ? HudStyle.ACCENT_SOFT : HudStyle.GRAY, Style.SUISSE);

        setBounds(WIDTH, HEIGHT);
    }

    private void drawHead(DrawContext c, LivingEntity t, int x, int y) {
        HudStyle.chip(c, x, y, HEAD, HEAD, 5, HudStyle.SLOT);
        if (t instanceof AbstractClientPlayerEntity player) {
            PlayerSkinDrawer.draw(c, player.getSkin(), x + 1, y + 1, HEAD - 2, 0xFFFFFFFF);
        } else {
            HudStyle.chip(c, x + 1, y + 1, HEAD - 2, HEAD - 2, 4,
                    HudStyle.withAlpha(HudStyle.ACCENT, 0.55f));
            String source = t == null ? "" : t.getName().getString();
            String initial = source.isEmpty() ? "?" : source.substring(0, 1).toUpperCase(Locale.ROOT);
            DText.centered(c, initial, x + HEAD / 2, y + HEAD / 2 + 1, 12, 0xFFFFFFFF, Style.LOHISEK);
        }
    }

    private String fit(String s, int size, Style style, int maxW) {
        if (maxW <= 0) return "";
        if (s.equals(fitInput) && maxW == fitMaxW) return fitOutput;
        String result;
        if (DText.width(s, size, style) <= maxW) {
            result = s;
        } else {
            String suffix = "..";
            int i = s.length();
            while (i > 0 && DText.width(s.substring(0, i) + suffix, size, style) > maxW) {
                i--;
            }
            result = s.substring(0, i) + suffix;
        }
        fitInput = s;
        fitMaxW = maxW;
        fitOutput = result;
        return result;
    }

    private static int healthColor(float ratio) {
        if (ratio >= 0.5f) {
            return HudStyle.lerp(0xFFE8C15A, 0xFF5AD28A, (ratio - 0.5f) * 2f);
        }
        return HudStyle.lerp(0xFFE85A5A, 0xFFE8C15A, ratio * 2f);
    }
}
