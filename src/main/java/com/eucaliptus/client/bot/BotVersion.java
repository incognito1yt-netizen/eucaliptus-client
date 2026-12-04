package com.eucaliptus.client.bot;

import java.util.Arrays;
import java.util.List;

/**
 * One selectable server version, carrying the handful of packet ids the bot actually speaks.
 *
 * <p>The ids below come from the vanilla protocol tables: login is stable across every version we
 * support, while configuration only exists from 1.20.2 on and its layout changed again in 1.20.5
 * (and once more with the code-of-conduct dialog in 1.21.9+). Everything that can be derived from
 * the protocol number is derived, so a wrong constant can only ever be one of the play ids.
 */
public enum BotVersion {
    V1_8_9("1.8.9", 47, 0x00, 0x00, 0x08, 0x04, 0x40, 0x02, -1, -1, -1, 0x01, 0x2F, 0x09, 0x01, -1, 0x34, 0x09, -1, -1, -1, -1, -1, 0x06, -1, -1, 0x18, -1),
    V1_12_2("1.12.2", 340, 0x1F, 0x0B, 0x2F, 0x0D, 0x1A, 0x0F, -1, -1, -1, 0x23, 0x16, 0x3A, 0x02, -1, 0x24, 0x1A, 0x20, -1, -1, -1, -1, 0x0E, 0x10, 0x43, 0x4C, -1),
    V1_16_5("1.16.5", 754, 0x1F, 0x10, 0x34, 0x12, 0x19, 0x0E, -1, -1, -1, 0x24, 0x15, 0x3F, 0x03, -1, 0x25, 0x25, 0x2F, -1, -1, -1, -1, 0x13, 0x16, 0x4B, 0x56, -1),
    V1_20_1("1.20.1", 763, 0x23, 0x12, 0x3C, 0x14, 0x1A, -1, 0x35, 0x64, 0x1B, 0x28, 0x14, 0x4D, 0x05, 0x04, 0x29, 0x28, 0x32, 0x0B, 0x46, 0x5D, 0x5F, 0x15, 0x18, 0x59, 0x68, -1),
    V1_20_4("1.20.4", 765, 0x24, 0x15, 0x3E, 0x17, 0x1B, -1, 0x37, 0x69, 0x1C, 0x29, 0x15, 0x51, 0x05, 0x04, 0x2A, 0x2C, 0x36, 0x0A, 0x4A, 0x61, 0x63, 0x18, 0x1B, 0x5D, 0x6D, -1),
    V1_21_1("1.21.1", 767, 0x26, 0x18, 0x40, 0x1A, 0x1D, -1, 0x39, 0x6C, 0x1E, 0x2B, 0x15, 0x53, 0x06, 0x04, 0x2C, 0x2F, 0x39, 0x0A, 0x4C, 0x63, 0x65, 0x1B, 0x1E, 0x5F, 0x70, -1),
    V1_21_4("1.21.4", 769, 0x27, 0x1A, 0x42, 0x1C, 0x1D, -1, 0x3B, 0x73, 0x1E, 0x2C, 0x15, 0x63, 0x07, 0x05, 0x2D, 0x33, 0x3D, 0x0A, 0x51, 0x6A, 0x6C, 0x1D, 0x20, 0x65, 0x77, 0x20),
    V1_21_11("1.21.11", 774, 0x2B, 0x1B, 0x46, 0x1D, 0x20, -1, 0x3F, 0x77, 0x21, 0x30, 0x14, 0x67, 0x08, 0x06, 0x31, 0x34, 0x40, 0x09, 0x55, 0x6E, 0x70, 0x1E, 0x21, 0x69, 0x7B, 0x23);

    private final String label;
    private final int protocol;
    private final int playKeepAliveClientbound;
    private final int playKeepAliveServerbound;
    private final int playPositionClientbound;
    private final int playPositionServerbound;
    private final int playDisconnectClientbound;
    private final int legacyChatClientbound;
    private final int playerChatClientbound;
    private final int systemChatClientbound;
    private final int profilelessChatClientbound;
    private final int playLoginClientbound;
    private final int playSetSlotClientbound;
    private final int playHeldItemClientbound;
    private final int chatMessageServerbound;
    private final int chatCommandServerbound;
    private final int playMapClientbound;
    private final int playHeldItemSlotServerbound;
    private final int playUseItemServerbound;
    private final int playBossBarClientbound;
    private final int playActionBarClientbound;
    private final int playSubtitleClientbound;
    private final int playTitleClientbound;
    private final int playPositionLookServerbound;
    private final int playVehicleMoveServerbound;
    private final int playSetPassengersClientbound;
    private final int playEntityTeleportClientbound;
    private final int playSyncEntityPositionClientbound;

