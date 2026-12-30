package app.demusic;

import net.sourceforge.lame.mp3.ID3Tag;
import net.sourceforge.lame.mp3.Lame;
import net.sourceforge.lame.mp3.LameGlobalFlags;
import net.sourceforge.lame.mp3.MPEGMode;

import java.io.Closeable;
import java.io.IOException;

/**
 * PCM 16-bit -> MP3 with the pure-Java LAME port (net.sourceforge.lame, LGPL, see LICENSE.java-lame).
 * Input is interleaved 16-bit PCM; output is written to a stream by the caller.
 */
final class Mp3Encoder implements Closeable {
    private final Lame lame = new Lame();
    private final LameGlobalFlags gfp;
    private final int channels;
    private final int sampleRate;
    private float[] left;
    private float[] right;

    /** @param kbps  e.g. 192; capped to 160 for sample rates below 32 kHz (MPEG-2 limit) */
    Mp3Encoder(int sampleRate, int channels, int kbps, int quality) {
        if (channels < 1 || channels > 2) throw new IllegalArgumentException("channels=" + channels);
        this.channels = channels;
        this.sampleRate = sampleRate;
        gfp = lame.getFlags();
        gfp.setInNumChannels(channels);
        gfp.setInSampleRate(sampleRate);
        gfp.setMode(channels == 2 ? MPEGMode.STEREO : MPEGMode.MONO);
        int cap = sampleRate < 32000 ? 160 : 320;
        gfp.setBitRate(Math.max(8, Math.min(kbps, cap)));
        gfp.setQuality(quality);
        lame.getId3().init(gfp);
        gfp.setWriteId3tagAutomatic(false);
        int rc = lame.initParams();
        if (rc != 0) throw new IllegalStateException("LAME initParams=" + rc);
    }

    int getSampleRate() {
        return sampleRate;
    }

    int getChannels() {
        return channels;
    }

    /** Maximum bytes one call to {@link #encode} may produce for {@code frames} samples. */
    static int maxOutput(int frames) {
        return frames * 4 + 16384;
    }

    /**
     * Encodes interleaved PCM. {@code pcm} holds {@code frames * channels} samples starting at {@code offset}.
     *
     * @return number of MP3 bytes written to {@code out}
     */
    int encode(short[] pcm, int offset, int frames, byte[] out) {
        if (frames <= 0) return 0;
        if (left == null || left.length < frames) {
            left = new float[frames];
            right = new float[frames];
        }
        if (channels == 2) {
            for (int i = 0, p = offset; i < frames; i++, p += 2) {
                left[i] = pcm[p];
                right[i] = pcm[p + 1];
            }
        } else {
            for (int i = 0; i < frames; i++) {
                left[i] = right[i] = pcm[offset + i];
            }
        }
        int n = lame.encodeBuffer(left, right, frames, out);
        if (n < 0) throw new IllegalStateException("LAME encodeBuffer=" + n);
        return n;
    }

    /** Finishes the stream; writes the VBR tag frame. */
    int flush(byte[] out) {
        int n = lame.encodeFlush(out);
        if (n < 0) throw new IllegalStateException("LAME encodeFlush=" + n);
        return n;
    }

    @Override
    public void close() throws IOException {
        try {
            lame.close();
        } catch (Throwable ignored) {
        }
    }
}
