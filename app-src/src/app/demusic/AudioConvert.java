package app.demusic;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Turns a downloaded YouTube audio stream (AAC/m4a or Opus/webm) into a tagged MP3:
 * Android's own decoder (MediaCodec) gives PCM, the pure-Java LAME port encodes it — the same
 * result as YoutubeToMP3's "ffmpeg -c:a libmp3lame -b:a 192k" plus TagLib, without any ffmpeg binary.
 */
final class AudioConvert {
    private AudioConvert() {
    }

    interface Progress {
        /** @param fraction 0..1 */
        void onProgress(float fraction);
    }

    /** Result of a conversion. */
    static final class Result {
        final File file;
        final int sampleRate;
        final int channels;

        Result(File file, int sampleRate, int channels) {
            this.file = file;
            this.sampleRate = sampleRate;
            this.channels = channels;
        }
    }

    static String safe(String s) {
        return s == null ? "" : s;
    }

    /**
     * Decodes {@code input} and writes MP3 with ID3v2.3 tags (title, artist, cover).
     *
     * @param cancel returns true to abort
     */
    static Result toMp3(File input, File output, String title, String artist, byte[] cover, int kbps, Progress progress, java.util.concurrent.Callable<Boolean> cancel) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        Mp3Encoder encoder = null;
        boolean ok = false;
        try {
            extractor.setDataSource(input.getAbsolutePath());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0 || fmt == null) throw new IOException("в файле нет звуковой дорожки");
            extractor.selectTrack(track);
            long durationUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0L;
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            File raw = new File(output.getParentFile(), output.getName() + ".raw.mp3");
            boolean rawOk = false;
            long written = 0;
            try (FileOutputStream out = new FileOutputStream(raw)) {
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean inputDone = false;
                boolean outputDone = false;
                int outRate = 0;
                int outChannels = 0;
                byte[] mp3buf = new byte[1 << 16];
                java.util.concurrent.atomic.AtomicLong frames = new java.util.concurrent.atomic.AtomicLong();
                long lastProgress = 0L;
                while (!outputDone) {
                    if (cancel.call()) throw new IOException("отменено");
                    if (!inputDone) {
                        int inIndex = codec.dequeueInputBuffer(10000);
                        if (inIndex >= 0) {
                            ByteBuffer ib = codec.getInputBuffer(inIndex);
                            if (ib == null) throw new IOException("decoder buffer");
                            int size = extractor.readSampleData(ib, 0);
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.getSampleTime(), 0);
                                extractor.advance();
                            }
                        }
                    }
                    int outIndex = codec.dequeueOutputBuffer(info, 10000);
                    if (outIndex >= 0) {
                        ByteBuffer ob = codec.getOutputBuffer(outIndex);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            info.size = 0;
                        }
                        if (ob != null && info.size > 0) {
                            if (encoder == null) {
                                MediaFormat of = codec.getOutputFormat();
                                outChannels = of.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
                                outRate = of.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? of.getInteger(MediaFormat.KEY_SAMPLE_RATE) : fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
                                encoder = new Mp3Encoder(outRate, outChannels, kbps, 5);
                            }
                            int samples = info.size / 2;     // PCM 16-bit
                            short[] pcm = new short[samples];
                            ob.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
                            int frameCount = samples / outChannels;
                            int n = encoder.encode(pcm, 0, frameCount, mp3buf);
                            out.write(mp3buf, 0, n);
                            written += n;
                            long f = frames.addAndGet(frameCount);
                            if (progress != null && outRate > 0 && f - lastProgress > outRate / 2) {
                                lastProgress = f;
                                float fraction = durationUs > 0 ? Math.min(0.99f, (f * 1000000f / outRate) / (float) durationUs) : 0.5f;
                                progress.onProgress(fraction);
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                    } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        // handled on the first buffer
                    }
                }
                if (encoder == null) throw new IOException("декодер не вернул звук");
                int n = encoder.flush(mp3buf);
                out.write(mp3buf, 0, n);
                written += n;
                encoder.close();
                encoder = null;
                rawOk = written > 1000;
            } finally {
                if (encoder != null) try {
                    encoder.close();
                } catch (Throwable ignored) {
                }
            }
            if (!rawOk) {
                //noinspection ResultOfMethodCallIgnored
                raw.delete();
                throw new IOException("не удалось перекодировать звук");
            }
            // prepend the ID3v2 tag
            try (FileOutputStream out = new FileOutputStream(output)) {
                out.write(id3v2(title, artist, cover));
                copyFile(raw, out);
            }
            //noinspection ResultOfMethodCallIgnored
            raw.delete();
            ok = true;
            return new Result(output, 0, 0);
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Throwable ignored) {
                }
                try {
                    codec.release();
                } catch (Throwable ignored) {
                }
            }
            try {
                extractor.release();
            } catch (Throwable ignored) {
            }
            if (!ok && output.exists()) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
        }
    }

    private static void copyFile(File from, OutputStream out) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(from)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        }
    }

    /** Copies a stream into the target file unchanged (already AAC -> m4a). */
    static Result copy(File input, File output) throws IOException {
        try (FileOutputStream out = new FileOutputStream(output)) {
            copyFile(input, out);
        }
        return new Result(output, 0, 0);
    }

    // ------------------------------------------------------------------ ID3v2.3

    private static byte[] textFrame(String id, String value) {
        if (value == null) value = "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(1);                                             // UTF-16 with BOM
        b.write(0xFF);
        b.write(0xFE);                                          // BOM: UTF-16LE follows
        byte[] t = value.getBytes(StandardCharsets.UTF_16LE);
        writeAll(b, t);
        b.write(0);
        b.write(0);
        return frame(id, b.toByteArray());
    }

    private static byte[] coverFrame(byte[] jpeg) {
        if (jpeg == null || jpeg.length < 100) return new byte[0];
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(1);                                             // description encoding: UTF-16
        writeAll(b, "image/jpeg".getBytes(StandardCharsets.ISO_8859_1));
        b.write(0);
        b.write(0x03);                                          // front cover
        b.write(0xFF);
        b.write(0xFE);                                          // empty UTF-16 description
        b.write(0);
        b.write(0);
        writeAll(b, jpeg);
        return frame("APIC", b.toByteArray());
    }

    private static void writeAll(ByteArrayOutputStream b, byte[] data) {
        b.write(data, 0, data.length);
    }

    private static byte[] frame(String id, byte[] data) {
        if (data.length == 0) return new byte[0];
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        writeAll(b, id.getBytes(StandardCharsets.ISO_8859_1));
        int n = data.length;
        b.write((n >>> 24) & 0xFF);
        b.write((n >>> 16) & 0xFF);
        b.write((n >>> 8) & 0xFF);
        b.write(n & 0xFF);
        b.write(0);
        b.write(0);
        writeAll(b, data);
        return b.toByteArray();
    }

    /** ID3v2.3 tag: "ID3" + version + flags + syncsafe size + frames. */
    static byte[] id3v2(String title, String artist, byte[] cover) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeAll(body, textFrame("TIT2", safe(title)));
        writeAll(body, textFrame("TPE1", safe(artist)));
        byte[] apic = coverFrame(cover);
        writeAll(body, apic);
        byte[] frames = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAll(out, "ID3".getBytes(StandardCharsets.ISO_8859_1));
        out.write(3);
        out.write(0);
        out.write(0);
        int n = frames.length;
        out.write((n >>> 21) & 0x7F);
        out.write((n >>> 14) & 0x7F);
        out.write((n >>> 7) & 0x7F);
        out.write(n & 0x7F);
        writeAll(out, frames);
        return out.toByteArray();
    }
}
