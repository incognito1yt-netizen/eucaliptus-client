package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;
import java.util.UUID;

/**
 * Flags entities that behave like server-side fake players (NPC shops, anti-cheat bots,
 * aura test dummies). Kill Aura, Trigger Bot and the ESP filters consult
 * {@link #shouldIgnore(Entity)} so a bot never steals a target slot.
 *
 * <p>The heuristics stay client-side and cheap: a name pattern, a missing tab-list entry,
 * a profile without skin properties, and optionally an offline (v3) UUID.
 */
public class AntiBot extends Module {
    private static final String[] BOT_TOKENS = {
            "bot", "npc", "citizen", "cit-", "shop", "guard", "dummy"
    };

    private final Setting<Boolean> nameFilter = new Setting<>("Name Filter", true)
            .describe("Traktuje nazwy typu bot/npc/shop jako boty.");
    private final Setting<Boolean> tabCheck = new Setting<>("Tab Check", false)
            .describe("Gracz spoza listy TAB jest botem.");
    private final Setting<Boolean> skinCheck = new Setting<>("Skin Check", true)
            .describe("Profil bez tekstur skina jest botem.");
    private final Setting<Boolean> uuidCheck = new Setting<>("Offline UUID", false)
            .describe("UUID w wersji 3 (offline) jest botem - uwaga na serwery cracked.");

    public AntiBot() {
        super("Anti Bot", "Odróżnia prawdziwych graczy od botów i NPC",
                ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(nameFilter);
        addSetting(tabCheck);
        addSetting(skinCheck);
        addSetting(uuidCheck);
    }

    @Override
    public void onTick() {
        // Pure classifier: the combat modules pull the result on demand.
    }

    /** True when the Anti Bot module is on and the entity looks like a fake player. */
    public static boolean shouldIgnore(Entity entity) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return false;
        AntiBot module = client.getModuleManager().getModule(AntiBot.class);
        return module != null && module.isEnabled() && module.isBot(entity);
    }

    public boolean isBot(Entity entity) {
        if (!(entity instanceof PlayerEntity player)) return false;
        if (mc.player != null && player == mc.player) return false;

        String name = player.getName().getString();
        if (nameFilter.getValue() && name != null) {
            String lower = name.toLowerCase(Locale.ROOT);
            for (String token : BOT_TOKENS) {
                if (lower.contains(token)) return true;
            }
        }

        PlayerListEntry entry = mc.getNetworkHandler() != null
                ? mc.getNetworkHandler().getPlayerListEntry(player.getUuid()) : null;

        if (tabCheck.getValue() && entry == null) return true;

        if (skinCheck.getValue() && entry != null) {
            var profile = entry.getProfile();
            if (profile == null || !profile.properties().containsKey("textures")) return true;
        }

        if (uuidCheck.getValue()) {
            UUID uuid = player.getUuid();
            if (uuid != null && uuid.version() != 4) return true;
        }
        return false;
    }
}