package com.eucaliptus.client.bot;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the two text encodings Minecraft uses for chat into one readable line.
 *
 * <p>Up to 1.20.1 a chat packet carries a JSON component; from 1.20.2 it carries network NBT.
 * Both can nest {@code text}/{@code extra} pieces, so the visible runs are collected in order and
 * concatenated. When a component has no {@code text} key at all (rare plugin messages) every
 * non-identifier string in the NBT is used as a fallback.
 */
final class BotChat {
    private static final Pattern JSON_TEXT = Pattern.compile("\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private BotChat() {
    }

    static String readString(DataInputStream in) throws IOException {
        int length = BotConnection.readVarInt(in);
        if (length < 0 || length > 32767) throw new IOException("bad string length");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Reads one component in the encoding of the given protocol. */
    static String readComponent(DataInputStream in, int protocol) throws IOException {
        if (protocol < 764) return fromJson(readString(in));
        return readNbt(in);
    }

    /** 1.20.2+ system chat: component plus an action-bar flag. */
    static String systemChat(byte[] payload, int protocol) {
        try {
            DataInputStream in = stream(payload);
            String content = readComponent(in, protocol);
            boolean actionBar = in.readBoolean();
            return actionBar ? "" : content;
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** 1.19.1+ profileless chat, used by plugins for plain server messages. */
    static String profilelessChat(byte[] payload, int protocol) {
        try {
            DataInputStream in = stream(payload);
            String message = readComponent(in, protocol);
            BotConnection.readVarInt(in); // chat type holder
            String name = readComponent(in, protocol);
            String target = in.readBoolean() ? readComponent(in, protocol) : "";
            return join(name, target.isEmpty() ? message : message + " -> " + target);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** Signed player chat: the text is plain, the sender name is a trailing component. */
    static String playerChat(byte[] payload, int protocol) {
        try {
            DataInputStream in = stream(payload);
            if (protocol >= 774) BotConnection.readVarInt(in); // global index
            skip(in, 16);                   // sender uuid
            BotConnection.readVarInt(in);   // message index
            if (in.readBoolean()) skip(in, 256); // signature
            String message = readString(in);
            String name = "";
            try {
                name = readPlayerName(in, protocol);
            } catch (Throwable ignored) {
                // Chat type with inline data: the message alone is still useful.
            }
            return join(name, message);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** Walks the fields after the message to reach the displayed sender name. */
    private static String readPlayerName(DataInputStream in, int protocol) throws IOException {
        in.readLong(); // timestamp
        in.readLong(); // salt
        int previous = BotConnection.readVarInt(in);
        if (previous < 0 || previous > 20) return "";
        for (int i = 0; i < previous; i++) {
            int id = BotConnection.readVarInt(in);
            if (id == 0) skip(in, 256);
        }
        if (in.readBoolean()) {
            if (protocol < 764) readString(in);
            else readNbt(in);
        }
        int filterType = BotConnection.readVarInt(in);
        if (filterType == 2) {
            int count = BotConnection.readVarInt(in);
            if (count > 0) skip(in, (long) count * 8);
        }
        if (BotConnection.readVarInt(in) == 0) return ""; // inline chat type data
        return readComponent(in, protocol);
    }

    static String fromJson(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (!raw.startsWith("{")) return raw;
        Matcher matcher = JSON_TEXT.matcher(raw);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            out.append(matcher.group(1)
                    .replace("\\n", " ")
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\"));
        }
        if (out.isEmpty()) return raw;
        return clean(out.toString());
    }

    /**
     * Network NBT: since 1.20.2 the root tag name is omitted, so the payload follows the type byte.
     */
    static String readNbt(DataInputStream in) throws IOException {
        int type = in.readUnsignedByte();
        if (type == 0) return "";
        List<String> texts = new ArrayList<>();
        readPayload(in, type, "", texts);
        if (texts.isEmpty()) return "";
        return clean(String.join("", texts));
    }

    private static void readPayload(DataInputStream in, int type, String name, List<String> texts) throws IOException {
        switch (type) {
            case 0 -> {
            }
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                int length = in.readInt();
                skip(in, length);
            }
            case 8 -> {
                String value = readNbtName(in);
                if ("text".equals(name) || (texts.isEmpty() && !IDENTIFIER.matcher(value).matches())) {
                    texts.add(value);
                }
            }
            case 9 -> {
                int elementType = in.readUnsignedByte();
                int count = in.readInt();
                if (count < 0 || count > 4096) throw new IOException("bad NBT list");
                for (int i = 0; i < count; i++) {
                    readPayload(in, elementType, name, texts);
                }
            }
            case 10 -> {
                while (true) {
                    int child = in.readUnsignedByte();
                    if (child == 0) break;
                    String childName = readNbtName(in);
                    readPayload(in, child, childName, texts);
                }
            }
            case 11 -> {
                int length = in.readInt();
                skip(in, (long) length * 4);
            }
            case 12 -> {
                int length = in.readInt();
                skip(in, (long) length * 8);
            }
            default -> throw new IOException("bad NBT tag " + type);
        }
    }

    private static String readNbtName(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void skip(DataInputStream in, long count) throws IOException {
        if (count < 0 || count > 1_000_000) throw new IOException("bad NBT length");
        long left = count;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) throw new EOFException();
                skipped = 1;
            }
            left -= skipped;
        }
    }

    private static DataInputStream stream(byte[] payload) {
        return new DataInputStream(new java.io.ByteArrayInputStream(payload));
    }

    private static String join(String name, String message) {
        if (message == null) message = "";
        if (name == null || name.isBlank()) return message;
        return name + ": " + message;
    }

    private static String clean(String text) {
        String out = text.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
        return out;
    }
}
