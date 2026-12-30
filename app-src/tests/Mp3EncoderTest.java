package app.demusic;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/** JVM check: WAV (PCM16) -> MP3 via Mp3Encoder. Usage: java app.demusic.Mp3EncoderTest in.wav out.mp3 [kbps] */
public final class Mp3EncoderTest {
    public static void main(String[] args) throws Exception {
        byte[] wav;
        try (FileInputStream in = new FileInputStream(args[0])) {
            wav = new byte[in.available()];
            int off = 0;
            while (off < wav.length) {
                int n = in.read(wav, off, wav.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        // parse the RIFF header: find "fmt " and "data"
        ByteBuffer bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 12, channels = 2, rate = 44100, bits = 16, dataOff = -1, dataLen = -1;
        while (pos + 8 <= wav.length) {
            String id = new String(wav, pos, 4, "ISO-8859-1");
            int len = bb.getInt(pos + 4);
            if (id.equals("fmt ")) {
                channels = bb.getShort(pos + 10) & 0xFFFF;
                rate = bb.getInt(pos + 12);
                bits = bb.getShort(pos + 22) & 0xFFFF;
            } else if (id.equals("data")) {
                dataOff = pos + 8;
                dataLen = len;
            }
            pos += 8 + len + (len & 1);
        }
        if (dataOff < 0 || bits != 16) throw new IllegalStateException("need PCM16 wav");
        int frames = dataLen / (2 * channels);
        ShortBuffer sb = ByteBuffer.wrap(wav, dataOff, frames * 2 * channels).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        short[] pcm = new short[frames * channels];
        sb.get(pcm);
        int kbps = args.length > 2 ? Integer.parseInt(args[2]) : 192;
        long t0 = System.currentTimeMillis();
        int bytes;
        try (Mp3Encoder enc = new Mp3Encoder(rate, channels, kbps, 2);
             FileOutputStream out = new FileOutputStream(args[1])) {
            byte[] buf = new byte[Mp3Encoder.maxOutput(11520 * 4)];
            int chunk = 11520, total = 0;
            for (int off = 0; off + chunk <= frames; off += chunk) {
                int n = enc.encode(pcm, off * channels, chunk, buf);
                out.write(buf, 0, n);
                total += n;
            }
            int rest = frames % chunk;
            if (rest > 0) total += enc.encode(pcm, (frames - rest) * channels, rest, buf);
            int n = enc.flush(buf);
            out.write(buf, 0, n);
            bytes = total + n;
        }
        System.out.println("rate=" + rate + " ch=" + channels + " frames=" + frames + " -> " + bytes + " bytes in "
                + (System.currentTimeMillis() - t0) + " ms");
    }
}
