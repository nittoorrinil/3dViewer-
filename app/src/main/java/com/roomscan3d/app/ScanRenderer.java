package com.roomscan3d.app;

import android.media.Image;
import android.opengl.*;
import com.google.ar.core.*;
import com.google.ar.core.exceptions.NotYetAvailableException;
import java.nio.*;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

final class ScanRenderer implements GLSurfaceView.Renderer {
  final MainActivity ui;
  final Cloud cloud;
  volatile Session session;
  volatile boolean scanning;
  private int width = 1, height = 1, tex, background, pointProgram;
  private long lastDepth = -1, lastFrame = -1, lastHud = 0;
  private Session boundSession;
  private final FloatBuffer quad = buffer(new float[] {-1, -1, 1, -1, -1, 1, 1, 1});
  private final FloatBuffer uv = buffer(new float[8]);
  private final FloatBuffer vertices = buffer(new float[Cloud.LIMIT * 3]);
  private final java.util.concurrent.ExecutorService worker =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  private volatile boolean busy;
  private volatile int generation;
  private volatile Cloud.Point[] ready;
  private Anchor origin;
  private final Mesh mesh = new Mesh();

  synchronized Mesh.Face[] faces() {
    return mesh.faces.toArray(new Mesh.Face[0]);
  }

  synchronized void clearMesh() {
    mesh.faces.clear();
    mesh.observed = 0;
  }

  private final float[] model = new float[16], relative = new float[16];
  private String depthStatus = "Awaiting depth";

  void close() {
    worker.shutdown();
  }

  synchronized void stop() {
    scanning = false;
    generation++;
  }

  synchronized void start() {
    scanning = true;
  }

  private static Pixels pixels(Image.Plane p) {
    return new Pixels(
        p.getBuffer().order(ByteOrder.LITTLE_ENDIAN), p.getRowStride(), p.getPixelStride());
  }

  private int count;
  private final float[] view = new float[16], proj = new float[16], mvp = new float[16];

  ScanRenderer(MainActivity ui, Cloud cloud) {
    this.ui = ui;
    this.cloud = cloud;
  }

  static FloatBuffer buffer(float[] a) {
    FloatBuffer b =
        ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    b.put(a).position(0);
    return b;
  }

