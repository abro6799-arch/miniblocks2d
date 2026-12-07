package com.example.miniblocks;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

public class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    static final int H = 128, CW = 16;
    // 0 air,1 grass,2 dirt,3 stone,4 wood,5 leaves,6 coal,7 iron,8 sand,9 bedrock
    static final int[] COL = {0, 0xFF5FA83A, 0xFF8B5A2B, 0xFF7D7D7D, 0xFF6B4A1F,
            0xFF2F7D32, 0xFF2B2B2B, 0xFFC9A27A, 0xFFD9D3C7, 0xFF111111};

    final HashMap<Integer, byte[]> chunks = new HashMap<>();
    final HashMap<Integer, HashMap<Integer, Byte>> mods = new HashMap<>();
    final HashMap<Integer, Integer> hc = new HashMap<>();
    final int[] inv = new int[9];
    int seed, sel = 2;
    volatile boolean placeMode = false;

    float px, py, vx, vy;
    boolean ground;
    volatile boolean kl, kr, kj;

    int w, h;
    float ts;
    RectF bl = new RectF(), br = new RectF(), bj = new RectF(), bm = new RectF();
    final RectF[] slots = new RectF[9];

    final Paint p = new Paint();
    final ConcurrentLinkedQueue<float[]> taps = new ConcurrentLinkedQueue<>();
    long lastTile = Long.MIN_VALUE;

    Thread thread;
    volatile boolean running;
    final SharedPreferences prefs;

    public GameView(Context ctx) {
        super(ctx);
        getHolder().addCallback(this);
        prefs = ctx.getSharedPreferences("miniblocks", Context.MODE_PRIVATE);
        for (int i = 0; i < 9; i++) slots[i] = new RectF();
        load();
        if (py == 0) py = height((int) Math.floor(px)) - 3;
        p.setAntiAlias(false);
    }

    // ------------------------------------------------ save / load
    void load() {
        seed = prefs.getInt("seed", (int) (System.nanoTime() & 0x7fffffff));
        px = prefs.getFloat("px", 0.5f);
        py = prefs.getFloat("py", 0f);
        sel = prefs.getInt("sel", 2);
        inv[2] = 20;
        String is = prefs.getString("inv", null);
        if (is != null) {
            String[] a = is.split(",");
            for (int i = 0; i < a.length && i < 9; i++) inv[i] = Integer.parseInt(a[i]);
        }
        String ms = prefs.getString("mods", "");
        if (!ms.isEmpty()) {
            for (String e : ms.split(";")) {
                String[] a = e.split(",");
                if (a.length == 3) putMod(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Byte.parseByte(a[2]));
            }
        }
    }

    void save() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, HashMap<Integer, Byte>> ce : mods.entrySet())
            for (Map.Entry<Integer, Byte> e : ce.getValue().entrySet()) {
                int x = ce.getKey() * CW + (e.getKey() % CW);
                int y = e.getKey() / CW;
                sb.append(x).append(',').append(y).append(',').append(e.getValue()).append(';');
            }
        StringBuilder is = new StringBuilder();
        for (int i = 0; i < 9; i++) is.append(i > 0 ? "," : "").append(inv[i]);
        prefs.edit().putInt("seed", seed).putFloat("px", px).putFloat("py", py)
                .putInt("sel", sel).putString("inv", is.toString())
                .putString("mods", sb.toString()).apply();
    }

    void putMod(int x, int y, byte v) {
        int cx = Math.floorDiv(x, CW);
        mods.computeIfAbsent(cx, k -> new HashMap<>()).put(y * CW + (x - cx * CW), v);
    }

    // ------------------------------------------------ noise / generation
    double hash(int x, int y) {
        int hh = x * 374761393 + y * 668265263 + seed;
        hh = (hh ^ (hh >>> 13)) * 1274126177;
        hh ^= hh >>> 16;
        return (hh & 0xffffffffL) / 4294967296.0;
    }

    double n2(double x, double y) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        double xf = x - xi, yf = y - yi;
        double u = xf * xf * (3 - 2 * xf), v = yf * yf * (3 - 2 * yf);
        double a = hash(xi, yi), b = hash(xi + 1, yi), c = hash(xi, yi + 1), d = hash(xi + 1, yi + 1);
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
    }

    int height(int x) {
        Integer c = hc.get(x);
        if (c != null) return c;
        int v = (int) Math.floor(48 + (n2(x / 48.0, 0) - .5) * 30
                + (n2(x / 16.0 + 100, 0) - .5) * 10 + (n2(x / 6.0 + 50, 0) - .5) * 3);
        hc.put(x, v);
        return v;
    }

    boolean isTree(int x) {
        final double T = .12;
        return hash(x, 31337) < T && hash(x - 1, 31337) >= T
                && hash(x - 2, 31337) >= T && hash(x - 3, 31337) >= T;
    }

    int gen(int x, int y) {
        if (y >= H - 1) return 9;
        int hh = height(x);
        if (y < hh) {
            if (y >= hh - 7) {
                for (int tx = x - 2; tx <= x + 2; tx++) {
                    if (isTree(tx)) {
                        int th = height(tx);
                        if (tx == x && y >= th - 4) return 4;
                        if (y >= th - 6 && y <= th - 4 && !(Math.abs(x - tx) == 2 && y == th - 6)) return 5;
                    }
                }
            }
            return 0;
        }
        if (y == hh) return 1;
        if (y < hh + 4) return 2;
        if (y > hh + 6 && n2(x / 9.0, y / 9.0 + 200) > .68) return 0;
        double r = hash(x, y + 5000);
        if (r > .995) return 7;
        if (r > .982) return 6;
        return 3;
    }

    byte[] chunk(int cx) {
        byte[] c = chunks.get(cx);
        if (c != null) return c;
        c = new byte[CW * H];
        for (int lx = 0; lx < CW; lx++)
            for (int y = 0; y < H; y++) c[y * CW + lx] = (byte) gen(cx * CW + lx, y);
        HashMap<Integer, Byte> m = mods.get(cx);
        if (m != null) for (Map.Entry<Integer, Byte> e : m.entrySet()) c[e.getKey()] = e.getValue();
        chunks.put(cx, c);
        if (chunks.size() > 80) {
            int far = cx, best = -1;
            for (int k : chunks.keySet()) if (Math.abs(k - cx) > best) { best = Math.abs(k - cx); far = k; }
            chunks.remove(far);
        }
        return c;
    }

    int get(int x, int y) {
        if (y < 0) return 0;
        if (y >= H) return 9;
        int cx = Math.floorDiv(x, CW);
        return chunk(cx)[y * CW + (x - cx * CW)];
    }

    void set(int x, int y, int v) {
        int cx = Math.floorDiv(x, CW);
        chunk(cx)[y * CW + (x - cx * CW)] = (byte) v;
        putMod(x, y, (byte) v);
    }

    // ------------------------------------------------ physics
    boolean collides(float x, float y) {
        int x0 = (int) Math.floor(x - .3f), x1 = (int) Math.floor(x + .3f - 1e-4f);
        int y0 = (int) Math.floor(y - 1.8f), y1 = (int) Math.floor(y - 1e-4f);
        for (int a = x0; a <= x1; a++)
            for (int b = y0; b <= y1; b++) if (get(a, b) > 0) return true;
        return false;
    }

    void update(float dt) {
        // world taps
        float[] t;
        while ((t = taps.poll()) != null) worldTap(t[0], t[1], t[2] > 0);

        vx = ((kr ? 1 : 0) - (kl ? 1 : 0)) * 5f;
        if (kj && ground) { vy = -9.5f; ground = false; }
        vy = Math.min(vy + 28f * dt, 25f);

        float nx = px + vx * dt;
        if (!collides(nx, py)) px = nx;
        else if (ground && vx != 0 && !collides(nx, py - 1.01f)) { px = nx; py -= 1.01f; }

        float ny = py + vy * dt;
        ground = false;
        if (!collides(px, ny)) py = ny;
        else {
            if (vy > 0) { py = (float) Math.floor(ny); ground = true; }
            else py = (float) Math.floor(ny - 1.8f) + 1f + 1.8f;
            vy = 0;
        }
        if (py > H + 10) { py = height((int) Math.floor(px)) - 3; vy = 0; }
    }

    void worldTap(float sx, float sy, boolean fresh) {
        int tx = (int) Math.floor((sx - w / 2f) / ts + px);
        int ty = (int) Math.floor((sy - h / 2f) / ts + py - .9f);
        long key = ((long) tx << 32) | (ty & 0xffffffffL);
        if (fresh) lastTile = Long.MIN_VALUE;
        if (key == lastTile) return;
        lastTile = key;
        float dx = tx + .5f - px, dy = ty + .5f - (py - .9f);
        if (dx * dx + dy * dy > 36) return;
        int b = get(tx, ty);
        if (!placeMode) {
            if (b > 0 && b != 9) {
                set(tx, ty, 0);
                inv[b == 1 ? 2 : b]++;
            }
        } else if (b == 0 && inv[sel] > 0) {
            boolean overlap = tx + 1 > px - .3f && tx < px + .3f && ty + 1 > py - 1.8f && ty < py;
            if (!overlap) { set(tx, ty, sel); inv[sel]--; }
        }
    }

    // ------------------------------------------------ input
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked(), ai = e.getActionIndex();
        boolean l = false, r = false, j = false;
        if (a != MotionEvent.ACTION_CANCEL) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP) && i == ai) continue;
                float x = e.getX(i), y = e.getY(i);
                boolean fresh = (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN) && i == ai;
                boolean move = a == MotionEvent.ACTION_MOVE;
                if (bl.contains(x, y)) l = true;
                else if (br.contains(x, y)) r = true;
                else if (bj.contains(x, y)) j = true;
                else if (bm.contains(x, y)) { if (fresh) placeMode = !placeMode; }
                else {
                    int s = slotAt(x, y);
                    if (s > 0) { if (fresh) { sel = s; placeMode = true; } }
                    else if (fresh || move) taps.add(new float[]{x, y, fresh ? 1 : 0});
                }
            }
        }
        kl = l; kr = r; kj = j;
        return true;
    }

    int slotAt(float x, float y) {
        for (int i = 1; i <= 8; i++) if (slots[i].contains(x, y)) return i;
        return 0;
    }

    // ------------------------------------------------ rendering
    void render(Canvas c) {
        c.drawColor(0xFF8CC8FF);
        float cx = px, cy = py - .9f;
        int x0 = (int) Math.floor(cx - w / 2f / ts) - 1, x1 = (int) Math.ceil(cx + w / 2f / ts) + 1;
        int y0 = Math.max(0, (int) Math.floor(cy - h / 2f / ts) - 1);
        int y1 = Math.min(H, (int) Math.ceil(cy + h / 2f / ts) + 1);
        for (int x = x0; x <= x1; x++) {
            float sx = (x - cx) * ts + w / 2f;
            int hh = height(x);
            for (int y = y0; y <= y1; y++) {
                int b = get(x, y);
                if (b == 0) continue;
                float sy = (y - cy) * ts + h / 2f;
                p.setColor(COL[b]);
                c.drawRect(sx, sy, sx + ts + 1, sy + ts + 1, p);
                if (b == 6 || b == 7) {
                    p.setColor(b == 6 ? 0xFF000000 : 0xFFE8B48A);
                    c.drawRect(sx + ts * .2f, sy + ts * .25f, sx + ts * .4f, sy + ts * .45f, p);
                    c.drawRect(sx + ts * .6f, sy + ts * .55f, sx + ts * .8f, sy + ts * .75f, p);
                }
                int d = y - hh - 2;
                if (d > 0) {
                    p.setColor(Color.argb((int) (Math.min(.7f, d / 70f) * 255), 0, 0, 0));
                    c.drawRect(sx, sy, sx + ts + 1, sy + ts + 1, p);
                }
            }
        }
        // player
        float sx = w / 2f - .3f * ts, sy = h / 2f - .9f * ts;
        p.setColor(0xFF2A6FD6);
        c.drawRect(sx, sy + .6f * ts, sx + .6f * ts, sy + 1.8f * ts, p);
        p.setColor(0xFFF1C27D);
        c.drawRect(sx, sy, sx + .6f * ts, sy + .6f * ts, p);
        p.setColor(0xFF000000);
        float ex = sx + (kl ? .1f : .35f) * ts;
        c.drawRect(ex, sy + .2f * ts, ex + .12f * ts, sy + .32f * ts, p);

        // buttons
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(ts * .7f);
        btn(c, bl, "<", kl);
        btn(c, br, ">", kr);
        btn(c, bj, "^", kj);
        p.setTextSize(ts * .4f);
        btn(c, bm, placeMode ? "PLACE" : "MINE", false);

        // hotbar
        p.setTextSize(ts * .35f);
        for (int i = 1; i <= 8; i++) {
            RectF s = slots[i];
            p.setColor(0x66000000);
            c.drawRect(s, p);
            p.setColor(COL[i]);
            c.drawRect(s.left + 8, s.top + 8, s.right - 8, s.bottom - 8, p);
            p.setColor(i == sel ? 0xFFFFE14D : 0x88FFFFFF);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(i == sel ? 6 : 3);
            c.drawRect(s, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            c.drawText(String.valueOf(inv[i]), s.right - ts * .25f, s.bottom - 4, p);
        }
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(ts * .35f);
        p.setColor(Color.WHITE);
        c.drawText("X " + (int) Math.floor(px) + "  Y " + (int) (H - py), 12, ts * .5f, p);
    }

    void btn(Canvas c, RectF r, String t, boolean on) {
        p.setColor(on ? 0x88FFFFFF : 0x44FFFFFF);
        c.drawRoundRect(r, 16, 16, p);
        p.setColor(Color.WHITE);
        c.drawText(t, r.centerX(), r.centerY() + p.getTextSize() * .35f, p);
    }

    // ------------------------------------------------ lifecycle
    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        running = true;
        thread = new Thread(this);
        thread.start();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int f, int width, int height) {
        w = width; h = height;
        ts = Math.round(h / 10f);
        float bs = h * .2f, m = h * .03f;
        bl.set(m, h - bs - m, m + bs, h - m);
        br.set(m * 2 + bs, h - bs - m, m * 2 + bs * 2, h - m);
        bj.set(w - bs - m, h - bs - m, w - m, h - m);
        bm.set(w - bs * 1.4f - m, m, w - m, m + bs * .5f);
        float s = h * .11f, gap = h * .01f, total = 8 * s + 7 * gap, x = (w - total) / 2f;
        for (int i = 1; i <= 8; i++) {
            slots[i].set(x, h - s - m, x + s, h - m);
            x += s + gap;
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        running = false;
        try { thread.join(); } catch (InterruptedException ignored) { }
        save();
    }

    @Override
    public void run() {
        long last = System.nanoTime(), lastSave = last;
        while (running) {
            long now = System.nanoTime();
            float dt = Math.min(.05f, (now - last) / 1e9f);
            last = now;
            if (w > 0) {
                update(dt);
                Canvas c = getHolder().lockCanvas();
                if (c != null) {
                    try { render(c); } finally { getHolder().unlockCanvasAndPost(c); }
                }
            }
            if (now - lastSave > 5_000_000_000L) { save(); lastSave = now; }
            try { Thread.sleep(8); } catch (InterruptedException ignored) { }
        }
    }
}
