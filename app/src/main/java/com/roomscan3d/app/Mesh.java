package com.roomscan3d.app;

import java.io.*;
import java.util.*;

/** Independent patches from adjacent valid samples in one depth frame. */
final class Mesh {
  record Face(Cloud.Point a, Cloud.Point b, Cloud.Point c) {}

  final ArrayList<Face> faces = new ArrayList<>();

  long observed;

  static float square(float v) {
    return v * v;
  }

  static float distance2(Cloud.Point a, Cloud.Point b) {
    return square(a.x() - b.x()) + square(a.y() - b.y()) + square(a.z() - b.z());
  }

  void triangle(Cloud.Point a, Cloud.Point b, Cloud.Point c) {
    if (a == null || b == null || c == null || !a.valid() || !b.valid() || !c.valid()) return;
    float x = distance2(a, b), y = distance2(b, c), z = distance2(a, c);
    if (Math.max(x, Math.max(y, z)) > .0064f || 4 * x * z - square(x + z - y) < 1e-9f) return;
    // Reservoir sampling keeps later walls represented once the patch budget fills.
    observed++;
    if (faces.size() < 60000) faces.add(new Face(a, b, c));
    else {
      long slot = java.util.concurrent.ThreadLocalRandom.current().nextLong(observed);
      if (slot < 60000) faces.set((int) slot, new Face(a, b, c));
    }
  }

  void append(Cloud.Point[] grid, int width) {
    for (int i = width + 1; i < grid.length; i++)
      if (i % width != 0) {
        triangle(grid[i - width - 1], grid[i - 1], grid[i - width]);
        triangle(grid[i], grid[i - width], grid[i - 1]);
      }
  }

  static void write(Face[] faces, OutputStream stream) throws IOException {
    if (faces.length == 0) throw new IOException("No observed triangles");
    BufferedWriter out =
        new BufferedWriter(
            new OutputStreamWriter(stream, java.nio.charset.StandardCharsets.US_ASCII));
    int n = 1;
    for (Face face : faces) {
      for (Cloud.Point p : new Cloud.Point[] {face.a, face.b, face.c})
        out.write("v " + p.x() + " " + p.y() + " " + p.z() + "\n");
      out.write("f " + n + " " + (n + 1) + " " + (n + 2) + "\n");
      n += 3;
    }
    out.flush();
  }
}
