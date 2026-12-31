package com.roomscan3d.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class Cloud {
  public static final float VOXEL = .03f;
  public static final int LIMIT = 180000;

  private record Key(int x, int y, int z) {}

  private Map<Key, Point> points = new HashMap<>();

  public record Point(float x, float y, float z, int confidence, int rgb) {
    int color() {
      return rgb < 0 ? 0x2d00a0 + ((100 + confidence / 2) << 8) : rgb;
    }

    boolean valid() {
      return Math.abs(x) <= 100
          && Math.abs(y) <= 100
          && Math.abs(z) <= 100
          && confidence >= 0
          && confidence <= 255
          && rgb >= -1
          && rgb <= 0xffffff;
    }
  }

  public static float[] unproject(
      float u, float v, float z, float fx, float fy, float cx, float cy) {
    return new float[] {(u - cx) * z / fx, (cy - v) * z / fy, -z};
  }

  public synchronized void add(float x, float y, float z, int c) {
    add(new Point(x, y, z, c, -1));
  }

  synchronized void add(Point p) {
    if (!p.valid()) return;
    Key key =
        new Key(
            (int) Math.floor(p.x / VOXEL),
            (int) Math.floor(p.y / VOXEL),
            (int) Math.floor(p.z / VOXEL));
    Point old = points.get(key);
    if (old == null) {
      if (points.size() < LIMIT) points.put(key, p);
      return;
    }
    float a = p.confidence / (float) Math.max(1, p.confidence + 3 * old.confidence);
    points.put(
        key,
        new Point(
            old.x + a * (p.x - old.x),
            old.y + a * (p.y - old.y),
            old.z + a * (p.z - old.z),
            Math.max(old.confidence, p.confidence),
            p.rgb >= 0 && (old.rgb < 0 || p.confidence >= old.confidence) ? p.rgb : old.rgb));
  }

  public synchronized int size() {
    return points.size();
  }

  // The temporary loader is exclusively owned by the caller.
  synchronized void take(Cloud loaded) {
    points = loaded.points;
    loaded.points = new HashMap<>();
  }

  public synchronized void clear() {
    points.clear();
  }

  public synchronized Point[] snapshot() {
    return points.values().toArray(new Point[0]);
  }

  static void validate(Point[] pts) throws IOException {
    if (pts.length == 0 || pts.length > LIMIT) throw new IOException("Invalid point count");
    for (Point p : pts) if (!p.valid()) throw new IOException("Invalid sample");
  }

  static void save(File file, Point[] pts) throws IOException {
    validate(pts);
    File temp = File.createTempFile("scan", ".tmp", file.getParentFile());
    try {
      try (FileOutputStream raw = new FileOutputStream(temp);
          DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw))) {
        out.writeInt(0x52533301);
        out.writeInt(pts.length);
        for (Point p : pts) {
          out.writeFloat(p.x);
          out.writeFloat(p.y);
          out.writeFloat(p.z);
          out.writeByte(p.confidence);
          out.writeInt(p.rgb);
        }
        out.flush();
        raw.getFD().sync();
      }
      Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(temp.toPath());
    }
  }

  static Point[] read(File file) throws IOException {
    try (DataInputStream in =
        new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
      if (in.readInt() != 0x52533301) throw new IOException("Unknown scan");
      int n = in.readInt();
      if (n < 1 || n > LIMIT || file.length() != 8 + 17L * n) throw new IOException("Damaged scan");
      Point[] pts = new Point[n];
      for (int i = 0; i < n; i++)
        pts[i] =
            new Point(
                in.readFloat(),
                in.readFloat(),
                in.readFloat(),
                in.readUnsignedByte(),
                in.readInt());
      validate(pts);
      return pts;
    }
  }

  public static void writePly(Point[] pts, OutputStream out) throws IOException {
    validate(pts);
    BufferedWriter w =
        new BufferedWriter(new OutputStreamWriter(out, java.nio.charset.StandardCharsets.US_ASCII));
    w.write(
        "ply\n"
            + "format ascii 1.0\n"
            + "comment local metres; has_rgb 0 indicates confidence colour\n"
            + "element vertex "
            + pts.length
            + "\n"
            + "property float x\n"
            + "property float y\n"
            + "property float z\n"
            + "property uchar confidence\n"
            + "property uchar red\n"
            + "property uchar green\n"
            + "property uchar blue\n"
            + "property uchar has_rgb\n"
            + "end_header\n");
    for (Point p : pts) {
      int c = p.color();
      w.write(
          p.x
              + " "
              + p.y
              + " "
              + p.z
              + " "
              + p.confidence
              + " "
              + (c >> 16)
              + " "
              + ((c >> 8) & 255)
              + " "
              + (c & 255)
              + " "
              + (p.rgb < 0 ? 0 : 1)
              + "\n");
    }
    w.flush();
  }
}
