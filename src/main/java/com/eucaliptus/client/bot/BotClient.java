package com.eucaliptus.client.bot;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One offline-mode bot: TCP connection, handshake, login, configuration and a play loop that keeps
 * answering keep-alives. Runs on its own virtual thread and owns nothing the game depends on, so a
 * hundred of them cost a few megabytes and no client instances.
 *
 * <p>Only the packets needed to stay on the server are understood. Everything else is ignored,
 * which is also what makes this work across the eight supported protocol versions: the login
 * packet ids never moved, and the configuration and play ids come from {@link BotVersion}.
 */
final class BotClient implements Runnable {
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 90_000;

    private final String name;
    private final String connectHost;
    private final String handshakeHost;
    private final int connectPort;
    private final int handshakePort;
    private final BotVersion version;

    private volatile String status = "laczenie";
    private volatile boolean running = true;
    private volatile BotConnection connection;
    private volatile java.util.function.Consumer<String> eventSink;
    private volatile String heldItem = "";
    private volatile String heldPath = "";
    private volatile int heldCount;
    private volatile int heldSlot = 0;
    private final String[] hotbar = new String[9];
    private final String[] hotbarPath = new String[9];
    private final int[] hotbarCount = new int[9];

    private volatile double x, y, z;
    private volatile float yaw, pitch;
    private volatile boolean hasPosition;

    /** Position/ping logging is throttled so a server teleport every tick cannot spam the log. */
    private volatile long lastPositionLogAt;
    private volatile double lastLoggedX, lastLoggedY, lastLoggedZ;
    private volatile int keepAliveCount;
    private volatile long lastKeepAliveLogAt;

    /** Captcha state: prompt seen, map pixels received, and when. */
    private volatile boolean captchaPending;
    private volatile String captchaPrompt = "";
    private volatile byte[] captchaColors;
    private volatile long captchaSeenAt;

    /** Automatic /register and /login on the first auth prompt from the server. */
    private volatile String authPassword = "";
    private volatile boolean autoAuth;
    private volatile long lastAuthAt;

    /** Play state reached (movement may only be sent from here on, never from login/configuration). */
    private volatile boolean inPlay;
    /** Own entity id from Join Game, needed to spot ourselves in Set Passengers. */
    private volatile int selfEntityId = -1;
    /** Vehicle entity id while riding, or -1. Set by Set Passengers. */
    private volatile int ridingEntity = -1;
    private volatile boolean vehicleHasPos;
    private volatile double vehicleX, vehicleY, vehicleZ;
    private volatile float vehicleYaw, vehiclePitch;
    /** Anti-bot / captcha verification is active: the bot has to look alive (move and look). */
    private volatile boolean verifying;
    private volatile long verifyStartedAt;
    private volatile long lastMoveSendAt;
    private volatile long lastVehicleSendAt;
    private volatile long lastVerifyLogAt;
    private volatile long lastCaptchaTryAt;
    private volatile int captchaTries;
    private volatile int moveTick;
    /** Net offset of the small verification walk, reset by every server teleport. */
    private volatile double walkOffset;
    private volatile int lastInputFlags = -1;
    private volatile boolean dumpPackets;

    void setAuth(String password, boolean enabled) {
        this.authPassword = password == null ? "" : password.trim();
        this.autoAuth = enabled && !this.authPassword.isEmpty();
    }

    void setDump(boolean enabled) {
        this.dumpPackets = enabled;
    }

    boolean dumping() {
        return dumpPackets;
    }

    boolean verifying() {
        return verifying;
    }

    boolean riding() {
        return ridingEntity >= 0;
    }

    boolean captchaPending() {
        return captchaPending;
    }

    String captchaPrompt() {
        return captchaPrompt;
    }

    byte[] captchaColors() {
        return captchaColors;
    }

    long captchaSeenAt() {
        return captchaSeenAt;
    }

    void setEventSink(java.util.function.Consumer<String> sink) {
        this.eventSink = sink;
    }

    String heldItem() {
        return heldItem;
    }

    String heldPath() {
        return heldPath;
    }

    int heldCount() {
        return heldCount;
    }

    double x() {
        return x;
    }

    double y() {
        return y;
    }

    double z() {
        return z;
    }

    float yaw() {
        return yaw;
    }

    float pitch() {
        return pitch;
    }

    boolean hasPosition() {
        return hasPosition;
    }

    private record ItemInfo(String path, String label, int count) {
        static final ItemInfo EMPTY = new ItemInfo("", "", 0);
    }

    private void event(String line) {
        java.util.function.Consumer<String> sink = eventSink;
        if (sink != null) sink.accept(line);
    }

    BotClient(String name, String connectHost, String handshakeHost, int connectPort, int handshakePort,
              BotVersion version) {
        this.name = name;
        this.connectHost = connectHost;
        this.handshakeHost = handshakeHost;
        this.connectPort = connectPort;
        this.handshakePort = handshakePort;
        this.version = version;
    }

    String name() {
        return name;
    }

    String status() {
        return status;
    }

    boolean online() {
        return status.startsWith("online");
    }

    void stop() {
        running = false;
        BotConnection open = connection;
        if (open != null) open.close();
    }

