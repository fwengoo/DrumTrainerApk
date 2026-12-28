import com.drumtrainer.AlignCore;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Desktop check of AlignCore:  java AlignTest ref.raw orig.raw notes.csv out.csv   (raw = 16-bit LE stereo 44.1 kHz; notes.csv = "time,lane" per line) */
public class AlignTest {
    static short[] raw(String p) throws IOException {
        byte[] b = Files.readAllBytes(Paths.get(p));
        short[] s = new short[b.length / 2];
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s);
        return s;
    }
    public static void main(String[] a) throws Exception {
        short[] r = raw(a[0]), o = raw(a[1]);
        List<double[]> nl = new ArrayList<>();
        for (String line : Files.readAllLines(Paths.get(a[2]))) { String[] p = line.split(","); if (p.length >= 2) nl.add(new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])}); }
        double[] t = new double[nl.size()]; int[] l = new int[nl.size()];
        for (int i = 0; i < t.length; i++) { t[i] = nl.get(i)[0]; l[i] = (int) nl.get(i)[1]; }
        long t0 = System.currentTimeMillis();
        AlignCore.Result res = AlignCore.align(r, r.length / 2, o, o.length / 2, t, l, null);
        System.err.println("aligned in " + (System.currentTimeMillis() - t0) + " ms; matched " + String.format("%.0f%%", 100 * res.matched) + " median offset " + String.format("%.0f ms", res.meanOffsetMs));
        try (PrintWriter w = new PrintWriter(a[3])) {
            for (int i = 0; i < t.length; i++) w.println(t[i] + "," + res.noteOrig[i] + "," + res.noteConf[i]);
        }
        try (PrintWriter w = new PrintWriter(a[3] + ".map")) { for (int i = 0; i < res.map.length; i++) w.println((i * res.step) + "," + res.map[i]); }
    }
}
