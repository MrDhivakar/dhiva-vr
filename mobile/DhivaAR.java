package com.sudhakaran.skvision;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Camera;
import com.google.ar.core.Config;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Pose;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** ARCore behind a transparent WebView: draws the camera and streams the phone's pose to the page. */
public class DhivaAR implements GLSurfaceView.Renderer {
    private final Activity activity;
    private final WebView web;
    private Session session;
    private GLSurfaceView view;
    private boolean installAsked = false;
    private final AtomicBoolean poseBusy = new AtomicBoolean(false);
    private final AtomicBoolean imageBusy = new AtomicBoolean(false);

    private int program, camTex, fbo, fboTex, width, height, smallW, smallH;
    private long lastImage = 0;
    private ByteBuffer pixels;
    private final FloatBuffer quad = floats(new float[]{-1, -1, 1, -1, -1, 1, 1, 1});
    private final FloatBuffer uv = floats(new float[8]);
    private final FloatBuffer uvFlipped = floats(new float[8]);

    DhivaAR(Activity activity, WebView web) { this.activity = activity; this.web = web; }

    private static FloatBuffer floats(float[] v) {
        FloatBuffer b = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(v).position(0);
        return b;
    }

    private void js(final String code) {
        web.post(() -> web.evaluateJavascript(code, null));
    }

    private void fail(String message) {
        js("window.__arError && __arError('" + message.replaceAll("[^A-Za-z0-9 .,:_-]", " ") + "')");
    }

    @JavascriptInterface
    public void start() { activity.runOnUiThread(this::startOnUi); }

    @JavascriptInterface
    public void stop() { activity.runOnUiThread(this::stopOnUi); }

    private void startOnUi() {
        if (session != null) return;
        try {
            if (ArCoreApk.getInstance().requestInstall(activity, !installAsked) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installAsked = true;
                fail("Install Google Play Services for AR, then tap Real VR again");
                return;
            }
            session = new Session(activity);
            Config config = new Config(session);
            config.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
            config.setFocusMode(Config.FocusMode.AUTO);
            session.configure(config);
            session.resume();
        } catch (Throwable e) {
            if (session != null) session.close();
            session = null;
            fail("ARCore could not start: " + e.getClass().getSimpleName());
            return;
        }
        view = new GLSurfaceView(activity);
        view.setEGLContextClientVersion(2);
        view.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        view.setRenderer(this);
        ViewGroup parent = (ViewGroup) web.getParent();
        parent.addView(view, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setBackgroundColor(Color.TRANSPARENT);
        poseBusy.set(false);
        imageBusy.set(false);
        js("window.__arStarted && __arStarted()");
    }

    private void stopOnUi() {
        if (view != null) {
            view.onPause();
            ((ViewGroup) view.getParent()).removeView(view);
            view = null;
        }
        if (session != null) {
            session.pause();
            session.close();
            session = null;
        }
        web.setBackgroundColor(Color.BLACK);
        js("window.__arStopped && __arStopped()");
    }

    void onPause() {
        if (session != null) { view.onPause(); session.pause(); }
    }

    void onResume() {
        if (session == null) return;
        try { session.resume(); view.onResume(); } catch (Throwable e) { stopOnUi(); }
    }

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER,
            "attribute vec2 p; attribute vec2 t; varying vec2 v; void main(){ v = t; gl_Position = vec4(p, 0.0, 1.0); }"));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER,
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES s; varying vec2 v; void main(){ gl_FragColor = texture2D(s, v); }"));
        GLES20.glBindAttribLocation(program, 0, "p");
        GLES20.glBindAttribLocation(program, 1, "t");
        GLES20.glLinkProgram(program);
        int[] ids = new int[2];
        GLES20.glGenTextures(2, ids, 0);
        camTex = ids[0];
        fboTex = ids[1];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        int[] f = new int[1];
        GLES20.glGenFramebuffers(1, f, 0);
        fbo = f[0];
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int w, int h) {
        width = w;
        height = h;
        int longest = Math.max(w, h);
        smallW = Math.max(1, 384 * w / longest);
        smallH = Math.max(1, 384 * h / longest);
        pixels = ByteBuffer.allocateDirect(smallW * smallH * 4).order(ByteOrder.nativeOrder());
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, smallW, smallH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    private void draw(FloatBuffer coords, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 0, coords);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glEnableVertexAttribArray(1);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        Session s = session;
        if (s == null) return;
        try {
            s.setDisplayGeometry(activity.getWindowManager().getDefaultDisplay().getRotation(), width, height);
            s.setCameraTextureName(camTex);
            Frame frame = s.update();
            quad.position(0);
            uv.position(0);
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, uv);
            quad.position(0);
            uv.position(0);
            draw(uv, width, height);

            Camera cam = frame.getCamera();
            if (cam.getTrackingState() == TrackingState.TRACKING && poseBusy.compareAndSet(false, true)) {
                Pose p = cam.getDisplayOrientedPose();
                float[] proj = new float[16];
                cam.getProjectionMatrix(proj, 0, 0.05f, 50f);
                final String code = String.format(Locale.US, "window.__arPose && __arPose(%.4f,%.4f,%.4f,%.5f,%.5f,%.5f,%.5f,%.5f)",
                    p.tx(), p.ty(), p.tz(), p.qx(), p.qy(), p.qz(), p.qw(), proj[5]);
                web.post(() -> web.evaluateJavascript(code, v -> poseBusy.set(false)));
            }

            long now = System.currentTimeMillis();
            if (now - lastImage >= 66 && imageBusy.compareAndSet(false, true)) {
                lastImage = now;
                // same picture, small and upside down, so glReadPixels returns it top row first
                for (int i = 0; i < 4; i++) {
                    int src = i ^ 2;
                    uvFlipped.put(i * 2, uv.get(src * 2));
                    uvFlipped.put(i * 2 + 1, uv.get(src * 2 + 1));
                }
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
                draw(uvFlipped, smallW, smallH);
                pixels.position(0);
                GLES20.glReadPixels(0, 0, smallW, smallH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
                Bitmap bmp = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888);
                pixels.position(0);
                bmp.copyPixelsFromBuffer(pixels);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 70, out);
                bmp.recycle();
                final String code = "window.__arImage && __arImage('" + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP) + "')";
                web.post(() -> web.evaluateJavascript(code, v -> imageBusy.set(false)));
            }
        } catch (Throwable e) {
            // a frame can fail while the session is pausing or closing; the next one will draw
        }
    }
}