    BotVersion(String label, int protocol, int playKeepAliveClientbound, int playKeepAliveServerbound,
               int playPositionClientbound, int playPositionServerbound, int playDisconnectClientbound,
               int legacyChatClientbound, int playerChatClientbound, int systemChatClientbound,
               int profilelessChatClientbound, int playLoginClientbound, int playSetSlotClientbound,
               int playHeldItemClientbound, int chatMessageServerbound, int chatCommandServerbound,
               int playMapClientbound, int playHeldItemSlotServerbound, int playUseItemServerbound,
               int playBossBarClientbound, int playActionBarClientbound, int playSubtitleClientbound,
               int playTitleClientbound, int playPositionLookServerbound, int playVehicleMoveServerbound,
               int playSetPassengersClientbound, int playEntityTeleportClientbound,
               int playSyncEntityPositionClientbound) {
        this.label = label;
        this.protocol = protocol;
        this.playKeepAliveClientbound = playKeepAliveClientbound;
        this.playKeepAliveServerbound = playKeepAliveServerbound;
        this.playPositionClientbound = playPositionClientbound;
        this.playPositionServerbound = playPositionServerbound;
        this.playDisconnectClientbound = playDisconnectClientbound;
        this.legacyChatClientbound = legacyChatClientbound;
        this.playerChatClientbound = playerChatClientbound;
        this.systemChatClientbound = systemChatClientbound;
        this.profilelessChatClientbound = profilelessChatClientbound;
        this.playLoginClientbound = playLoginClientbound;
        this.playSetSlotClientbound = playSetSlotClientbound;
        this.playHeldItemClientbound = playHeldItemClientbound;
        this.chatMessageServerbound = chatMessageServerbound;
        this.chatCommandServerbound = chatCommandServerbound;
        this.playMapClientbound = playMapClientbound;
        this.playHeldItemSlotServerbound = playHeldItemSlotServerbound;
        this.playUseItemServerbound = playUseItemServerbound;
        this.playBossBarClientbound = playBossBarClientbound;
        this.playActionBarClientbound = playActionBarClientbound;
        this.playSubtitleClientbound = playSubtitleClientbound;
        this.playTitleClientbound = playTitleClientbound;
        this.playPositionLookServerbound = playPositionLookServerbound;
        this.playVehicleMoveServerbound = playVehicleMoveServerbound;
        this.playSetPassengersClientbound = playSetPassengersClientbound;
        this.playEntityTeleportClientbound = playEntityTeleportClientbound;
        this.playSyncEntityPositionClientbound = playSyncEntityPositionClientbound;
    }

    public String label() {
        return label;
    }

    public int protocol() {
        return protocol;
    }

    /** 1.20.2 introduced the configuration state. */
    public boolean hasConfiguration() {
        return protocol >= 764;
    }

    /** The first configuration layout, shipped in 1.20.2 - 1.20.4. */
    public boolean legacyConfiguration() {
        return protocol >= 764 && protocol < 767;
    }

    /** Configuration with the cookie / known-packs packets (1.20.5 - 1.21.8). */
    public boolean modernConfiguration() {
        return protocol >= 767 && protocol < 774;
    }

    /** Configuration with the code-of-conduct dialog (1.21.9+). */
    public boolean codeOfConduct() {
        return protocol >= 774;
    }

    /** Login Start UUID field: absent before 1.19.3, optional in 1.20.1, mandatory afterwards. */
    public boolean loginStartHasUuid() {
        return protocol >= 761;
    }

    public boolean loginStartUuidOptional() {
        return protocol >= 761 && protocol < 764;
    }

    public boolean loginAcknowledged() {
        return protocol >= 764;
    }

    public boolean longKeepAlive() {
        return protocol >= 340;
    }

    /** 1.21.4 moved the teleport id to the front and added a velocity triple. */
    public boolean modernPositionPacket() {
        return protocol >= 769;
    }

    /** 1.21.4 replaced the on-ground boolean with a MovementFlags bitfield. */
    public boolean movementFlagsByte() {
        return protocol >= 769;
    }

    public boolean hasTeleportConfirm() {
        return protocol >= 340;
    }

