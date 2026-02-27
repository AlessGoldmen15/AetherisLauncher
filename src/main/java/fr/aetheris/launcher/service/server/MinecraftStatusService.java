package fr.aetheris.launcher.service.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MinecraftStatusService {
    private static final Pattern ONLINE_PATTERN = Pattern.compile("\"online\"\\s*:\\s*(\\d+)");
    private static final Pattern MAX_PATTERN = Pattern.compile("\"max\"\\s*:\\s*(\\d+)");

    public StatusResult query(String host, int port, int timeoutMs) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            sendHandshake(out, host, port);
            sendStatusRequest(out);

            String json = readStatusJson(in);
            int onlinePlayers = extractInt(json, ONLINE_PATTERN, -1);
            int maxPlayers = extractInt(json, MAX_PATTERN, -1);

            long startNanos = System.nanoTime();
            sendPing(out);
            readPong(in);
            long pingMs = Math.max(0, (System.nanoTime() - startNanos) / 1_000_000L);

            return new StatusResult(true, pingMs, onlinePlayers, maxPlayers);
        } catch (Exception ignored) {
            return new StatusResult(false, -1, -1, -1);
        }
    }

    private static void sendHandshake(OutputStream out, String host, int port) throws IOException {
        byte[] hostBytes = host.getBytes(StandardCharsets.UTF_8);
        ByteBufferWriter packet = new ByteBufferWriter();
        packet.writeVarInt(0x00); // handshake
        packet.writeVarInt(-1); // protocol version auto
        packet.writeString(hostBytes);
        packet.writeUnsignedShort(port);
        packet.writeVarInt(0x01); // next state status
        writeFramed(out, packet.toByteArray());
    }

    private static void sendStatusRequest(OutputStream out) throws IOException {
        ByteBufferWriter packet = new ByteBufferWriter();
        packet.writeVarInt(0x00); // status request
        writeFramed(out, packet.toByteArray());
    }

    private static String readStatusJson(InputStream in) throws IOException {
        readVarInt(in); // packet length
        int packetId = readVarInt(in);
        if (packetId != 0x00) {
            throw new IOException("Unexpected status packet id: " + packetId);
        }
        int jsonLength = readVarInt(in);
        byte[] jsonBytes = in.readNBytes(jsonLength);
        if (jsonBytes.length != jsonLength) {
            throw new IOException("Incomplete status response");
        }
        return new String(jsonBytes, StandardCharsets.UTF_8);
    }

    private static void sendPing(OutputStream out) throws IOException {
        ByteBufferWriter packet = new ByteBufferWriter();
        packet.writeVarInt(0x01); // ping packet id
        long now = System.currentTimeMillis();
        packet.writeLong(now);
        writeFramed(out, packet.toByteArray());
    }

    private static void readPong(InputStream in) throws IOException {
        readVarInt(in); // packet length
        int packetId = readVarInt(in);
        if (packetId != 0x01) {
            throw new IOException("Unexpected pong packet id: " + packetId);
        }
        byte[] payload = in.readNBytes(8);
        if (payload.length != 8) {
            throw new IOException("Incomplete pong payload");
        }
    }

    private static void writeFramed(OutputStream out, byte[] packetData) throws IOException {
        ByteBufferWriter frame = new ByteBufferWriter();
        frame.writeVarInt(packetData.length);
        out.write(frame.toByteArray());
        out.write(packetData);
        out.flush();
    }

    private static int extractInt(String text, Pattern pattern, int fallback) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return fallback;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int readVarInt(InputStream in) throws IOException {
        int numRead = 0;
        int result = 0;
        byte read;
        do {
            int value = in.read();
            if (value == -1) {
                throw new IOException("Unexpected EOF while reading VarInt");
            }
            read = (byte) value;
            int part = (read & 0b0111_1111);
            result |= (part << (7 * numRead));

            numRead++;
            if (numRead > 5) {
                throw new IOException("VarInt too big");
            }
        } while ((read & 0b1000_0000) != 0);

        return result;
    }

    public record StatusResult(boolean online, long pingMs, int onlinePlayers, int maxPlayers) {
    }

    private static final class ByteBufferWriter {
        private final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

        void writeVarInt(int value) {
            int part = value;
            do {
                byte temp = (byte) (part & 0b0111_1111);
                part >>>= 7;
                if (part != 0) {
                    temp |= (byte) 0b1000_0000;
                }
                out.write(temp);
            } while (part != 0);
        }

        void writeUnsignedShort(int value) {
            out.write((value >>> 8) & 0xFF);
            out.write(value & 0xFF);
        }

        void writeString(byte[] bytes) {
            writeVarInt(bytes.length);
            out.writeBytes(bytes);
        }

        void writeLong(long value) {
            out.write((byte) (value >>> 56));
            out.write((byte) (value >>> 48));
            out.write((byte) (value >>> 40));
            out.write((byte) (value >>> 32));
            out.write((byte) (value >>> 24));
            out.write((byte) (value >>> 16));
            out.write((byte) (value >>> 8));
            out.write((byte) value);
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }
    }
}
