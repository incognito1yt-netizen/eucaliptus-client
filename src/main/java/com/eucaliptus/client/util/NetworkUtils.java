package com.eucaliptus.client.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.Packet;

import java.util.ArrayList;
import java.util.List;

public class NetworkUtils {
    private static final List<Packet<?>> silentPackets = new ArrayList<>();

    public static void sendSilentPacket(Packet<?> packet) {
        // The connection mixin removes from the same list under this lock, and a
        // FakeLag correction replay can run from the netty thread, so the add has
        // to be atomic with that remove.
        synchronized (silentPackets) {
            silentPackets.add(packet);
        }
        MinecraftClient.getInstance().getNetworkHandler().sendPacket(packet);
    }

    public static void sendPacket(Packet<?> packet) {
        MinecraftClient.getInstance().getNetworkHandler().sendPacket(packet);
    }

    public static List<Packet<?>> getSilentPackets() {
        return silentPackets;
    }

    public static void clearSilentPackets() {
        silentPackets.clear();
    }
}