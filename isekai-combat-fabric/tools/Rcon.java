import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** 시험 서버 원격 콘솔(RCON) 도구: java tools/Rcon.java "train status" "train boss spawn" ... */
public class Rcon {
    public static void main(String[] args) throws Exception {
        try (Socket s = new Socket("127.0.0.1", 25598)) {
            OutputStream out = s.getOutputStream();
            DataInputStream in = new DataInputStream(s.getInputStream());
            send(out, 1, 3, "isekai-local-test");
            read(in);
            int id = 2;
            for (String cmd : args) {
                send(out, id++, 2, cmd);
                String resp = read(in);
                System.out.println("> " + cmd);
                System.out.println(resp.replaceAll("§.", ""));
            }
        }
    }

    static void send(OutputStream out, int id, int type, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(14 + b.length).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(10 + b.length).putInt(id).putInt(type).put(b).put((byte) 0).put((byte) 0);
        out.write(buf.array());
        out.flush();
    }

    static String read(DataInputStream in) throws Exception {
        byte[] lenB = new byte[4];
        in.readFully(lenB);
        int len = ByteBuffer.wrap(lenB).order(ByteOrder.LITTLE_ENDIAN).getInt();
        byte[] rest = new byte[len];
        in.readFully(rest);
        return new String(rest, 8, Math.max(0, len - 10), StandardCharsets.UTF_8);
    }
}
