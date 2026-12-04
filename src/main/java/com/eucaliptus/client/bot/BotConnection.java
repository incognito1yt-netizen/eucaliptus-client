package com.eucaliptus.client.bot;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;

/**
 * Minecraft packet framing over one bot socket: varint length, optional zlib compression, varint
 * packet id, payload. Nothing here knows about the game, versions or state - it only moves bytes.
 *
 * <p>A read returns the packet id and the untouched payload, which is enough for the keep-alive,
 * ping, cookie and known-pack echoes (their response bodies are the request body) as well as for
 * the few packets the bot has to decode field by field.
 */
final class BotConnection implements AutoCloseable {
    private static final int MAX_FRAME = 4 * 1024 * 1024;

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    private volatile boolean compression = false;
    private volatile int threshold = -1;
    private volatile boolean closed = false;

    BotConnection(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 16 * 1024));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 16 * 1024));
    }

    boolean isClosed() {
        return closed || socket.isClosed();
    }

    /** The packet id plus payload read from the wire. */
    record Packet(int id, byte[] payload) {
        DataInputStream stream() {
            return new DataInputStream(new ByteArrayInputStream(payload));
        }
    }

    void setCompression(int threshold) {
        this.compression = threshold >= 0;
        this.threshold = threshold;
    }

    Packet read() throws IOException {
        int frameLength = readVarInt(in);
        if (frameLength < 0) throw new EOFException("negative frame length");
        if (frameLength > MAX_FRAME) throw new IOException("frame too large: " + frameLength);
        if (frameLength == 0) throw new IOException("empty frame");

        byte[] frame = new byte[frameLength];
        in.readFully(frame);

        DataInputStream framed = new DataInputStream(new ByteArrayInputStream(frame));
        byte[] data;
        if (compression) {
            int uncompressedLength = readVarInt(framed);
            int remaining = framed.available();
            if (uncompressedLength == 0) {
                data = new byte[remaining];
                framed.readFully(data);
            } else {
                if (uncompressedLength > MAX_FRAME) throw new IOException("packet too large");
                byte[] compressed = new byte[remaining];
                framed.readFully(compressed);
                data = inflate(compressed, uncompressedLength);
            }
        } else {
            data = frame;
        }

        DataInputStream packet = new DataInputStream(new ByteArrayInputStream(data));
        int id = readVarInt(packet);
        byte[] payload = new byte[packet.available()];
        packet.readFully(payload);
        return new Packet(id, payload);
    }

    void send(int id, byte[] payload) throws IOException {
        if (closed) throw new IOException("connection closed");
        ByteArrayOutputStream body = new ByteArrayOutputStream(32 + payload.length);
        writeVarInt(body, id);
        body.write(payload);

        byte[] raw = body.toByteArray();
        ByteArrayOutputStream frame = new ByteArrayOutputStream(raw.length + 8);
        if (compression) {
            if (raw.length >= Math.max(1, threshold)) {
                ByteArrayOutputStream compressed = new ByteArrayOutputStream(raw.length);
                try (DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
                    deflater.write(raw);
                }
                writeVarInt(frame, raw.length);
                frame.write(compressed.toByteArray());
            } else {
                writeVarInt(frame, 0);
                frame.write(raw);
            }
        } else {
            frame.write(raw);
        }

        byte[] bytes = frame.toByteArray();
        synchronized (out) {
            writeVarInt(out, bytes.length);
            out.write(bytes);
            out.flush();
        }
    }

    void send(int id) throws IOException {
        send(id, new byte[0]);
    }

    // ------------------------------------------------------------ primitives

    static int readVarInt(InputStream input) throws IOException {
        int value = 0;
        for (int position = 0; position < 35; position += 7) {
            int current = input.read();
            if (current < 0) throw new EOFException("end of stream in varint");
            value |= (current & 0x7F) << position;
            if ((current & 0x80) == 0) return value;
        }
        throw new IOException("varint too long");
    }

    static void writeVarInt(ByteArrayOutputStream output, int value) {
        while ((value & ~0x7F) != 0) {
            output.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        output.write(value);
    }

    static void writeVarInt(DataOutputStream output, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            output.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        output.writeByte(value);
    }

    static byte[] varInt(int value) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(5);
        writeVarInt(output, value);
        return output.toByteArray();
    }

    private static byte[] inflate(byte[] compressed, int expected) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            byte[] out = new byte[expected];
            int written = 0;
            while (written < expected && !inflater.finished()) {
                int n;
                try {
                    n = inflater.inflate(out, written, expected - written);
                } catch (java.util.zip.DataFormatException e) {
                    throw new IOException("zly skompresowany pakiet", e);
                }
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        throw new IOException("truncated compressed packet");
                    }
                } else {
                    written += n;
                }
            }
            if (written != expected) throw new IOException("compressed packet length mismatch");
            return out;
        } finally {
            inflater.end();
        }
    }

    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
