package net.sourceforge.servestream;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A Windows Media server for the tests, as nobody runs one any more: it broadcasts an ASF file by the clock,
 * the way mms:// stations did over HTTP ([MS-WMSP]). Each listener hears it from the beginning.
 */
final class MmsServer extends Thread {
    /** Who asked for what: "header /live", then "sound /live". */
    final List<String> asked = Collections.synchronizedList(new ArrayList<String>());
    private final ServerSocket socket;
    private final byte[] header; // and the beginning of the object that has the packets
    private final List<byte[]> packets = new ArrayList<>();

    MmsServer(byte[] asf) throws IOException {
        int size = (int) little(asf).getLong(16) + 50, file = 0;
        byte[] properties = {(byte) 0xa1, (byte) 0xdc, (byte) 0xab, (byte) 0x8c, 0x47, (byte) 0xa9, (byte) 0xcf, 0x11};
        while (!Arrays.equals(Arrays.copyOfRange(asf, file, file + 8), properties)) file++;
        int packet = little(asf).getInt(file + 92);
        header = Arrays.copyOf(asf, size);
        Arrays.fill(header, file + 56, file + 80, (byte) 0); // a broadcast has no number of packets and no length
        header[file + 88] = 9;
        for (int i = size; i + packet <= asf.length; i += packet) {
            packets.add(Arrays.copyOfRange(asf, i, i + packet));
        }
        socket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        setDaemon(true);
        start();
    }

    private static ByteBuffer little(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    String address(String path) {
        return "mms://127.0.0.1:" + socket.getLocalPort() + path;
    }

    void close() throws IOException {
        socket.close();
    }

    @Override
    public void run() {
        while (!socket.isClosed()) {
            try {
                final Socket s = socket.accept();
                Thread t = new Thread(new Runnable() {
                    public void run() {
                        try {
                            serve(s);
                        } catch (Exception ignored) {
                            // the listener left
                        } finally {
                            try {
                                s.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                });
                t.setDaemon(true);
                t.start();
            } catch (IOException ignored) {
            }
        }
    }

    private void serve(Socket s) throws Exception {
        StringBuilder text = new StringBuilder();
        while (text.indexOf("\r\n\r\n") < 0) {
            int c = s.getInputStream().read();
            if (c < 0) return;
            text.append((char) c);
        }
        boolean sound = text.indexOf("xPlayStrm=1") > 0;
        asked.add((sound ? "sound " : "header ") + text.toString().split(" ")[1]);
        OutputStream out = s.getOutputStream();
        if (text.indexOf("NSPlayer") < 0) {
            out.write("HTTP/1.0 400 Bad Request\r\nConnection: close\r\n\r\n".getBytes("UTF-8"));
            return;
        }
        out.write(("HTTP/1.0 200 OK\r\nContent-Type: " + (sound ? "application/x-mms-framed" : "application/vnd.ms.wms-hdr.asfv1")
                + "\r\nCache-Control: no-cache\r\nPragma: no-cache, client-id=3320437311, features=\"broadcast,playlist\""
                + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.write(chunk('H', 0, header));
        out.flush();
        if (!sound) return;
        long began = System.nanoTime() / 1000000;
        for (int i = 0; i < packets.size(); i++) {
            long early = sendTime(packets.get(i)) - sendTime(packets.get(0)) - 2000 - (System.nanoTime() / 1000000 - began); // (2 s at once)
            if (early > 0) Thread.sleep(early);
            out.write(chunk('D', i, packets.get(i)));
            out.flush();
        }
    }

    private static byte[] chunk(char kind, int number, byte[] content) {
        int size = content.length + 8;
        return ByteBuffer.allocate(size + 4).order(ByteOrder.LITTLE_ENDIAN).put((byte) '$').put((byte) kind).putShort((short) size)
                .putInt(number).putShort((short) (kind == 'H' ? 0x0c00 : 0)).putShort((short) size).put(content).array();
    }

    /** When a packet is due, in ms. */
    private static long sendTime(byte[] packet) {
        int at = (packet[0] & 0x80) != 0 ? 3 : 0, kinds = packet[at], length[] = {0, 1, 2, 4};
        // its length, its number and its padding are before it, each of 0, 1, 2 or 4 bytes
        at += 2 + length[kinds >> 5 & 3] + length[kinds >> 1 & 3] + length[kinds >> 3 & 3];
        return little(packet).getInt(at) & 0xffffffffL;
    }
}