    public int playKeepAliveClientbound() {
        return playKeepAliveClientbound;
    }

    public int playKeepAliveServerbound() {
        return playKeepAliveServerbound;
    }

    public int playPositionClientbound() {
        return playPositionClientbound;
    }

    public int playPositionServerbound() {
        return playPositionServerbound;
    }

    public int playDisconnectClientbound() {
        return playDisconnectClientbound;
    }

    public int legacyChatClientbound() {
        return legacyChatClientbound;
    }

    public int playerChatClientbound() {
        return playerChatClientbound;
    }

    public int systemChatClientbound() {
        return systemChatClientbound;
    }

    public int profilelessChatClientbound() {
        return profilelessChatClientbound;
    }

    public int playLoginClientbound() {
        return playLoginClientbound;
    }

    public int playSetSlotClientbound() {
        return playSetSlotClientbound;
    }

    public int playHeldItemClientbound() {
        return playHeldItemClientbound;
    }

    /** Clientbound map update (the captcha image). -1 when the version cannot show maps. */
    public int playMapClientbound() {
        return playMapClientbound;
    }

    /** Serverbound hotbar selection. -1 for versions without the packet. */
    public int playHeldItemSlotServerbound() {
        return playHeldItemSlotServerbound;
    }

    /** Serverbound use item (right click). -1 for versions without the packet. */
    public int playUseItemServerbound() {
        return playUseItemServerbound;
    }

    public int playBossBarClientbound() {
        return playBossBarClientbound;
    }

    public int playActionBarClientbound() {
        return playActionBarClientbound;
    }

    public int playSubtitleClientbound() {
        return playSubtitleClientbound;
    }

    public int playTitleClientbound() {
        return playTitleClientbound;
    }

    /** Serverbound position + rotation, used for the movement heartbeat. */
    public int playPositionLookServerbound() {
        return playPositionLookServerbound;
    }

    /** Serverbound vehicle move (boat / minecart). -1 when the version has no such packet. */
    public int playVehicleMoveServerbound() {
        return playVehicleMoveServerbound;
    }

    /** Clientbound set-passengers, the packet that tells a bot it is riding something. */
    public int playSetPassengersClientbound() {
        return playSetPassengersClientbound;
    }

    /** Clientbound entity teleport (absolute vehicle position). */
    public int playEntityTeleportClientbound() {
        return playEntityTeleportClientbound;
    }

    /** Clientbound sync-entity-position (1.21.4+ absolute vehicle position). -1 when absent. */
    public int playSyncEntityPositionClientbound() {
        return playSyncEntityPositionClientbound;
    }

    /** Whether serverbound vehicle move carries the trailing on-ground flag. */
    public boolean vehicleMoveHasOnGround() {
        return protocol >= 769;
    }

    /** 1.21.4+ entity teleport carries a velocity triple and float angles. */
    public boolean modernEntityTeleport() {
        return protocol >= 769;
    }

    /** True when riding a boat/minecart can be forwarded to the server instead of faking it. */
    public boolean supportsVehicle() {
        return protocol >= 763 && playVehicleMoveServerbound >= 0 && playSetPassengersClientbound >= 0;
    }

    /** Serverbound client-tick-end (1.21.4+); it keeps the server-side tick timing vanilla. */
    public int playTickEndServerbound() {
        if (protocol >= 774) return 0x0C;
        if (protocol >= 769) return 0x0B;
        return -1;
    }

    /** Serverbound player input flags (1.21.4+); forward = 1, backward = 2. */
    public int playPlayerInputServerbound() {
        if (protocol >= 774) return 0x2A;
        if (protocol >= 769) return 0x29;
        return -1;
    }

    /** Clientbound relative entity move (delta in 1/4096 blocks); vehicles move with this. */
    public int playRelEntityMoveClientbound() {
        return switch (protocol) {
            case 763 -> 0x2B;
            case 764, 765 -> 0x2C;
            case 767 -> 0x2E;
            case 769 -> 0x2F;
            case 774 -> 0x33;
            default -> -1;
        };
    }

    /** Clientbound relative entity move + look; the vehicle's rotation arrives here. */
    public int playEntityMoveLookClientbound() {
        return switch (protocol) {
            case 763 -> 0x2C;
            case 764, 765 -> 0x2D;
            case 767 -> 0x2F;
            case 769 -> 0x30;
            case 774 -> 0x34;
            default -> -1;
        };
    }