    @Override
    public void run() {
        event("laczenie: " + connectHost + ":" + connectPort + " (" + version.label()
                + ", protocol " + version.protocol() + ")");
        try {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress(connectHost, connectPort), CONNECT_TIMEOUT_MS);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            BotConnection conn = new BotConnection(socket);
            connection = conn;
            if (!running) {
                conn.close();
                return;
            }

            handshake(conn);
            loginStart(conn);
            login(conn);
            if (version.hasConfiguration()) {
                configuration(conn);
            }
            play(conn);

            if (running) status = "rozlaczony";
        } catch (SocketTimeoutException e) {
            if (running) status = "blad: serwer nie odpowiada";
        } catch (IOException e) {
            if (running) status = "blad: " + shortMessage(e);
        } catch (Throwable t) {
            if (running) status = "blad: " + shortMessage(t);
        } finally {
            inPlay = false;
            ridingEntity = -1;
            verifying = false;
            BotConnection open = connection;
            if (open != null) open.close();
            if (!running) status = "zatrzymany";
            event(status);
        }
    }

    // ------------------------------------------------------------ states

    private void handshake(BotConnection conn) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream(300);
        DataOutputStream out = new DataOutputStream(payload);
        BotConnection.writeVarInt(out, version.protocol());
        writeString(out, handshakeHost);
        out.writeShort(handshakePort & 0xFFFF);
        BotConnection.writeVarInt(out, 2); // next state: login
        conn.send(0x00, payload.toByteArray());
    }

    private void loginStart(BotConnection conn) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream(40);
        DataOutputStream out = new DataOutputStream(payload);
        writeString(out, name);
        if (version.loginStartHasUuid()) {
            UUID uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
            if (version.loginStartUuidOptional()) {
                out.writeBoolean(true);
            }
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
        }
        conn.send(BotVersion.LOGIN_SERVERBOUND_START, payload.toByteArray());
    }

    private void login(BotConnection conn) throws IOException {
        while (running) {
            BotConnection.Packet packet = conn.read();
            switch (packet.id()) {
                case BotVersion.LOGIN_CLIENTBOUND_DISCONNECT -> {
                    status = "rozlaczony: " + reasonString(packet.payload());
                    return;
                }
                case BotVersion.LOGIN_CLIENTBOUND_ENCRYPTION -> {
                    status = "blad: serwer online-mode";
                    return;
                }
                case BotVersion.LOGIN_CLIENTBOUND_COMPRESSION -> {
                    DataInputStream in = packet.stream();
                    conn.setCompression(BotConnection.readVarInt(in));
                }
                case BotVersion.LOGIN_CLIENTBOUND_PLUGIN_REQUEST -> {
                    DataInputStream in = packet.stream();
                    int messageId = BotConnection.readVarInt(in);
                    ByteArrayOutputStream response = new ByteArrayOutputStream(8);
                    DataOutputStream out = new DataOutputStream(response);
                    BotConnection.writeVarInt(out, messageId);
                    out.writeBoolean(false);
                    conn.send(BotVersion.LOGIN_SERVERBOUND_PLUGIN_RESPONSE, response.toByteArray());
                }
                case BotVersion.LOGIN_CLIENTBOUND_COOKIE_REQUEST -> {
                    // The key is the only field; a cookie response is the same key with no value.
                    ByteArrayOutputStream response = new ByteArrayOutputStream(packet.payload().length + 1);
                    response.write(packet.payload());
                    response.write(0x00);
                    conn.send(BotVersion.LOGIN_SERVERBOUND_COOKIE_RESPONSE, response.toByteArray());
                }
                case BotVersion.LOGIN_CLIENTBOUND_SUCCESS -> {
                    if (version.loginAcknowledged()) {
                        conn.send(BotVersion.LOGIN_SERVERBOUND_ACKNOWLEDGED);
                    }
                    status = "online";
                    event("online: " + name + " na " + connectHost + ":" + connectPort
                            + " (" + version.label() + ")");
                    return;
                }
                default -> {
                    // Unknown / cosmetic login packet: ignore.
                }
            }
        }
    }

    private void configuration(BotConnection conn) throws IOException {
        sendClientInformation(conn);
        while (running) {
            BotConnection.Packet packet = conn.read();
            int id = packet.id();

            if (id == version.configClientboundDisconnect()) {
                status = "rozlaczony: " + reasonString(packet.payload());
                return;
            }
            if (id == version.configClientboundKeepAlive()) {
                conn.send(version.configServerboundKeepAlive(), packet.payload());
                continue;
            }
            if (id == version.configClientboundPing()) {
                conn.send(version.configServerboundPong(), packet.payload());
                continue;
            }
            if (id == version.configClientboundFinish()) {
                conn.send(version.configServerboundFinish());
                return;
            }
            if (id == version.configClientboundSelectKnownPacks()) {
                conn.send(version.configServerboundSelectKnownPacks(), packet.payload());
                continue;
            }
            if (id == version.configClientboundAddResourcePack()) {
                // First field is the pack UUID; decline instead of downloading it.
                if (packet.payload().length >= 16) {
                    ByteArrayOutputStream response = new ByteArrayOutputStream(20);
                    response.write(packet.payload(), 0, 16);
                    response.write(BotConnection.varInt(1)); // DECLINED
                    conn.send(version.configServerboundResourcePackResponse(), response.toByteArray());
                }
                continue;
            }
            if (id == version.configClientboundCookieRequest()) {
                ByteArrayOutputStream response = new ByteArrayOutputStream(packet.payload().length + 1);
                response.write(packet.payload());
                response.write(0x00);
                conn.send(version.configServerboundCookieResponse(), response.toByteArray());
                continue;
            }
            if (id == version.configClientboundCodeOfConduct()) {
                conn.send(version.configServerboundAcceptCodeOfConduct());
            }
        }
    }

    private void sendClientInformation(BotConnection conn) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream(48);
        DataOutputStream out = new DataOutputStream(payload);
        writeString(out, "en_us");
        out.writeByte(8);            // view distance
        BotConnection.writeVarInt(out, 0); // chat mode: full
        out.writeBoolean(true);      // chat colours
        out.writeByte(0x7F);         // all skin parts
        BotConnection.writeVarInt(out, 1); // main hand: right
        out.writeBoolean(false);     // text filtering
        out.writeBoolean(true);      // allow server listings
        if (version.settingsHasParticleStatus()) {
            BotConnection.writeVarInt(out, 0); // all particles
        }
        conn.send(version.configServerboundSettings(), payload.toByteArray());
    }

    private void play(BotConnection conn) throws IOException {
        inPlay = true;
        while (running) {
            BotConnection.Packet packet = conn.read();
            int id = packet.id();
            if (id == version.playKeepAliveClientbound()) {
                conn.send(version.playKeepAliveServerbound(), packet.payload());
                sendMovement(conn);
                keepAliveCount++;
                long now = System.currentTimeMillis();
                if (now - lastKeepAliveLogAt >= 30_000L) {
                    lastKeepAliveLogAt = now;
                    event("keepalive: " + keepAliveCount + " pakietow, pozycja "
                            + String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f", x, y, z)
                            + (ridingEntity >= 0 ? " (pojazd #" + ridingEntity + ")" : ""));
                }
                continue;
            }
            if (id == version.playPositionClientbound()) {
                handlePosition(conn, packet.payload());
                continue;
            }
            if (id == version.playDisconnectClientbound()) {
                String reason = version.protocol() < 764
                        ? reasonString(packet.payload())
                        : "serwer rozlaczyl";
                status = "rozlaczony: " + reason;
                return;
            }
            if (id == version.playLoginClientbound()) {
                handleJoinGame(packet.stream());
                continue;
            }
            if (id == version.playSetSlotClientbound()) {
                handleSetSlot(packet.stream());
                continue;
            }
            if (id == version.playHeldItemClientbound()) {
                handleHeldItem(packet.stream());
                continue;
            }
            if (version.playSetPassengersClientbound() >= 0 && id == version.playSetPassengersClientbound()) {
                handleSetPassengers(packet.stream());
                continue;
            }
            if (version.playSyncEntityPositionClientbound() >= 0 && id == version.playSyncEntityPositionClientbound()) {
                handleEntityPosition(packet.stream(), true);
                continue;
            }
            if (version.playEntityTeleportClientbound() >= 0 && id == version.playEntityTeleportClientbound()) {
                handleEntityPosition(packet.stream(), false);
                continue;
            }
            if (version.playEntityMoveLookClientbound() >= 0 && id == version.playEntityMoveLookClientbound()) {
                handleRelEntityMove(packet.stream(), true);
                continue;
            }
            if (version.playRelEntityMoveClientbound() >= 0 && id == version.playRelEntityMoveClientbound()) {
                handleRelEntityMove(packet.stream(), false);
                continue;
            }
            if (version.playMapClientbound() >= 0 && id == version.playMapClientbound()) {
                handleMap(packet.stream());
                continue;
            }
            if (version.legacyChatClientbound() >= 0 && id == version.legacyChatClientbound()) {
                chat(BotChat.fromJson(BotChat.readString(packet.stream())), "legacy");
                continue;
            }
            if (version.systemChatClientbound() >= 0 && id == version.systemChatClientbound()) {
                chat(BotChat.systemChat(packet.payload(), version.protocol()), "system");
                continue;
            }
            if (version.playerChatClientbound() >= 0 && id == version.playerChatClientbound()) {
                chat(BotChat.playerChat(packet.payload(), version.protocol()), "player");
                continue;
            }
            if (version.profilelessChatClientbound() >= 0 && id == version.profilelessChatClientbound()) {
                chat(BotChat.profilelessChat(packet.payload(), version.protocol()), "profileless");
                continue;
            }
            if (version.playTitleClientbound() >= 0 && id == version.playTitleClientbound()) {
                handleTextPacket(packet.stream(), "tytul");
                continue;
            }
            if (version.playSubtitleClientbound() >= 0 && id == version.playSubtitleClientbound()) {
                handleTextPacket(packet.stream(), "podtytul");
                continue;
            }
            if (version.playActionBarClientbound() >= 0 && id == version.playActionBarClientbound()) {
                handleTextPacket(packet.stream(), "actionbar");
                continue;
            }
            if (version.playBossBarClientbound() >= 0 && id == version.playBossBarClientbound()) {
                handleBossBar(packet.stream());
                continue;
            }
            // Every other play packet is cosmetic for a bot: staying connected only needs
            // keep-alives and teleport confirmations. In dump mode the id is logged once so an
            // unknown plugin packet can be identified from the log.
            if (dumpPackets) dumpPacket(id, packet.payload().length);
        }
    }

    private final java.util.Set<Integer> dumpedIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Map<Integer, Integer> packetCounts = new java.util.concurrent.ConcurrentHashMap<>();

    private void dumpPacket(int id, int length) {
        int count = packetCounts.merge(id, 1, Integer::sum);
        if (count == 1 || count % 200 == 0) {
            event(String.format(java.util.Locale.ROOT,
                    "pakiet 0x%02X: %d B (widziany %d raz/y)", id, length, count));
        }
    }

    /** Sends one readable chat line to the log sink, trimmed so a wall of text cannot flood it. */
    private void chat(String raw, String source) {
        handleServerText("czat/" + source, raw);
    }

    private void handleTextPacket(DataInputStream in, String source) {
        try {
            handleServerText(source, BotChat.readComponent(in, version.protocol()));
        } catch (Throwable ignored) {
        }
    }

    private void handleBossBar(DataInputStream in) {
        try {
            skip(in, 16); // entity uuid
            int action = BotConnection.readVarInt(in);
            if (action == 0 || action == 3) {
                String title = BotChat.readComponent(in, version.protocol());
                if (action == 0) {
                    in.readFloat();                       // health
                    BotConnection.readVarInt(in);         // colour
                    BotConnection.readVarInt(in);         // dividers
                    in.readUnsignedByte();                // flags
                }
                handleServerText("bossbar", title);
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleServerText(String source, String raw) {
        if (raw == null) return;
        String text = raw.replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) return;
        if (text.length() > 220) text = text.substring(0, 220) + "...";
        boolean fromChat = source.startsWith("czat/");
        if (looksLikeCaptcha(text, fromChat)) {
            onCaptchaPrompt(text);
        } else if (!fromChat && looksLikeVerification(text)) {
            onVerificationPrompt(text);
        } else {
            maybeAutoAuth(text);
        }
        event(source + ": " + text);
    }

    /**
     * A bot that joins and never moves is the first thing server anti-bot plugins reject, which is
     * exactly the "ANTIBOT - WERYFIKACJA" action bar seen on CraftCube. This flips the bot into a
     * short scripted "look alive" mode (see {@link #tick()}).
     */
    private void onVerificationPrompt(String text) {
        long now = System.currentTimeMillis();
        if (!verifying) {
            verifying = true;
            verifyStartedAt = now;
            moveTick = 0;
            captchaTries = 0;
            lastVerifyLogAt = now;
            event("weryfikacja: " + text + " - symuluje ruch i rozgladanie");
            requestCaptchaMap();
        } else if (now - lastVerifyLogAt >= 10_000L) {
            lastVerifyLogAt = now;
            event("weryfikacja: nadal trwa");
        }
    }

    /** Sends /register or /login on the first auth prompt, at most once every 10 s. */
    private void maybeAutoAuth(String text) {
        if (!autoAuth) return;
        long now = System.currentTimeMillis();
        if (now - lastAuthAt < 10_000L) return;
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        boolean register = lower.contains("register") || lower.contains("zarejestruj")
                || lower.contains("rejestracja") || lower.contains("/reg");
        boolean login = lower.contains("login") || lower.contains("zaloguj")
                || lower.contains("logowanie") || lower.contains("/l ");
        if (register && !login) {
            lastAuthAt = now;
            event("auth: /register");
            sendChat("/register " + authPassword + " " + authPassword);
        } else if (login) {
            lastAuthAt = now;
            event("auth: /login");
            sendChat("/login " + authPassword);
        }
    }

    private static void skip(DataInputStream in, int bytes) throws IOException {
        byte[] scratch = new byte[bytes];
        in.readFully(scratch);
    }

    /**
     * Captcha is matched on the word itself from any source. Anti-bot wording
     * ("ANTIBOT - WERYFIKACJA", "przepisz kod", ...) only counts outside normal chat, so a player
     * typing the word cannot make a bot walk. Plain verification messages stay separate from a real
     * map captcha, so the UI does not claim a captcha that was never shown.
     */
    static boolean looksLikeCaptcha(String text, boolean fromChat) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("captcha")) return true;
        if (fromChat) return false;
        return lower.contains("przepisz kod") || lower.contains("kod z obraz")
                || lower.contains("wpisz kod") || lower.contains("type the word")
                || lower.contains("word you see");
    }

    static boolean looksLikeVerification(String text) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("antibot") || lower.contains("antybot")
                || lower.contains("weryfikacj") || lower.contains("verification")
                || lower.contains("verify");
    }

    /** Join Game: the bot's own entity id, used to spot itself in Set Passengers. */
    private void handleJoinGame(DataInputStream in) {
        try {
            selfEntityId = in.readInt();
        } catch (Throwable ignored) {
        }
    }

    /** Set Passengers: learn which vehicle (if any) the bot is riding. */
    private void handleSetPassengers(DataInputStream in) {
        try {
            int vehicle = BotConnection.readVarInt(in);
            int count = BotConnection.readVarInt(in);
            boolean carriesUs = false;
            for (int i = 0; i < count; i++) {
                int passenger = BotConnection.readVarInt(in);
                if (passenger == selfEntityId && selfEntityId >= 0) carriesUs = true;
            }
            if (carriesUs) {
                if (vehicle != ridingEntity) {
                    ridingEntity = vehicle;
                    vehicleHasPos = hasPosition;
                    if (hasPosition) {
                        vehicleX = x;
                        vehicleY = y;
                        vehicleZ = z;
                        vehicleYaw = yaw;
                        vehiclePitch = pitch;
                    }
                    verifying = false;
                    event("wsiadlem: pojazd #" + vehicle);
                }
            } else if (vehicle == ridingEntity) {
                ridingEntity = -1;
                event("wysiadlem z pojazdu #" + vehicle);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Absolute position of an entity. Only the ridden vehicle is tracked; its pose then drives
     * {@link #sendVehicleMove} and the detached Bot View camera, so a boat ride or a cart drop is
     * at least mirrored frame for frame instead of the camera hanging at the boarding point.
     */
    private void handleEntityPosition(DataInputStream in, boolean sync) {
        try {
            int entity = BotConnection.readVarInt(in);
            double ex = in.readDouble();
            double ey = in.readDouble();
            double ez = in.readDouble();
            float eyaw;
            float epitch;
            if (version.modernEntityTeleport()) {
                in.readDouble(); // dx
                in.readDouble(); // dy
                in.readDouble(); // dz
                eyaw = in.readFloat();
                epitch = in.readFloat();
                if (!sync) in.readInt(); // relative flags
                in.readBoolean();        // onGround
            } else {
                eyaw = in.readByte() * (360f / 256f);
                epitch = in.readByte() * (360f / 256f);
                in.readBoolean();        // onGround
            }
            if (entity == ridingEntity && entity >= 0) {
                vehicleX = ex;
                vehicleY = ey;
                vehicleZ = ez;
                vehicleYaw = eyaw;
                vehiclePitch = epitch;
                vehicleHasPos = true;
                x = ex;
                y = ey;
                z = ez;
                yaw = eyaw;
                pitch = epitch;
                hasPosition = true;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Relative entity move (optionally with look). Minecarts and boats stream their motion this
     * way instead of teleporting, so parsing it is what makes the bot (and the Bot View camera)
     * actually follow a moving vehicle.
     */
    private void handleRelEntityMove(DataInputStream in, boolean look) {
        try {
            int entity = BotConnection.readVarInt(in);
            if (entity < 0 || entity != ridingEntity) return;
            int dx = in.readShort();
            int dy = in.readShort();
            int dz = in.readShort();
            vehicleX += dx / 4096.0;
            vehicleY += dy / 4096.0;
            vehicleZ += dz / 4096.0;
            if (look) {
                vehicleYaw = in.readByte() * (360f / 256f);
                vehiclePitch = in.readByte() * (360f / 256f);
            }
            vehicleHasPos = true;
            x = vehicleX;
            y = vehicleY;
            z = vehicleZ;
            yaw = vehicleYaw;
            pitch = vehiclePitch;
            hasPosition = true;
        } catch (Throwable ignored) {
        }
    }

    /**
     * Player inventory hotbar slot 36-44. Only the item id and count are read; for 1.20.5+ the rest
     * of the packet is component data the tab does not need, and the frame is discarded afterwards.
     */
    private void handleSetSlot(DataInputStream in) throws IOException {
        int windowId = version.varIntWindowId() ? BotConnection.readVarInt(in) : in.readByte();
        if (version.setSlotHasStateId()) BotConnection.readVarInt(in);
        int slot = in.readShort();
        ItemInfo item = readItem(in);
        if (windowId != 0 || slot < 36 || slot > 44) return;
        int index = slot - 36;
        String previous = hotbarPath[index];
        hotbar[index] = display(item);
        hotbarPath[index] = item.path();
        hotbarCount[index] = item.count();
        if (index == heldSlot) setHeld(item);
        if (item.path().contains("filled_map") && !item.path().equals(previous)) {
            event("mapa: slot " + index + " (" + item.label() + ")");
        }
    }

    private void handleHeldItem(DataInputStream in) throws IOException {
        int slot = version.heldSlotVarInt() ? BotConnection.readVarInt(in) : in.readByte();
        if (slot < 0 || slot > 8) return;
        heldSlot = slot;
        if (hotbarPath[slot] == null || hotbarPath[slot].isEmpty()) {
            setHeld(ItemInfo.EMPTY);
        } else {
            setHeld(new ItemInfo(hotbarPath[slot], hotbar[slot], hotbarCount[slot]));
        }
    }

    /**
     * Captcha map packet. Only 1.20+ is parsed: the modern layout has the
     * itemDamage/scale/locked/icons header and a length-prefixed run-length
     * color buffer, which is exactly what the captcha plugins send.
     */
    private void handleMap(DataInputStream in) {
        if (version.protocol() < 763) return;
        try {
            BotConnection.readVarInt(in);   // map id (item damage)
            in.readByte();                  // scale
            in.readBoolean();               // locked
            if (in.readBoolean()) {         // icons present
                int icons = BotConnection.readVarInt(in);
                for (int i = 0; i < icons; i++) {
                    BotConnection.readVarInt(in); // type
                    in.readByte();                // x
                    in.readByte();                // z
                    in.readByte();                // direction
                    if (in.readBoolean()) return; // display name NBT: skip the packet
                }
            }
            int columns = in.readUnsignedByte();
            if (columns == 0) return;
            int rows = in.readUnsignedByte();
            int originX = in.readUnsignedByte();
            int originY = in.readUnsignedByte();
            int length = BotConnection.readVarInt(in);
            byte[] data = new byte[length];
            in.readFully(data);

            byte[] canvas = new byte[128 * 128];
            int index = 0;
            for (int i = 0; i < data.length && index < columns * rows; ) {
                int color = data[i++] & 0xFF;
                int run = 1;
                if (color == 0x7F && i < data.length) {
                    run = data[i++] & 0xFF;
                    if (run == 0) run = 128;
                }
                for (int k = 0; k < run && index < columns * rows; k++, index++) {
                    int px = originX + (index % columns);
                    int py = originY + (index / columns);
                    if (px >= 0 && px < 128 && py >= 0 && py < 128) {
                        canvas[py * 128 + px] = (byte) color;
                    }
                }
            }
            captchaColors = canvas;
            if (captchaPending) {
                trySolveCaptcha(captchaColors);
            } else if (verifying) {
                captchaPending = true;
                if (captchaPrompt.isEmpty()) captchaPrompt = "antibot: mapa";
                trySolveCaptcha(captchaColors);
            }
        } catch (Throwable ignored) {
            // A cosmetic map packet with an unexpected extension is not fatal.
        }
    }

    private void onCaptchaPrompt(String prompt) {
        boolean first = !captchaPending;
        captchaPending = true;
        captchaPrompt = prompt;
        captchaSeenAt = System.currentTimeMillis();
        if (first) event("captcha: " + prompt);
        if (!verifying) {
            verifying = true;
            verifyStartedAt = System.currentTimeMillis();
            moveTick = 0;
        }
        requestCaptchaMap();
    }

    /** Switches to a filled map in the hotbar (if any) and right-clicks it. Safe to retry. */
    private void requestCaptchaMap() {
        BotConnection conn = connection;
        if (conn == null || !version.supportsMapCaptcha()) return;
        try {
            int mapSlot = -1;
            for (int i = 0; i < 9; i++) {
                String path = hotbarPath[i];
                if (path == null) continue;
                if (path.contains("filled_map") || path.endsWith("_map") || path.equals("minecraft:map")) {
                    mapSlot = i;
                    break;
                }
            }
            if (mapSlot >= 0 && mapSlot != heldSlot && version.playHeldItemSlotServerbound() >= 0) {
                ByteArrayOutputStream payload = new ByteArrayOutputStream(2);
                new DataOutputStream(payload).writeShort(mapSlot);
                conn.send(version.playHeldItemSlotServerbound(), payload.toByteArray());
                heldSlot = mapSlot;
            }
            sendUseItem(conn);
        } catch (IOException ignored) {
        }
    }

    private void sendUseItem(BotConnection conn) throws IOException {
        if (version.playUseItemServerbound() < 0) return;
        ByteArrayOutputStream payload = new ByteArrayOutputStream(16);
        DataOutputStream out = new DataOutputStream(payload);
        BotConnection.writeVarInt(out, 0); // hand: main
        if (version.protocol() >= 759) BotConnection.writeVarInt(out, 0); // sequence
        if (version.protocol() >= 767) {
            out.writeFloat(yaw);
            out.writeFloat(pitch);
        }
        conn.send(version.playUseItemServerbound(), payload.toByteArray());
    }

    /** Called from BotManager when the operator types the captcha answer. */
    boolean solveCaptcha(String answer) {
        if (answer == null || answer.isBlank()) return false;
        if (!sendChat(answer.trim())) return false;
        CaptchaOcr.learn(answer.trim(), captchaColors);
        captchaPending = false;
        captchaColors = null;
        return true;
    }

    private void trySolveCaptcha(byte[] colors) {
        String answer = CaptchaOcr.solve(colors);
        if (answer == null || answer.isEmpty()) {
            event("captcha: nie znam jeszcze tego fontu - obraz zapisany w config/eucaliptus/captcha/samples");
            return;
        }
        event("captcha: rozwiazano jako " + answer);
        if (sendChat(answer)) {
            captchaPending = false;
            captchaColors = null;
        }
    }

    private ItemInfo readItem(DataInputStream in) throws IOException {
        int count;
        int id;
        if (version.modernItemStack()) {
            count = BotConnection.readVarInt(in);
            if (count <= 0) return ItemInfo.EMPTY;
            id = BotConnection.readVarInt(in);
        } else if (version.protocol() >= 754) {
            if (!in.readBoolean()) return ItemInfo.EMPTY;
            id = BotConnection.readVarInt(in);
            count = in.readByte();
        } else {
            id = in.readShort() & 0xFFFF;
            count = in.readByte();
            in.readShort(); // damage / metadata
        }
        if (id <= 0 || count <= 0) return ItemInfo.EMPTY;
        BotItems.Entry entry = BotItems.entry(version.protocol(), id);
        return new ItemInfo(entry.path(), entry.label(), count);
    }

    private static String display(ItemInfo item) {
        if (item == null || item.count() <= 0 || item.label().isEmpty()) return "";
        return item.count() > 1 ? item.label() + " x" + item.count() : item.label();
    }

    private void setHeld(ItemInfo item) {
        String text = display(item);
        String path = item == null ? "" : item.path();
        int count = item == null ? 0 : item.count();
        if (text.equals(heldItem) && path.equals(heldPath) && count == heldCount) return;
        heldItem = text;
        heldPath = path;
        heldCount = count;
        event("trzyma: " + (text.isEmpty() ? "pusto" : text));
    }

    /** Sends a chat line as this bot. Commands start with "/" and use the command packet. */
    boolean sendChat(String raw) {
        BotConnection conn = connection;
        if (conn == null || !online()) return false;
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) return false;
        if (text.length() > 256) text = text.substring(0, 256);
        try {
            boolean command = text.startsWith("/") && version.chatCommandServerbound() >= 0;
            ByteArrayOutputStream payload = new ByteArrayOutputStream(128);
            DataOutputStream out = new DataOutputStream(payload);
            if (command) {
                writeString(out, text.substring(1));
                if (version.protocol() < 767) {
                    out.writeLong(System.currentTimeMillis());
                    out.writeLong(ThreadLocalRandom.current().nextLong());
                    BotConnection.writeVarInt(out, 0); // argument signatures
                    BotConnection.writeVarInt(out, 0); // message count
                    out.write(new byte[3]);            // acknowledged bitset
                }
                conn.send(version.chatCommandServerbound(), payload.toByteArray());
            } else {
                writeString(out, text);
                if (version.signedChatFields()) {
                    out.writeLong(System.currentTimeMillis());
                    out.writeLong(ThreadLocalRandom.current().nextLong());
                    out.writeBoolean(false);           // no signature
                    BotConnection.writeVarInt(out, 0); // offset
                    out.write(new byte[3]);            // acknowledged bitset
                    if (version.chatChecksum()) out.writeByte(0);
                }
                conn.send(version.chatMessageServerbound(), payload.toByteArray());
            }
            event("wyslano: " + text);
            return true;
        } catch (IOException e) {
            status = "blad: " + shortMessage(e);
            return false;
        }
    }

    private void handlePosition(BotConnection conn, byte[] payload) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(payload));
        int teleportId = -1;
        double oldX = x, oldY = y, oldZ = z;
        if (version.modernPositionPacket()) {
            teleportId = BotConnection.readVarInt(in);
            x = in.readDouble();
            y = in.readDouble();
            z = in.readDouble();
            in.readDouble(); // dx
            in.readDouble(); // dy
            in.readDouble(); // dz
            yaw = in.readFloat();
            pitch = in.readFloat();
            in.readInt();    // relative flags (u32 since 1.21.4)
        } else {
            x = in.readDouble();
            y = in.readDouble();
            z = in.readDouble();
            yaw = in.readFloat();
            pitch = in.readFloat();
            // Relative-position flags are one byte through 1.21.3 (u32 only from 1.21.4).
            in.readByte();
            if (version.hasTeleportConfirm()) teleportId = BotConnection.readVarInt(in);
        }
        hasPosition = true;
        double jump = Math.sqrt((x - oldX) * (x - oldX) + (y - oldY) * (y - oldY)
                + (z - oldZ) * (z - oldZ));
        if (jump > 8.0) {
            // A real teleport (spawn, portal, verification -> world) resets our local walk.
            walkOffset = 0;
            lastInputFlags = -1;
            if (verifying) {
                verifying = false;
                event("weryfikacja: zakonczona (teleport)");
            }
        }
        logPosition("sync");

        if (teleportId >= 0) {
            conn.send(0x00, BotConnection.varInt(teleportId));
        }
        sendMovement(conn);
    }

    private void logPosition(String source) {
        long now = System.currentTimeMillis();
        double dx = x - lastLoggedX;
        double dy = y - lastLoggedY;
        double dz = z - lastLoggedZ;
        boolean moved = dx * dx + dy * dy + dz * dz >= 4.0;
        if (!moved && now - lastPositionLogAt < 5_000L) return;
        lastPositionLogAt = now;
        lastLoggedX = x;
        lastLoggedY = y;
        lastLoggedZ = z;
        event(String.format(java.util.Locale.ROOT,
                "pozycja(%s): %.2f %.2f %.2f yaw=%.1f pitch=%.1f",
                source, x, y, z, yaw, pitch));
    }

    // ------------------------------------------------------------ movement / vehicles

    /**
     * Periodic 20 Hz movement tick driven by {@link BotManager}. A bot that never sends a movement
     * packet is the first thing Polish anti-bot plugins reject, so an idle bot sends one position
     * per second and a bot under verification walks a small controlled patrol (max ~1.5 blocks)
     * and sweeps its look, which is enough "human" motion for a movement check while still staying
     * on the verification platform.
     */
    void tick() {
        if (!inPlay || !hasPosition) return;
        BotConnection conn = connection;
        if (conn == null || conn.isClosed()) return;
        long now = System.currentTimeMillis();
        if (verifying && now - verifyStartedAt >= 60_000L) {
            verifying = false;
            event("weryfikacja: 60 s bez potwierdzenia - koncze symulacje ruchu");
        }
        try {
            if (ridingEntity >= 0) {
                if (vehicleHasPos && now - lastVehicleSendAt >= 50L) {
                    lastVehicleSendAt = now;
                    sendVehicleMove(conn);
                }
            } else {
                boolean active = verifying && now - verifyStartedAt < 60_000L;
                if (active) {
                    moveTick++;
                    double dirX = -Math.sin(Math.toRadians(yaw));
                    double dirZ = Math.cos(Math.toRadians(yaw));
                    boolean forward = moveTick % 60 < 30;
                    double step = forward ? 0.06 : -0.06;
                    walkOffset = Math.max(-1.5, Math.min(1.5, walkOffset + step));
                    sendPlayerInput(conn, forward ? 0x01 : 0x02);
                    float lookYaw = yaw + (float) (Math.sin(moveTick * 0.05) * 15.0);
                    float lookPitch = Math.max(-30f, Math.min(30f,
                            10f + (float) (Math.sin(moveTick * 0.08) * 8.0)));
                    sendPositionLook(conn, x + dirX * walkOffset, y, z + dirZ * walkOffset,
                            lookYaw, lookPitch);
                    lastMoveSendAt = now;
                    if (now - lastCaptchaTryAt >= 3_000L && captchaTries < 12) {
                        lastCaptchaTryAt = now;
                        captchaTries++;
                        requestCaptchaMap();
                    }
                } else if (now - lastMoveSendAt >= 1_000L) {
                    lastMoveSendAt = now;
                    sendPlayerInput(conn, 0);
                    sendPositionLook(conn);
                }
            }
            int tickEnd = version.playTickEndServerbound();
            if (tickEnd >= 0) conn.send(tickEnd);
        } catch (IOException e) {
            // The reader thread reports the real disconnect reason; a failed tick is not fatal.
        }
    }

    /** Vanilla-style input flags so a verification walk has a matching forward/back input. */
    private void sendPlayerInput(BotConnection conn, int flags) throws IOException {
        int packetId = version.playPlayerInputServerbound();
        if (packetId < 0) return;
        if (flags == lastInputFlags) return;
        lastInputFlags = flags;
        conn.send(packetId, new byte[]{(byte) flags});
    }

    private void sendMovement(BotConnection conn) throws IOException {
        if (!hasPosition) return;
        if (ridingEntity >= 0) {
            sendVehicleMove(conn);
        } else {
            sendPosition(conn);
        }
    }

    private void sendPosition(BotConnection conn) throws IOException {
        if (!hasPosition) return;
        sendPosition(conn, x, y, z);
    }

    private void sendPosition(BotConnection conn, double px, double py, double pz) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream(32);
        DataOutputStream out = new DataOutputStream(payload);
        out.writeDouble(px);
        out.writeDouble(py);
        out.writeDouble(pz);
        writeMovementFlags(out);
        conn.send(version.playPositionServerbound(), payload.toByteArray());
    }

    private void sendPositionLook(BotConnection conn) throws IOException {
        sendPositionLook(conn, x, y, z, yaw, pitch);
    }

    private void sendPositionLook(BotConnection conn, double px, double py, double pz,
                                  float pyaw, float ppitch) throws IOException {
        int packetId = version.playPositionLookServerbound();
        if (packetId < 0) {
            sendPosition(conn, px, py, pz);
            return;
        }
        ByteArrayOutputStream payload = new ByteArrayOutputStream(40);
        DataOutputStream out = new DataOutputStream(payload);
        out.writeDouble(px);
        out.writeDouble(py);
        out.writeDouble(pz);
        out.writeFloat(pyaw);
        out.writeFloat(ppitch);
        writeMovementFlags(out);
        conn.send(packetId, payload.toByteArray());
    }

    private void writeMovementFlags(DataOutputStream out) throws IOException {
        if (version.movementFlagsByte()) {
            out.writeByte(0x01); // onGround
        } else {
            out.writeBoolean(true);
        }
    }

    /** Forwards the ridden vehicle's synced pose; the server moves the boat/cart from this. */
    private void sendVehicleMove(BotConnection conn) throws IOException {
        int packetId = version.playVehicleMoveServerbound();
        if (packetId < 0 || !vehicleHasPos) return;
        x = vehicleX;
        y = vehicleY;
        z = vehicleZ;
        yaw = vehicleYaw;
        pitch = vehiclePitch;
        ByteArrayOutputStream payload = new ByteArrayOutputStream(40);
        DataOutputStream out = new DataOutputStream(payload);
        out.writeDouble(vehicleX);
        out.writeDouble(vehicleY);
        out.writeDouble(vehicleZ);
        out.writeFloat(vehicleYaw);
        out.writeFloat(vehiclePitch);
        if (version.vehicleMoveHasOnGround()) out.writeBoolean(true);
        conn.send(packetId, payload.toByteArray());
    }

    // ------------------------------------------------------------ helpers

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        BotConnection.writeVarInt(out, bytes.length);
        out.write(bytes);
    }

    private static String reasonString(byte[] payload) {
        try {
            DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(payload));
            int length = BotConnection.readVarInt(in);
            if (length < 0 || length > in.available()) return "rozlaczony";
            byte[] bytes = new byte[length];
            in.readFully(bytes);
            String text = new String(bytes, StandardCharsets.UTF_8);
            String flat = plainChat(text);
            if (!flat.isBlank()) text = flat;
            text = text.replaceAll("\\s+", " ").trim();
            return text.length() > 110 ? text.substring(0, 110) + "..." : text;
        } catch (Throwable ignored) {
            return "rozlaczony";
        }
    }

    /**
     * Pulls the visible runs out of a vanilla chat JSON so the GUI shows "Wejdź z nicku ..."
     * instead of a wall of colour objects. Falls back to the raw string when there is no text key.
     */
    private static String plainChat(String json) {
        if (!json.startsWith("{")) return json;
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .matcher(json);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String part = matcher.group(1)
                    .replace("\\n", " ")
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\");
            out.append(part);
        }
        return out.toString();
    }

    private static String shortMessage(Throwable t) {
        if (t instanceof java.io.EOFException) {
            return "serwer zamknal polaczenie (zla wersja lub anty-bot)";
        }
        if (t instanceof java.net.UnknownHostException) {
            return "nieznany adres serwera";
        }
        if (t instanceof java.net.ConnectException) {
            return "serwer odrzucil polaczenie";
        }
        if (t instanceof java.net.SocketException) {
            String lower = t.getMessage() == null ? "" : t.getMessage().toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("reset")) return "serwer przerwal polaczenie";
            if (lower.contains("closed")) return "polaczenie zamkniete";
        }
        String message = t.getMessage();
        if (message == null || message.isBlank()) return t.getClass().getSimpleName();
        return message.length() > 60 ? message.substring(0, 60) : message;
    }
}
