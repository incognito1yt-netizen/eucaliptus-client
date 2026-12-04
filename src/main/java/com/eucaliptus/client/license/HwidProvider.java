package com.eucaliptus.client.license;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Stable machine fingerprint.
 *
 * <p>Hashes the platform machine id (Windows MachineGuid, Linux machine-id,
 * macOS IOPlatformUUID) with the OS name. The physical MAC set is used only when
 * no machine id can be read. The previous formula always mixed in "the first
 * physical MAC", which changed when a VPN adapter (Cloudflare WARP, WireGuard,
 * ...) was up at startup, so the same PC produced different HWIDs on different
 * launches and the worker rejected the license as {@code hwid_mismatch}.
 *
 * <p>It is deliberately not a hardware-serial number: those are readable by any
 * process and change when a component is swapped. The machine id survives
 * network/VPN changes and differs between machines; the cryptographic binding is
 * the per-install device key ({@link DeviceKey}), not this hash.
 */
public final class HwidProvider {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");
    /**
     * v2: the machine id alone is hashed. v1 also mixed in "the first physical
     * MAC", which changed when a VPN (Cloudflare WARP, WireGuard, ...) came up or
     * went down, so the same PC produced different HWIDs on different launches.
     * The MAC is only a fallback when no machine id can be read.
     */
    private static final String SALT = "eucaliptus-client-v2";

    private static volatile String cached;

    public static String get() {
        String local = cached;
        if (local == null) {
            synchronized (HwidProvider.class) {
                if (cached == null) cached = compute();
                local = cached;
            }
        }
        return local;
    }

    private static String compute() {
        String machineId = readMachineId();
        String os = System.getProperty("os.name", "?");
        String raw = SALT + "|" + machineId + "|" + os;
        if (machineId.isBlank() || "unknown".equalsIgnoreCase(machineId)) {
            // Some locked-down installs do not expose MachineGuid/machine-id. Fall
            // back to the set of physical MACs (sorted, independent of link state).
            raw += "|" + readMacSet();
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            return sb.toString().toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            // SHA-256 is guaranteed present; this branch is unreachable in practice.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    // ---------------------------------------------------------------- machine id

    private static String readMachineId() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) return windowsMachineGuid();
            if (os.contains("linux")) return readFirstLine(Path.of("/etc/machine-id"));
            if (os.contains("mac") || os.contains("darwin")) return macPlatformUuid();
        } catch (Throwable t) {
            LOG.debug("machine id lookup failed: {}", t.toString());
        }
        return "unknown";
    }

    private static String windowsMachineGuid() throws Exception {
        String[] candidates = {
                "HKLM\\SOFTWARE\\Microsoft\\Cryptography",
                "HKLM\\SOFTWARE\\WOW6432Node\\Microsoft\\Cryptography",
        };
        for (String key : candidates) {
            Process process = new ProcessBuilder("reg", "query", key, "/v", "MachineGuid")
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            process.waitFor();
            String value = parseRegValue(output, "MachineGuid");
            if (value != null) return value;
        }
        return "unknown";
    }

    private static String macPlatformUuid() throws Exception {
        Process process = new ProcessBuilder("ioreg", "-rd1", "-c", "IOPlatformExpertDevice")
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        int index = output.indexOf("IOPlatformUUID");
        if (index < 0) return "unknown";
        int quote = output.indexOf('"', index);
        int end = quote < 0 ? -1 : output.indexOf('"', quote + 1);
        return end < 0 ? "unknown" : output.substring(quote + 1, end).trim();
    }

    private static String parseRegValue(String output, String valueName) {
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.toLowerCase(Locale.ROOT).startsWith(valueName.toLowerCase(Locale.ROOT))) continue;
            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 3) return parts[parts.length - 1].trim();
        }
        return null;
    }

    private static String readFirstLine(Path path) {
        try {
            if (!Files.isReadable(path)) return "unknown";
            String line = Files.readString(path, StandardCharsets.UTF_8).trim();
            return line.isEmpty() ? "unknown" : line;
        } catch (Exception e) {
            return "unknown";
        }
    }

    // ---------------------------------------------------------------- MAC address

    /**
     * Fallback only: every physical MAC, sorted and independent of link state.
     * Using the *set* means a VPN adapter appearing/disappearing or a NIC being
     * up/down cannot change the fingerprint (virtual adapters are filtered).
     */
    private static String readMacSet() {
        TreeSet<String> macs = new TreeSet<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nic = interfaces.nextElement();
                if (nic.isLoopback() || nic.isVirtual()) continue;
                byte[] hardware = nic.getHardwareAddress();
                if (hardware == null || hardware.length != 6) continue;

                String name = (nic.getName() + " " + nic.getDisplayName()).toLowerCase(Locale.ROOT);
                if (name.contains("virtual") || name.contains("vethernet") || name.contains("hyper-v")
                        || name.contains("vmware") || name.contains("virtualbox") || name.contains("tunnel")
                        || name.contains("tap") || name.contains("tun") || name.contains("wg")
                        || name.contains("warp") || name.contains("cloudflare") || name.contains("tailscale")
                        || name.contains("zerotier") || name.contains("nord") || name.contains("proton")
                        || name.contains("openvpn") || name.contains("vpn") || name.contains("ppp")
                        || name.contains("docker") || name.contains("veth") || name.contains("bridge")
                        || name.contains("wsl") || name.contains("bluetooth") || name.contains("loopback")) {
                    continue;
                }

                boolean zero = true;
                StringBuilder sb = new StringBuilder();
                for (byte b : hardware) {
                    if (b != 0) zero = false;
                    sb.append(String.format(Locale.ROOT, "%02x", b));
                }
                if (!zero) macs.add(sb.toString());
            }
        } catch (Throwable t) {
            LOG.debug("MAC lookup failed: {}", t.toString());
        }
        return macs.isEmpty() ? "unknown" : String.join(",", macs);
    }

    /** Exposed so the license screen can show which machine is being bound. */
    public static String describe() {
        return get().substring(0, 12) + "...";
    }

    /** Used only by the diagnostics command. */
    public static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }

    private HwidProvider() {}
}