    /** True when the captcha pipeline (map + right click) can work on this version. */
    public boolean supportsMapCaptcha() {
        return protocol >= 763 && playMapClientbound >= 0 && playUseItemServerbound >= 0;
    }

    public int chatMessageServerbound() {
        return chatMessageServerbound;
    }

    public int chatCommandServerbound() {
        return chatCommandServerbound;
    }

    /** 1.19 - 1.21.11 chat messages carry a timestamp, salt and acknowledgement bitset. */
    public boolean signedChatFields() {
        return protocol >= 763;
    }

    /** 1.21.9+ appended a checksum byte to the chat message packet. */
    public boolean chatChecksum() {
        return protocol >= 774;
    }

    /** 1.20.5 replaced the NBT item stack with component patches. */
    public boolean modernItemStack() {
        return protocol >= 767;
    }

    /** 1.17+ window ids became varints and Set Slot gained a state id. */
    public boolean varIntWindowId() {
        return protocol >= 767;
    }

    public boolean setSlotHasStateId() {
        return protocol >= 763;
    }

    public boolean heldSlotVarInt() {
        return protocol >= 769;
    }

    // ------------------------------------------------------------ configuration

    public int configClientboundKeepAlive() {
        return legacyConfiguration() ? 0x03 : 0x04;
    }

    public int configServerboundKeepAlive() {
        return legacyConfiguration() ? 0x03 : 0x04;
    }

    public int configClientboundFinish() {
        return legacyConfiguration() ? 0x02 : 0x03;
    }

    public int configServerboundFinish() {
        return legacyConfiguration() ? 0x02 : 0x03;
    }

    public int configServerboundSettings() {
        return 0x00;
    }

    public int configClientboundPing() {
        return legacyConfiguration() ? 0x04 : 0x05;
    }

    public int configServerboundPong() {
        return legacyConfiguration() ? 0x04 : 0x05;
    }

    public int configClientboundAddResourcePack() {
        return legacyConfiguration() ? 0x06 : 0x09;
    }

    public int configServerboundResourcePackResponse() {
        return legacyConfiguration() ? 0x05 : 0x06;
    }

    public int configClientboundDisconnect() {
        return legacyConfiguration() ? 0x01 : 0x02;
    }

    public int configServerboundSelectKnownPacks() {
        return hasConfiguration() && !legacyConfiguration() ? 0x07 : -1;
    }

    public int configClientboundSelectKnownPacks() {
        return hasConfiguration() && !legacyConfiguration() ? 0x0E : -1;
    }

    public int configClientboundCookieRequest() {
        return hasConfiguration() && !legacyConfiguration() ? 0x00 : -1;
    }

    public int configServerboundCookieResponse() {
        return hasConfiguration() && !legacyConfiguration() ? 0x01 : -1;
    }

    public int configClientboundCodeOfConduct() {
        return codeOfConduct() ? 0x13 : -1;
    }

    public int configServerboundAcceptCodeOfConduct() {
        return codeOfConduct() ? 0x09 : -1;
    }

    /** Whether Client Information carries the particle-status field (1.20.5+). */
    public boolean settingsHasParticleStatus() {
        return protocol >= 767;
    }

    // ------------------------------------------------------------ packet ids that never moved

    public static final int LOGIN_CLIENTBOUND_DISCONNECT = 0x00;
    public static final int LOGIN_CLIENTBOUND_ENCRYPTION = 0x01;
    public static final int LOGIN_CLIENTBOUND_SUCCESS = 0x02;
    public static final int LOGIN_CLIENTBOUND_COMPRESSION = 0x03;
    public static final int LOGIN_CLIENTBOUND_PLUGIN_REQUEST = 0x04;
    public static final int LOGIN_CLIENTBOUND_COOKIE_REQUEST = 0x05;

    public static final int LOGIN_SERVERBOUND_START = 0x00;
    public static final int LOGIN_SERVERBOUND_PLUGIN_RESPONSE = 0x02;
    public static final int LOGIN_SERVERBOUND_ACKNOWLEDGED = 0x03;
    public static final int LOGIN_SERVERBOUND_COOKIE_RESPONSE = 0x04;

    public static List<String> labels() {
        return Arrays.stream(values()).map(BotVersion::label).toList();
    }

    public static BotVersion fromLabel(String label) {
        for (BotVersion version : values()) {
            if (version.label.equals(label)) return version;
        }
        return V1_21_11;
    }
}
