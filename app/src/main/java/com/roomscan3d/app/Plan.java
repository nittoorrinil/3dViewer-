package com.roomscan3d.app;

import java.util.*;

record Plan(float width, float length, float uncertainty, float scale) {
  static Plan estimate(Cloud.Point[] pts) {
    float[] x = new float[pts.length], z = x.clone();
    for (int i = 0; i < x.length; i++) {
      x[i] = pts[i].x();
      z[i] = pts[i].z();
    }
    Arrays.sort(x);
    Arrays.sort(z);
    int n = x.length - 1, k = x.length / 100;
    float w = x[n - k] - x[k], l = z[n - k] - z[k];
    float spread = Math.max(w - x[n - 2 * k] + x[2 * k], l - z[n - 2 * k] + z[2 * k]);
    return new Plan(w, l, Cloud.VOXEL + spread, 1);
  }

  static Plan edit(float w, float l, float u, float scanned, float actual) {
    float r = actual / scanned;
    if (!(w > 0
        && w <= 100
        && l > 0
        && l <= 100
        && u >= 0
        && u <= 100
        && scanned >= .2
        && scanned <= 100
        && r >= .8
        && r <= 1.2)) throw new IllegalArgumentException();
    return new Plan(w, l, u, r);
  }

  String label() {
    return String.format(
        Locale.US,
        "%.2f × %.2f m  ±%.2f m • scale %.4f",
        width * scale,
        length * scale,
        uncertainty * scale,
        scale);
  }
}
