package com.roomscan3d.app;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.*;
import java.nio.*;
import java.util.*;

/** Conservative still-image HEIF subset. Retains all original bytes including metadata. */
final class Spatial {
  record Box(String type, ByteBuffer data) {}

  record Size(int width, int height) {}

  final byte[] source;
  final Map<Integer, String> types = new HashMap<>();
  final Map<Integer, Size> sizes = new HashMap<>();
  final Set<Integer> thumbs = new HashSet<>(), located = new HashSet<>();
  int primary, left, right, primaryOffset, idWidth;

  static void check(boolean ok) {
    if (!ok) throw new IllegalArgumentException("Unsupported or ambiguous HEIF layout");
  }

  static int number(ByteBuffer b, int n) {
    check(n <= 8);
    long v = 0;
    while (n-- > 0) {
      v = v * 256 + (b.get() & 255);
      check(v <= Integer.MAX_VALUE);
    }
    return (int) v;
  }

  static String code(ByteBuffer b) {
    byte[] c = new byte[4];
    b.get(c);
    return new String(c, US_ASCII);
  }

  static List<Box> boxes(ByteBuffer b) {
    List<Box> list = new ArrayList<>();
    while (b.hasRemaining()) {
      check(list.size() < 4096);
      int start = b.position(), len = number(b, 4);
      String name = code(b);
      if (len == 1) len = number(b, 8);
      else if (len == 0) len = b.limit() - start;
      check(len <= b.limit() - start && start + len >= b.position());
      ByteBuffer d = b.slice();
      d.limit(start + len - b.position());
      list.add(new Box(name, d));
      b.position(start + len);
    }
    return list;
  }

  static int full(ByteBuffer b) {
    return b.getInt() >>> 24;
  }

  Spatial(byte[] bytes) {
    source = bytes;
    for (Box root : boxes(ByteBuffer.wrap(bytes)))
      if (root.type.equals("meta")) {
        ByteBuffer meta = root.data;
        check(full(meta) == 0);
        for (Box box : boxes(meta)) {
          ByteBuffer b = box.data;
          switch (box.type) {
            case "pitm" -> {
              check(idWidth == 0);
              idWidth = full(b) == 0 ? 2 : 4;
              primaryOffset = b.arrayOffset() + b.position();
              primary = number(b, idWidth);
            }
            case "iinf" -> {
              int count = number(b, full(b) == 0 ? 2 : 4);
              List<Box> entries = boxes(b);
              check(count == entries.size());
              for (Box e : entries) {
                ByteBuffer item = e.data;
                int v = full(item);
                check(e.type.equals("infe") && (v == 2 || v == 3));
                int id = number(item, v == 2 ? 2 : 4);
                check(number(item, 2) == 0 && types.put(id, code(item)) == null);
              }
            }
            case "iloc" -> locations(b);
            case "iref" -> {
              int width = full(b) == 0 ? 2 : 4;
              for (Box r : boxes(b)) {
                int id = number(r.data, width), n = number(r.data, 2);
                check(r.data.remaining() == n * width);
                if (r.type.equals("thmb") || r.type.equals("auxl")) thumbs.add(id);
              }
            }
            case "iprp" -> properties(b);
            case "grpl" -> {
              for (Box g : boxes(b))
                if (g.type.equals("ster")) {
                  check(left == 0 && full(g.data) == 0);
                  g.data.getInt();
                  check(g.data.getInt() == 2);
                  left = number(g.data, 4);
                  right = number(g.data, 4);
                }
            }
          }
        }
      }
    check(
        primary > 0
            && left > 0
            && right > 0
            && left != right
            && left != primary
            && right != primary);
    for (int id : new int[] {left, right}) {
      check(
          located.contains(id)
              && !thumbs.contains(id)
              && Arrays.asList("grid", "hvc1", "av01").contains(types.get(id))
              && sizes.containsKey(id)
              && sizes.get(id).equals(sizes.get(primary)));
    }
  }

  void locations(ByteBuffer b) {
    int v = full(b), a = number(b, 1), c = number(b, 1);
    check(v <= 2);
    int n = number(b, v == 2 ? 4 : 2);
    check(n <= 4096);
    while (n-- > 0) {
      int id = number(b, v == 2 ? 4 : 2), method = v == 0 ? 0 : number(b, 2);
      check(number(b, 2) == 0 && method <= 1);
      long base = number(b, c >> 4);
      int count = number(b, 2);
      boolean ok = count > 0;
      while (count-- > 0) {
        if (v != 0) number(b, c & 15);
        long start = base + number(b, a >> 4);
        int len = number(b, a & 15);
        ok &= len > 0 && start + len <= source.length;
      }
      if (ok) located.add(id);
    }
  }

  void properties(ByteBuffer b) {
    List<Size> props = new ArrayList<>();
    props.add(null);
    for (Box box : boxes(b)) {
      if (box.type.equals("ipco"))
        for (Box p : boxes(box.data)) {
          Size size = null;
          if (p.type.equals("ispe")) {
            full(p.data);
            int w = number(p.data, 4), h = number(p.data, 4);
            check(w > 0 && h > 0);
            size = new Size(w, h);
          }
          props.add(size);
        }
      if (box.type.equals("ipma")) {
        ByteBuffer m = box.data;
        int flags = m.getInt(), count = number(m, 4);
        check(count <= 4096);
        while (count-- > 0) {
          int id = number(m, (flags >>> 24) == 0 ? 2 : 4);
          int n = number(m, 1);
          while (n-- > 0) {
            int k = (flags & 1) == 0 ? number(m, 1) & 127 : number(m, 2) & 32767;
            check(k < props.size());
            if (props.get(k) != null) sizes.put(id, props.get(k));
          }
        }
      }
    }
  }

  byte[] view(int id) {
    check(id == left || id == right);
    byte[] copy = source.clone();
    ByteBuffer b = ByteBuffer.wrap(copy);
    if (idWidth == 2) {
      check(id <= 65535);
      b.putShort(primaryOffset, (short) id);
    } else b.putInt(primaryOffset, id);
    return copy;
  }

  static Spatial read(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[16384];
    int n;
    while ((n = in.read(buf)) != -1) {
      if (out.size() + n > 32 * 1024 * 1024) throw new IOException("32 MiB input limit");
      out.write(buf, 0, n);
    }
    return new Spatial(out.toByteArray());
  }
}
