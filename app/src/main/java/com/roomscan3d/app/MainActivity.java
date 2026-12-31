package com.roomscan3d.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.ar.core.*;
import java.io.*;
import java.util.Arrays;

public final class MainActivity extends Activity {
  private static final int CAMERA = 10, EXPORT = 11;
  private final Cloud cloud = new Cloud();
  private Session session;
  private GLSurfaceView gl;
  private ScanRenderer renderer;
  private FrameLayout stage;
  private TextView status, stats;
  private Button scan, review, reset, export;
  private OrbitView orbit;
  private boolean installedRequested, glRunning, reviewing;
  private Cloud.Point[] pendingExport;
  private Mesh.Face[] pendingMesh;
  private ImageView map;
  private File opened;
  private Plan plan;
  private boolean asked;
  private Button finishScan, dimensions;
  private final java.util.concurrent.ExecutorService io =
      java.util.concurrent.Executors.newSingleThreadExecutor();

  static boolean granted(int[] results) {
    return results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
  }

  void coverage(Cloud.Point[] pts) {
    int[] cells = new int[120 * 120];
    Arrays.fill(cells, 0xc511242b);
    for (Cloud.Point p : pts) {
      int x = Math.round(60 + p.x() * 10), y = Math.round(60 + p.z() * 10);
      if (x >= 0 && x < 120 && y >= 0 && y < 120) cells[y * 120 + x] = 0xff61efc2;
    }
    cells[60 * 120 + 60] = Color.WHITE;
    Bitmap b = Bitmap.createBitmap(cells, 120, 120, Bitmap.Config.ARGB_8888);
    runOnUiThread(
        () -> {
          if (cloud.size() != 0) map.setImageBitmap(b);
        });
  }

  private void toast(String msg) {
    runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
  }

