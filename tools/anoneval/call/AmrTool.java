import android.media.MediaCodec;
import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Runs raw 16-bit mono PCM files through Android's own AMR encoder and decoder, as a 2G/3G call would (run by call.sh with app_process
 * on the emulator). args: input folder, output folder, "nb" (8 kHz) or "wb" (16 kHz), bit rate.
 */
public class AmrTool {
    public static void main(String[] a) throws Exception {
        boolean wb = a[2].equals("wb"); int sr = wb ? 16000 : 8000; String mime = wb ? "audio/amr-wb" : "audio/3gpp";
        new File(a[1]).mkdirs();
        File[] all = new File(a[0]).listFiles();
        for (int i = 0; i < all.length; i += 40) {   // 40 files per codec, joined: creating one per file takes seconds (an incomplete last frame is dropped)
            ByteArrayOutputStream in = new ByteArrayOutputStream(); int end = Math.min(i + 40, all.length);
            for (int k = i; k < end; k++) in.write(Files.readAllBytes(all[k].toPath()));
            MediaFormat e = MediaFormat.createAudioFormat(mime, sr, 1); e.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64000); e.setInteger(MediaFormat.KEY_BIT_RATE, Integer.parseInt(a[3]));
            byte[] amr = run(MediaCodec.createEncoderByType(mime), e, MediaCodec.CONFIGURE_FLAG_ENCODE, in.toByteArray(), sr, 16000 * (wb ? 2 : 1));
            byte[] pcm = run(MediaCodec.createDecoderByType(mime), MediaFormat.createAudioFormat(mime, sr, 1), 0, amr, sr, 0);
            if (pcm.length + 640 < in.size()) throw new IllegalStateException("codec returned " + pcm.length + " of " + in.size() + " bytes");
            for (int k = i, o = 0; k < end; o += (int) all[k].length(), k++) Files.write(new File(a[1], all[k].getName()).toPath(), Arrays.copyOfRange(pcm, o, o + (int) all[k].length()));
        }
        System.out.println("done " + a[2] + " " + a[3]);
        System.exit(0);
    }

    /** [chunk] bytes per input buffer (1 s of PCM: a trip through the codec service per 20 ms frame took 45 s a file); 0 = 50 AMR frames */
    static byte[] run(MediaCodec c, MediaFormat f, int flags, byte[] in, int sr, int chunk) throws Exception {
        int[] nb = {13, 14, 16, 18, 20, 21, 27, 32, 6}, wb = {18, 24, 33, 37, 41, 47, 51, 59, 61, 6};
        c.configure(f, null, null, flags); c.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream(); MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int pos = 0; long t = 0; boolean inEnd = false;
        while (true) {
            if (!inEnd) {
                int i = c.dequeueInputBuffer(2000);
                if (i >= 0) {
                    ByteBuffer b = c.getInputBuffer(i); b.clear();
                    int n = Math.min(in.length - pos, chunk);
                    if (chunk == 0) { int[] s = sr == 16000 ? wb : nb; int q = pos; for (int k = 0; k < 50 && q < in.length; k++) { int ft = (in[q] >> 3) & 15; q += ft < s.length ? s[ft] : 1; } n = Math.min(q, in.length) - pos; }
                    n = Math.min(n, b.remaining()); b.put(in, pos, n); pos += n;
                    inEnd = pos >= in.length;
                    c.queueInputBuffer(i, 0, n, t, inEnd ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0); t += 1000000;
                }
            }
            int o = c.dequeueOutputBuffer(info, 2000);
            if (o >= 0) {
                byte[] x = new byte[info.size]; ByteBuffer b = c.getOutputBuffer(o); b.position(info.offset); b.get(x); out.write(x); c.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        }
        c.stop(); c.release(); return out.toByteArray();
    }
}
