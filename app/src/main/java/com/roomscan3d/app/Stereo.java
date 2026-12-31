package com.roomscan3d.app;

import android.graphics.*;
import java.util.*;

final class Stereo {
  // Only permits a constant vertical translation. Never infers camera calibration.
  static int cost(int[] a, int[] b, int i, int j, int w) {
    int sum = 0;
    for (int y = -2; y <= 2; y++)
      for (int x = -2; x <= 2; x++) sum += Math.abs(a[i + y * w + x] - b[j + y * w + x]);
    return sum;
  }

  static int match(int[] a, int[] b, int i, int offset, int sign, int w) {
    int best = 99999, next = 99999, d = 0;
    for (int k = 0; k <= 32; k++) {
      int v = cost(a, b, i, i + offset + k * sign, w);
      if (v < best) {
        next = best;
        best = v;
        d = k;
      } else next = Math.min(next, v);
    }
    return best < 400 && best * 5 < next * 4 ? d : -1;
  }

  static int[] disparity(int[] a, int[] b, int w, int h) {
    int[] votes = new int[13];
    for (int y = 10; y < h - 10; y += 12)
      for (int x = 36; x < w - 36; x += 12) {
        int i = y * w + x, best = 99999, dy = 0;
        for (int r = -6; r <= 6; r++)
          for (int d = 1; d <= 32; d++) {
            int c = cost(a, b, i, i + r * w - d, w);
            if (c < best) {
              best = c;
              dy = r;
            }
          }
        if (best < 300) votes[dy + 6]++;
      }
    int peak = 0, total = 0;
    for (int j = 0; j < votes.length; j++) {
      total += votes[j];
      if (votes[j] > votes[peak]) peak = j;
    }
    int[] result = new int[w * h];
    if (votes[peak] < 12 || votes[peak] * 2 <= total || peak == 0 || peak == 12) return result;
    int shift = (peak - 6) * w;
    for (int y = 10; y < h - 10; y += 4)
      for (int x = 36; x < w - 36; x += 4) {
        int i = y * w + x, d = match(a, b, i, shift, -1, w);
        if (d > 0 && d < 32 && match(b, a, i + shift - d, -shift, 1, w) == d) result[i] = d;
      }
    return result;
  }

  static Bitmap decode(Spatial s, int id) {
    byte[] data = id == s.primary ? s.source : s.view(id);
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    Spatial.Size size = s.sizes.get(id);
    Spatial.check(opts.outWidth == size.width() && opts.outHeight == size.height());
    opts.inJustDecodeBounds = false;
    opts.inSampleSize = 1;
    while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 640)
      opts.inSampleSize *= 2;
    Bitmap image = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    Spatial.check(image != null);
    return image;
  }

  static int[] gray(Bitmap image) {
    int w = image.getWidth(), h = image.getHeight();
    int[] p = new int[w * h];
    image.getPixels(p, 0, w, 0, 0, w, h);
    for (int i = 0; i < p.length; i++)
      p[i] = ((p[i] >> 16 & 255) + 2 * (p[i] >> 8 & 255) + (p[i] & 255)) / 4;
    return p;
  }

  static Bitmap preview(Spatial s) {
    Bitmap a = decode(s, s.left), b = decode(s, s.right);
    int w = a.getWidth(), h = a.getHeight();
    Spatial.check(w == b.getWidth() && h == b.getHeight() && !a.sameAs(b));
    Bitmap primary = decode(s, s.primary);
    Spatial.check(!a.sameAs(primary) && !b.sameAs(primary));
    Bitmap pair = Bitmap.createBitmap(w, h * 3, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(pair);
    canvas.drawColor(Color.BLACK);
    canvas.drawBitmap(a, 0, 0, null);
    canvas.drawBitmap(b, 0, h, null);
    int[] map = disparity(gray(a), gray(b), w, h);
    Paint paint = new Paint();
    for (int i = 0; i < map.length; i++)
      if (map[i] > 0) {
        paint.setColor(Color.rgb(45, 80 + map[i] * 5, 210));
        int x = i % w, y = i / w + h * 2;
        canvas.drawRect(x, y, x + 4, y + 4, paint);
      }
    return pair;
  }
}