  private void finishCurrent() {
    renderer.stop();
    scan.setText("Resume");
    Cloud.Point[] pts = cloud.snapshot();
    if (pts.length == 0) return;
    File file =
        new File(
            getFilesDir(),
            new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss.SSS", java.util.Locale.US)
                    .format(new java.util.Date())
                + ".rs3");
    opened = file;
    dimensions.setEnabled(true);
    scan.setEnabled(false);
    finishScan.setEnabled(false);
    if (!reviewing) toggleReview();
    io.execute(
        () -> {
          try {
            Cloud.save(file, pts);
            toast("Saved in Library");
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (opened == file) {
                    opened = null;
                    hud("Save failed", cloud.size());
                  }
                });
            toast("Save failed: " + e.getMessage());
          }
        });
  }

  private void library() {
    File[] files = getFilesDir().listFiles((d, n) -> n.endsWith(".rs3"));
    if (files == null || files.length == 0) {
      toast("No saved scans");
      return;
    }
    Arrays.sort(files, java.util.Collections.reverseOrder());
    String[] names = Arrays.stream(files).map(File::getName).toArray(String[]::new);
    new AlertDialog.Builder(this)
        .setTitle("On this device")
        .setItems(
            names,
            (d, i) -> {
              File file = files[i];
              new AlertDialog.Builder(this)
                  .setTitle(names[i])
                  .setMessage("Opening replaces the current scan, including unsaved points.")
                  .setNegativeButton("Cancel", null)
                  .setNeutralButton(
                      "Delete",
                      (a, b) ->
                          new AlertDialog.Builder(this)
                              .setTitle("Delete saved scan?")
                              .setNegativeButton("Cancel", null)
                              .setPositiveButton(
                                  "Delete",
                                  (c, k) -> {
                                    if (file.delete()) {
                                      prefs().edit().remove(file.getName()).apply();
                                      toast("Deleted");
                                    } else toast("Delete failed");
                                  })
                              .show())
                  .setPositiveButton(
                      "Open",
                      (a, b) -> {
                        android.app.ProgressDialog wait =
                            android.app.ProgressDialog.show(this, "Opening", "Reading scan…");
                        io.execute(
                            () -> {
                              try {
                                Cloud.Point[] pts = Cloud.read(file);
                                Cloud loaded = new Cloud();
                                for (Cloud.Point p : pts) loaded.add(p);
                                runOnUiThread(
                                    () -> {
                                      wait.dismiss();
                                      if (isDestroyed()) return;
                                      resetCurrent();
                                      opened = file;
                                      cloud.take(loaded);
                                      coverage(pts);
                                      hud("", cloud.size());
                                      toggleReview();
                                    });
                              } catch (Exception e) {
                                runOnUiThread(wait::dismiss);
                                toast("Read failed: " + e.getMessage());
                              }
                            });
                      })
                  .show();
            })
        .show();
  }

  private android.content.SharedPreferences prefs() {
    return getSharedPreferences("plans", MODE_PRIVATE);
  }

  private void showPlan() {
    ImageView drawing = new ImageView(this);
    Bitmap bitmap = Bitmap.createBitmap(800, 580, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    canvas.drawColor(0xff10191e);
    float s = Math.min(580 / plan.width(), 380 / plan.length()),
        w = s * plan.width() / 2,
        h = s * plan.length() / 2;
    Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    pen.setColor(0xff60dfb8);
    pen.setStrokeWidth(5);
    pen.setStyle(Paint.Style.STROKE);
    canvas.drawRect(400 - w, 290 - h, 400 + w, 290 + h, pen);
    pen.setStyle(Paint.Style.FILL);
    pen.setTextSize(32);
    pen.setTextAlign(Paint.Align.CENTER);
    canvas.drawText(
        String.format(java.util.Locale.US, "%.2f m", plan.width() * plan.scale()),
        400,
        265 - h,
        pen);
    canvas.rotate(-90, 400, 290);
    canvas.drawText(
        String.format(java.util.Locale.US, "%.2f m", plan.length() * plan.scale()),
        400,
        265 - w,
        pen);
    drawing.setImageBitmap(bitmap);
    drawing.setAdjustViewBounds(true);
    new AlertDialog.Builder(this)
        .setTitle("Rectangular estimate")
        .setMessage(plan.label())
        .setView(drawing)
        .setPositiveButton("Close", null)
        .setNeutralButton("Edit", (d, i) -> editPlan())
        .show();
  }

  private void editPlan() {
    if (opened == null) return;
    String key = opened.getName();
    if (plan == null) plan = Plan.estimate(cloud.snapshot());
    String[] defaults =
        prefs()
            .getString(key, plan.width() + "," + plan.length() + "," + plan.uncertainty() + ",1,1")
            .split(",");
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(20), 0, dp(20), 0);
    String[] names = {
      "X span", "Z span", "Uncertainty estimate", "Measured reference in scan", "Tape reference"
    };
    EditText[] fields = new EditText[5];
    for (int i = 0; i < 5; i++) {
      EditText e = fields[i] = new EditText(this);
      e.setInputType(8194);
      e.setText(defaults[i]);
      box.addView(text(names[i] + " (m)", 13));
      box.addView(e);
    }
    ScrollView scroll = new ScrollView(this);
    scroll.addView(box);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Rectangular plan")
            .setMessage(
                "Observed X/Z bounds, sensitive to rotation and gaps. Initial ± uses voxel size and"
                    + " edge spread. Reference 1 / 1 leaves scale unchanged. Applies to plan only.")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .show();
    dialog
        .getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                float[] f = new float[5];
                for (int i = 0; i < 5; i++) {
                  defaults[i] = fields[i].getText().toString().replace(',', '.');
                  f[i] = Float.parseFloat(defaults[i]);
                }
                plan = Plan.edit(f[0], f[1], f[2], f[3], f[4]);
                prefs().edit().putString(key, String.join(",", defaults)).apply();
                showPlan();
                dialog.dismiss();
              } catch (Exception e) {
                toast("Check metres, reference ≥ 0.20 m and ratio 0.8–1.2");
              }
            });
  }

  private void resetCurrent() {
    renderer.stop();
    if (reviewing) toggleReview();
    opened = null;
    plan = null;
    cloud.clear();
    renderer.clearMesh();
    map.setImageDrawable(null);
    gl.queueEvent(renderer::reset);
    scan.setText("Start scan");
    scan.setEnabled(glRunning);
    hud("Start a new scan", 0);
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    buildUi();
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private TextView text(String s, int size) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(0xffe4f1f0);
    return t;
  }

  private Button button(String s, Runnable r) {
    Button b = new Button(this);
    b.setText(s);
    b.setAllCaps(false);
    b.setOnClickListener(v -> r.run());
    return b;
  }

  private void buildUi() {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(0xff10191e);
    root.setPadding(dp(12), dp(8), dp(12), dp(8));
    TextView title = text("RoomScan 3D", 24);
    title.setTypeface(null, Typeface.BOLD);
    root.addView(title);
    root.addView(text("Top view • 12 m square • revisit gaps in green traces", 13));
    status = text("Preparing camera…", 14);
    status.setPadding(0, dp(8), 0, dp(5));
    root.addView(status);
    stats = text("0 points", 16);
    root.addView(stats);
    stage = new FrameLayout(this);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
    gl = new GLSurfaceView(this);
    gl.setEGLContextClientVersion(2);
    gl.setPreserveEGLContextOnPause(true);
    renderer = new ScanRenderer(this, cloud);
    gl.setRenderer(renderer);
    stage.addView(gl, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout row = new LinearLayout(this);
    scan = button("Start scan", this::toggle);
    review = button("Review 3D", this::toggleReview);
    row.addView(scan, new LinearLayout.LayoutParams(0, -2, 1));
    row.addView(review, new LinearLayout.LayoutParams(0, -2, 1));
    root.addView(row);
    map = new ImageView(this);
    stage.addView(map, new FrameLayout.LayoutParams(dp(104), dp(104), Gravity.TOP | Gravity.END));
    finishScan = button("Finish", this::finishCurrent);
    finishScan.setEnabled(false);
    row.addView(finishScan, new LinearLayout.LayoutParams(0, -2, 1));
    LinearLayout tools = new LinearLayout(this);
    root.addView(tools);
    dimensions = button("Plan", this::editPlan);
    dimensions.setEnabled(false);
    for (Button b :
        new Button[] {
          button("Library", this::library), dimensions, button("HEIC", this::importHeic)
        }) tools.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    root.setFitsSystemWindows(true);
    LinearLayout row2 = new LinearLayout(this);
    reset = button("Clear scan", this::clear);
    export = button("Export", this::save);
    row2.addView(reset, new LinearLayout.LayoutParams(0, -2, 1));
    row2.addView(export, new LinearLayout.LayoutParams(0, -2, 1));
    root.addView(row2);
    scan.setEnabled(false);
    review.setEnabled(false);
    export.setEnabled(false);
    setContentView(root);
  }

  int rotation() {
    return getWindowManager().getDefaultDisplay().getRotation();
  }

  void hud(String msg, int n) {
    runOnUiThread(
        () -> {
          if (isFinishing() || isDestroyed()) return;
          dimensions.setEnabled(opened != null);
          finishScan.setEnabled(opened == null && cloud.size() > 0);
          if (!reviewing && glRunning && opened == null)
            status.setText((renderer.scanning ? "Scanning • " : "Ready • ") + msg);
          stats.setText(
              String.format(
                  java.util.Locale.US,
                  "%,d points • 3 cm sampling%s",
                  n,
                  n >= Cloud.LIMIT ? " • limit reached" : ""));
          review.setEnabled(n > 0 || reviewing);
          export.setEnabled(n > 0);
        });
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      if (asked) return;
      asked = true;
      requestPermissions(new String[] {Manifest.permission.CAMERA}, CAMERA);
      return;
    }
    resumeAr();
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == CAMERA) {
      if (granted(results)) resumeAr();
      else status.setText("Camera permission required. Enable in Settings.");
    }
  }

  private void resumeAr() {
    if (glRunning) return;
    try {
      if (session == null) {
        switch (ArCoreApk.getInstance().requestInstall(this, !installedRequested)) {
          case INSTALL_REQUESTED:
            installedRequested = true;
            return;
          case INSTALLED:
            break;
        }
        session = new Session(this);
        if (!session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
          session.close();
          session = null;
          status.setText("ARCore Depth is unavailable on this device.");
          return;
        }
        Config c = new Config(session);
        c.setDepthMode(Config.DepthMode.AUTOMATIC);
        c.setFocusMode(Config.FocusMode.AUTO);
        c.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL);
        session.configure(c);
      }
      session.resume();
      renderer.session = session;
      gl.onResume();
      glRunning = true;
      scan.setEnabled(!reviewing && opened == null);
      if (!reviewing) status.setText("Ready • start scan, then move slowly");
    } catch (Exception e) {
      if (session != null && !glRunning && cloud.size() == 0) {
        renderer.session = null;
        session.close();
        session = null;
        gl.queueEvent(renderer::reset);
      }
      status.setText("Cannot start ARCore: " + e.getClass().getSimpleName());
      scan.setEnabled(false);
    }
  }

  @Override
  protected void onPause() {
    renderer.stop();
    scan.setText(cloud.size() > 0 ? "Resume" : "Start scan");
    if (glRunning) {
      gl.onPause();
      renderer.session = null;
      session.pause();
      glRunning = false;
    }
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    io.shutdown();
    renderer.close();
    if (session != null) {
      renderer.session = null;
      session.close();
      session = null;
    }
    super.onDestroy();
  }

  private void toggle() {
    if (!glRunning || reviewing) return;
    if (opened != null) return;
    if (renderer.scanning) renderer.stop();
    else renderer.start();
    scan.setText(renderer.scanning ? "Pause scan" : "Resume scan");
  }

  private void toggleReview() {
    if (!reviewing) {
      renderer.stop();
      scan.setText(opened == null ? "Resume" : "Finished");
      scan.setEnabled(false);
      reviewing = true;
      orbit = new OrbitView(cloud.snapshot());
      stage.addView(orbit, new FrameLayout.LayoutParams(-1, -1));
      review.setText("Back to camera");
      status.setText("Drag to orbit • pinch or slide two fingers");
    } else {
      stage.removeView(orbit);
      orbit = null;
      reviewing = false;
      scan.setEnabled(glRunning && opened == null);
      if (opened != null) status.setText("Saved scan • Clear to start again");
      review.setText("Review 3D");
    }
  }

  private void clear() {
    new android.app.AlertDialog.Builder(this)
        .setTitle("Clear current scan?")
        .setMessage("Unsaved points will be removed.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Clear",
            (d, w) -> {
              resetCurrent();
            })
        .show();
  }

  private void importHeic() {
    Intent i =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("image/*")
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
    startActivityForResult(i, 12);
  }

  private void save() {
    Mesh.Face[] faces = renderer.faces();
    if (faces.length == 0) {
      exportFile(null);
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle("Local export")
        .setItems(
            new String[] {"PLY • point cloud", "OBJ • " + faces.length + " measured patches"},
            (d, i) -> exportFile(i == 1 ? faces : null))
        .show();
  }

  private void exportFile(Mesh.Face[] faces) {
    pendingMesh = faces;
    pendingExport = cloud.snapshot();
    if (pendingExport.length == 0) return;
    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
    i.setType("application/octet-stream");
    i.putExtra(
        Intent.EXTRA_TITLE,
        "roomscan-" + System.currentTimeMillis() + (faces == null ? ".ply" : ".obj"));
    startActivityForResult(i, EXPORT);
  }

  @Override
  protected void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req == 12 && result == RESULT_OK && data != null) {
      io.execute(
          () -> {
            try (InputStream in = getContentResolver().openInputStream(data.getData())) {
              Spatial spatial = Spatial.read(in);
              Bitmap preview = Stereo.preview(spatial);
              runOnUiThread(
                  () -> {
                    if (isDestroyed()) return;
                    ImageView pair = new ImageView(this);
                    pair.setImageBitmap(preview);
                    pair.setAdjustViewBounds(true);
                    new AlertDialog.Builder(this)
                        .setTitle("Stereo preview • uncalibrated")
                        .setMessage(
                            "Candidate left / right / disparity. Black = no reliable match. No"
                                + " metric fusion.")
                        .setView(pair)
                        .setPositiveButton("Close", null)
                        .show();
                  });
            } catch (Exception e) {
              toast("HEIC: " + e.getMessage());
            }
          });
      return;
    }
    if (req != EXPORT) return;
    Mesh.Face[] faces = pendingMesh;
    pendingMesh = null;
    Cloud.Point[] p = pendingExport;
    pendingExport = null;
    if (result != RESULT_OK || data == null || p == null) return;
    Uri uri = data.getData();
    new Thread(
            () -> {
              try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("No output stream");
                if (faces == null) Cloud.writePly(p, out);
                else Mesh.write(faces, out);
              } catch (Exception e) {
                runOnUiThread(
                    () ->
                        Toast.makeText(this, "Export failed: " + e.getMessage(), Toast.LENGTH_LONG)
                            .show());
                return;
              }
              toast("Export complete");
            })
        .start();
  }

  private final class OrbitView extends View {
    final Cloud.Point[] pts;
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final float cx, cy, cz, extent;
    float yaw = .3f, pitch = .2f, zoom = 1, lastX, lastY, panX, panY;
    final ScaleGestureDetector scale;

    OrbitView(Cloud.Point[] p) {
      super(MainActivity.this);
      pts = p;
      float minX = Float.POSITIVE_INFINITY,
          minY = minX,
          minZ = minX,
          maxX = Float.NEGATIVE_INFINITY,
          maxY = maxX,
          maxZ = maxX;
      for (Cloud.Point a : p) {
        minX = Math.min(minX, a.x());
        minY = Math.min(minY, a.y());
        minZ = Math.min(minZ, a.z());
        maxX = Math.max(maxX, a.x());
        maxY = Math.max(maxY, a.y());
        maxZ = Math.max(maxZ, a.z());
      }
      cx = p.length == 0 ? 0 : (minX + maxX) / 2;
      cy = p.length == 0 ? 0 : (minY + maxY) / 2;
      cz = p.length == 0 ? 0 : (minZ + maxZ) / 2;
      extent =
          p.length == 0
              ? 1
              : Math.max(.1f, Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ)));
      scale =
          new ScaleGestureDetector(
              MainActivity.this,
              new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                  zoom = Math.max(.25f, Math.min(8f, zoom * d.getScaleFactor()));
                  invalidate();
                  return true;
                }
              });
      setContentDescription("Interactive room point cloud");
    }

    @Override
    protected void onDraw(Canvas c) {
      c.drawColor(0xff0d171d);
      float co = (float) Math.cos(yaw),
          si = (float) Math.sin(yaw),
          cp = (float) Math.cos(pitch),
          sp = (float) Math.sin(pitch),
          s = Math.min(getWidth(), getHeight()) * .78f / extent * zoom;
      paint.setStrokeWidth(dp(2));
      int step = Math.max(1, pts.length / 45000);
      for (int i = 0; i < pts.length; i += step) {
        Cloud.Point p = pts[i];
        float x = p.x() - cx, y = p.y() - cy, z = p.z() - cz;
        float xx = co * x - si * z, zz = si * x + co * z, yy = cp * y - sp * zz;
        paint.setColor(0xff000000 | p.color());
        c.drawPoint(getWidth() / 2f + panX + s * xx, getHeight() / 2f + panY - s * yy, paint);
      }
      paint.setColor(0xffd6e9e8);
      paint.setTextSize(dp(12));
      c.drawText("RGB where available • teal = confidence", dp(12), dp(22), paint);
    }

    @Override
    public boolean performClick() {
      super.performClick();
      return true;
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
      if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
      scale.onTouchEvent(e);
      if (e.getActionMasked() == MotionEvent.ACTION_DOWN
          || e.getActionMasked() == MotionEvent.ACTION_POINTER_UP) {
        lastX = e.getX();
        lastY = e.getY();
      } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
        if (e.getPointerCount() == 2) {
          panX += e.getX() - lastX;
          panY += e.getY() - lastY;
          invalidate();
        } else if (!scale.isInProgress() && e.getPointerCount() == 1) {
          yaw += (e.getX() - lastX) * .008f;
          pitch = Math.max(-1.55f, Math.min(1.55f, pitch + (e.getY() - lastY) * .008f));
          invalidate();
        }
        lastX = e.getX();
        lastY = e.getY();
      }
      return true;
    }
  }
}
