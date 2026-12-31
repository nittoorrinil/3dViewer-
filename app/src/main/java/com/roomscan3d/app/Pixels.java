package com.roomscan3d.app;

import java.nio.ByteBuffer;

record Pixels(ByteBuffer data, int row, int stride) {
  int at(int x, int y) {
    int i = data.position() + row * y + stride * x;
    return i < data.limit() ? data.get(i) & 255 : 0;
  }

  int mm(int x, int y) {
    int i = data.position() + row * y + stride * x;
    return i + 1 < data.limit() ? data.getShort(i) & 65535 : 0;
  }

  static int clip(int v) {
    return Math.min(255, Math.max(0, v >> 8));
  }

  static int rgb(int y, int u, int v) {
    y = 298 * (y - 16);
    u -= 128;
    v -= 128;
    return clip(y + 409 * v + 128) << 16
        | clip(y - 100 * u - 208 * v + 128) << 8
        | clip(y + 516 * u + 128);
  }
}