  static int shader(int type, String source) {
    int s = GLES20.glCreateShader(type);
    GLES20.glShaderSource(s, source);
    GLES20.glCompileShader(s);
    int[] ok = new int[1];
    GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
    if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(s));
    return s;
  }

  static int program(String v, String f) {
    int p = GLES20.glCreateProgram(),
        vs = shader(GLES20.GL_VERTEX_SHADER, v),
        fs = shader(GLES20.GL_FRAGMENT_SHADER, f);
    GLES20.glAttachShader(p, vs);
    GLES20.glAttachShader(p, fs);
    GLES20.glLinkProgram(p);
    int[] ok = new int[1];
    GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
    GLES20.glDeleteShader(vs);
    GLES20.glDeleteShader(fs);
    if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(p));
    return p;
  }

  @Override
  public void onSurfaceCreated(GL10 gl, EGLConfig c) {
    GLES20.glClearColor(.05f, .08f, .10f, 1);
    int[] t = new int[1];
    GLES20.glGenTextures(1, t, 0);
    tex = t[0];
    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
    GLES20.glTexParameteri(
        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
    GLES20.glTexParameteri(
        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
    GLES20.glTexParameteri(
        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
    GLES20.glTexParameteri(
        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    background =
        program(
            "attribute vec2 p; attribute vec2 t; varying vec2 uv; void"
                + " main(){gl_Position=vec4(p,0.,1.);uv=t;}",
            "#extension GL_OES_EGL_image_external : require\n"
                + "precision mediump float; varying vec2 uv; uniform samplerExternalOES camera;"
                + " void main(){gl_FragColor=texture2D(camera,uv);}");
    pointProgram =
        program(
            "attribute vec3 p; uniform mat4 mvp; void"
                + " main(){gl_Position=mvp*vec4(p,1.);gl_PointSize=4.;}",
            "precision mediump float; void main(){gl_FragColor=vec4(.24,.95,.73,.85);}");
    boundSession = null;
  }

  @Override
  public void onSurfaceChanged(GL10 gl, int w, int h) {
    width = w;
    height = h;
    GLES20.glViewport(0, 0, w, h);
  }

  @Override
  public void onDrawFrame(GL10 gl) {
    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
    Session s = session;
    if (s == null) return;
    try {
      if (boundSession != s) {
        s.setCameraTextureName(tex);
        boundSession = s;

        lastFrame = -1;
      }
      s.setDisplayGeometry(ui.rotation(), width, height);
      Frame f = s.update();
      Camera camera = f.getCamera();
      if (f.getTimestamp() != 0) drawBackground(f);
      boolean tracking = camera.getTrackingState() == TrackingState.TRACKING;
      String msg =
          tracking
              ? "Move slowly • aim at surfaces"
              : "Tracking limited • move gently in good light";
      if (origin != null && origin.getTrackingState() != TrackingState.TRACKING) {
        tracking = false;
        msg = "Anchor lost • revisit start";
      }
      if (scanning && tracking && !busy && f.getTimestamp() - lastFrame > 150_000_000L) {
        lastFrame = f.getTimestamp();
        try (Image depth = f.acquireRawDepthImage16Bits();
            Image conf = f.acquireRawDepthConfidenceImage()) {
          if (depth.getTimestamp() > 0
              && depth.getTimestamp() > lastDepth
              && conf.getTimestamp() == depth.getTimestamp()) {
            if (origin == null)
              origin = s.createAnchor(Pose.makeTranslation(camera.getPose().getTranslation()));
            lastDepth = depth.getTimestamp();
            if (origin.getTrackingState() == TrackingState.TRACKING)
              integrate(f, camera, depth, conf);
          } else if (f.getTimestamp() - lastDepth > 1000000000L)
            depthStatus = "Move sideways for new depth";
        } catch (NotYetAvailableException ignored) {
          depthStatus = "Waiting for depth • move sideways";
        }
      }
      Cloud.Point[] update = ready;
      if (update != null) {
        ready = null;
        vertices.clear();
        for (Cloud.Point p : update) vertices.put(p.x()).put(p.y()).put(p.z());
        count = update.length;
      }
      if (tracking && origin != null) {
        camera.getViewMatrix(view, 0);
        camera.getProjectionMatrix(proj, 0, .1f, 30f);
        origin.getPose().toMatrix(model, 0);
        Matrix.multiplyMM(relative, 0, view, 0, model, 0);
        Matrix.multiplyMM(mvp, 0, proj, 0, relative, 0);
        drawPoints();
      }
      long now = System.currentTimeMillis();
      if (now - lastHud > 350) {
        lastHud = now;
        ui.hud(
            tracking
                ? "Tracking • "
                    + depthStatus
                    + " • "
                    + s.getAllTrackables(Plane.class).stream()
                        .filter(
                            p ->
                                p.getTrackingState() == TrackingState.TRACKING
                                    && p.getSubsumedBy() == null)
                        .count()
                    + " planes"
                : msg,
            cloud.size());
      }
    } catch (Exception e) {
      long now = System.currentTimeMillis();
      if (now - lastHud > 1500) {
        lastHud = now;
        ui.hud("AR error: " + e.getClass().getSimpleName(), cloud.size());
      }
    }
  }

  void reset() {
    if (origin != null) origin.detach();
    origin = null;
    lastDepth = lastFrame = -1;
    ready = null;
    count = 0;
    depthStatus = "Awaiting depth";
  }

  private void integrate(Frame f, Camera camera, Image depth, Image conf) {
    int epoch = generation;
    if (!scanning) return;
    int w = depth.getWidth(), h = depth.getHeight();
    if (conf.getWidth() != w || conf.getHeight() != h) return;
    CameraIntrinsics in = camera.getTextureIntrinsics();
    int[] dim = in.getImageDimensions();
    float[] fl = in.getFocalLength(), pp = in.getPrincipalPoint();
    float sx = (float) w / dim[0], sy = (float) h / dim[1];
    float fx = fl[0] * sx, fy = fl[1] * sy, cx = pp[0] * sx, cy = pp[1] * sy;

    Pixels d = pixels(depth.getPlanes()[0]), q = pixels(conf.getPlanes()[0]);
    Pose pose = origin.getPose().inverse().compose(camera.getPose());
    java.util.ArrayList<Cloud.Point> samples = new java.util.ArrayList<>();
    if ((long) w * h > 1048576) return;
    int columns = (w + 1) / 2;
    Cloud.Point[] grid = new Cloud.Point[columns * ((h + 1) / 2)];
    Image image = null;
    try {
      Pixels[] yuv = null;
      float[] axes = new float[6];
      try {
        image = f.acquireCameraImage();
        if (image.getTimestamp() == f.getTimestamp()) {
          f.transformCoordinates2d(
              Coordinates2d.TEXTURE_NORMALIZED,
              new float[] {0, 0, 1, 0, 0, 1},
              Coordinates2d.IMAGE_PIXELS,
              axes);
          Image.Plane[] planes = image.getPlanes();
          yuv = new Pixels[] {pixels(planes[0]), pixels(planes[1]), pixels(planes[2])};
        }
      } catch (NotYetAvailableException | RuntimeException ignored) {
      }
      for (int y = 0; y < h; y += 2)
        for (int x = 0; x < w; x += 2) {
          int confidence = q.at(x, y);
          float z = d.mm(x, y) * .001f;
          if (confidence < 140 || z < .35f || z > 5f) continue;
          float[] world = pose.transformPoint(Cloud.unproject(x, y, z, fx, fy, cx, cy));
          int rgb = -1;
          if (yuv != null) {
            float u = (float) x / w, v = (float) y / h;
            int a = Math.round(axes[0] + u * (axes[2] - axes[0]) + v * (axes[4] - axes[0]));
            int b = Math.round(axes[1] + u * (axes[3] - axes[1]) + v * (axes[5] - axes[1]));
            if (a >= 0 && b >= 0 && a < image.getWidth() && b < image.getHeight())
              rgb = Pixels.rgb(yuv[0].at(a, b), yuv[1].at(a / 2, b / 2), yuv[2].at(a / 2, b / 2));
          }
          samples.add(
              grid[y / 2 * columns + x / 2] =
                  new Cloud.Point(world[0], world[1], world[2], confidence, rgb));
        }
      depthStatus =
          samples.isEmpty() ? "Weak depth • add texture" : samples.size() + " depth samples";
    } finally {
      if (image != null) image.close();
    }
    if (samples.isEmpty()) return;
    busy = true;
    worker.execute(
        () -> {
          try {
            synchronized (this) {
              if (epoch != generation) return;
              for (Cloud.Point p : samples) cloud.add(p);
              mesh.append(grid, columns);
            }
            Cloud.Point[] pts = cloud.snapshot();
            synchronized (this) {
              if (epoch == generation) {
                ready = pts;
                ui.coverage(pts);
              }
            }
          } finally {
            busy = false;
          }
        });
  }

  private void drawBackground(Frame f) {
    quad.position(0);
    uv.position(0);
    f.transformCoordinates2d(
        Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
        quad,
        Coordinates2d.TEXTURE_NORMALIZED,
        uv);
    quad.position(0);
    uv.position(0);
    GLES20.glDisable(GLES20.GL_DEPTH_TEST);
    GLES20.glDepthMask(false);
    GLES20.glUseProgram(background);
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
    GLES20.glUniform1i(GLES20.glGetUniformLocation(background, "camera"), 0);
    int p = GLES20.glGetAttribLocation(background, "p"),
        t = GLES20.glGetAttribLocation(background, "t");
    GLES20.glEnableVertexAttribArray(p);
    GLES20.glEnableVertexAttribArray(t);
    GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, quad);
    GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 0, uv);
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    GLES20.glDisableVertexAttribArray(p);
    GLES20.glDisableVertexAttribArray(t);
    GLES20.glDepthMask(true);
  }

  private void drawPoints() {
    if (count == 0) return;
    GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    GLES20.glUseProgram(pointProgram);
    GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pointProgram, "mvp"), 1, false, mvp, 0);
    int p = GLES20.glGetAttribLocation(pointProgram, "p");
    vertices.position(0);
    GLES20.glEnableVertexAttribArray(p);
    GLES20.glVertexAttribPointer(p, 3, GLES20.GL_FLOAT, false, 0, vertices);
    GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count);
    GLES20.glDisableVertexAttribArray(p);
  }
}
