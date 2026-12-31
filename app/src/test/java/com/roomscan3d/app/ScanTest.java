package com.roomscan3d.app;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.Assert.*;

import java.io.*;
import java.nio.*;
import java.util.*;
import org.junit.Test;

public class ScanTest {
  @Test
  public void projection() {
    assertArrayEquals(
        new float[] {1, -1, -2}, Cloud.unproject(150, 150, 2, 100, 100, 100, 100), .0001f);
  }

  @Test
  public void strides() {
    ByteBuffer buf = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
    buf.position(1);
    buf.putShort(15, (short) 60000);
    Pixels p = new Pixels(buf, 10, 4);
    assertEquals(60000, p.mm(1, 1));
    assertEquals(96, p.at(1, 1));
    assertEquals(0, p.mm(8, 1));
    assertEquals(0xffffff, Pixels.rgb(235, 128, 128));
  }

  @Test
  public void bounds() {
    Cloud c = new Cloud();
    c.add(Float.NaN, 0, 0, 255);
    c.add(0, 0, 0, 256);
    assertEquals(0, c.size());
    for (int i = 0; i <= Cloud.LIMIT; i++) c.add(i % 500 * .04f, 0, i / 500 * .04f, 200);
    assertEquals(Cloud.LIMIT, c.size());
  }

  @Test
  public void files() throws Exception {
    File f = File.createTempFile("room", ".rs3");
    Cloud.Point[] p = {new Cloud.Point(1, -2, 3, 205, 0xaabbcc)};
    Cloud.save(f, p);
    assertArrayEquals(p, Cloud.read(f));
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    Cloud.writePly(p, b);
    assertTrue(b.toString("US-ASCII").endsWith("end_header\n1.0 -2.0 3.0 205 170 187 204 1\n"));
    try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
      r.setLength(14);
    }
    assertThrows(IOException.class, () -> Cloud.read(f));
    assertTrue(f.delete());
    assertThrows(IOException.class, () -> Cloud.writePly(new Cloud.Point[0], b));
  }

  @Test
  public void permissions() {
    assertFalse(MainActivity.granted(new int[] {}));
    assertFalse(MainActivity.granted(new int[] {-1}));
    assertTrue(MainActivity.granted(new int[] {0}));
  }

  @Test
  public void calibration() {
    assertThrows(IllegalArgumentException.class, () -> Plan.edit(2, 3, .05f, 0, 1));
    assertThrows(IllegalArgumentException.class, () -> Plan.edit(2, 3, .05f, 1, 2));
    assertEquals(1.05f, Plan.edit(2, 3, .05f, 1, 1.05f).scale(), .001f);
  }

  @Test
  public void disparity() {
    int w = 160, h = 100;
    int[] a = new Random(42).ints(w * h, 0, 256).toArray(), b = new int[w * h];
    for (int i = 0; i < a.length - 2 * w; i++) if (i % w >= 7) b[i + 2 * w - 7] = a[i];
    assertEquals(7, Stereo.disparity(a, b, w, h)[30 * w + 60]);
    assertEquals(0, Arrays.stream(Stereo.disparity(b, b, w, h)).sum());
  }

  static byte[] join(Object... parts) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    DataOutputStream d = new DataOutputStream(out);
    for (Object p : parts) {
      if (p instanceof Integer i) d.writeInt(i);
      else if (p instanceof String s) d.writeBytes(s);
      else d.write((byte[]) p);
    }
    return out.toByteArray();
  }

  static byte[] box(String type, Object... parts) throws Exception {
    byte[] data = join(parts);
    return join(data.length + 8, type, data);
  }

  static byte[] sample(int right, int thumb) throws Exception {
    ByteArrayOutputStream info = new ByteArrayOutputStream(),
        loc = new ByteArrayOutputStream(),
        assoc = new ByteArrayOutputStream();
    for (int i = 1; i <= 3; i++) {
      info.write(box("infe", 2 << 24, i << 16, "hvc1", new byte[1]));
      loc.write(join(i << 16, new byte[] {0, 1}, 0, 4));
      assoc.write(join(i << 16 | 257));
    }
    return box(
        "meta",
        0,
        box("pitm", 0, new byte[] {0, 1}),
        box("iinf", 0, new byte[] {0, 3}, info.toByteArray()),
        box("iloc", 0, 0x44000003, loc.toByteArray()),
        box(
            "iprp",
            box("ipco", box("ispe", 0, 4000, 3000)),
            box("ipma", 0, 3, assoc.toByteArray())),
        box("iref", 0, box("thmb", thumb << 16 | 1, new byte[] {0, 1})),
        box("grpl", box("ster", 0, 1, 2, 2, right)),
        box("free", "XMP"));
  }

  @Test
  public void stereoItems() throws Exception {
    byte[] file = sample(3, 4);
    Spatial s = new Spatial(file);
    assertEquals(2, s.left);
    assertEquals(3, s.right);
    assertEquals(4000, s.sizes.get(2).width());
    assertTrue(new String(s.view(2), US_ASCII).endsWith("XMP"));
    assertArrayEquals(sample(3, 4), file);
    assertThrows(IllegalArgumentException.class, () -> new Spatial(sample(1, 4)));
    assertThrows(IllegalArgumentException.class, () -> new Spatial(sample(3, 2)));
    assertThrows(IllegalArgumentException.class, () -> new Spatial(Arrays.copyOf(file, 40)));
  }

  @Test
  public void observedFaces() throws Exception {
    Mesh m = new Mesh();
    Cloud.Point a = new Cloud.Point(0, 0, -1, 200, -1),
        b = new Cloud.Point(.03f, 0, -1, 200, -1),
        c = new Cloud.Point(0, .03f, -1, 200, -1);
    m.triangle(a, b, a);
    m.triangle(a, null, c);
    m.triangle(a, b, new Cloud.Point(0, 1, -1, 200, -1));
    assertTrue(m.faces.isEmpty());
    m.append(new Cloud.Point[] {a, b, c, null}, 2);
    assertEquals(1, m.faces.size());
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Mesh.write(m.faces.toArray(new Mesh.Face[0]), out);
    assertTrue(out.toString("US-ASCII").endsWith("f 1 2 3\n"));
  }
}
