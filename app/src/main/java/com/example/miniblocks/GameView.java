package com.example.miniblocks;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;

public class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    static final int H = 128, CW = 16, NB = 12;
    // 0 air,1 grass,2 dirt,3 stone,4 wood,5 leaves,6 coal,7 iron,8 sand,9 bedrock,10 planks,11 cobble
    static final float[] TIME = {0, .5f, .4f, 1.2f, 1.0f, .15f, 1.6f, 2f, .4f, 0, .8f, 1.2f};
    static final int[] HOT = {2, 11, 4, 10, 5, 8, 6, 7};
    static final String[] HEART = {" XX XX ", "XXXXXXX", "XXXXXXX", " XXXXX ", "  XXX  ", "   X   "};

    final HashMap<Integer, byte[]> chunks = new HashMap<>();
    final HashMap<Integer, HashMap<Integer, Byte>> mods = new HashMap<>();
    final HashMap<Integer, Integer> hc = new HashMap<>();
    final int[] inv = new int[NB];
    int seed, sel = 2;
    volatile boolean placeMode = false;

    float px, py, vx, vy;
    boolean ground;
    int facing = 1;
    float animT = 0, health = 20, regenT = 0, deadT = 0, clock = 0;
    volatile boolean kl, kr, kj;

    // mining
    volatile boolean touching;
    volatile float touchX, touchY;
    int mineX, mineY;
    boolean hadTarget, mining;
    float mineProg;

    int w, h;
    float ts;
    RectF bl = new RectF(), br = new RectF(), bj = new RectF(), bm = new RectF(), bc = new RectF();
    final RectF[] slots = new RectF[HOT.length];

    final Paint p = new Paint();
    final Paint pb = new Paint();
    final Paint skyPaint = new Paint();
    final Rect src = new Rect(0, 0, 16, 16);
    final RectF dst = new RectF();
    final Bitmap[] tex = new Bitmap[NB];
    final Bitmap[] crack = new Bitmap[5];
    Bitmap wall;

    final ConcurrentLinkedQueue<float[]> taps = new ConcurrentLinkedQueue<>();
    long lastTile = Long.MIN_VALUE;

    Thread thread;
    volatile boolean running;
    final SharedPreferences prefs;

    public GameView(Context ctx) {
        super(ctx);
        getHolder().addCallback(this);
        prefs = ctx.getSharedPreferences("miniblocks", Context.MODE_PRIVATE);
        for (int i = 0; i < slots.length; i++) slots[i] = new RectF();
        load();
        if (py == 0) py = height((int) Math.floor(px)) - 3;
        p.setAntiAlias(false);
        pb.setAntiAlias(false);
        pb.setFilterBitmap(false);
        makeTextures();
    }

    // ------------------------------------------------ textures (original pixel art, generated)
    static int cl(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
    static int rgb(int r, int g, int b) { return 0xFF000000 | (cl(r) << 16) | (cl(g) << 8) | cl(b); }
    static int shade(int c, int d) { return rgb(((c >> 16) & 255) + d, ((c >> 8) & 255) + d, (c & 255) + d); }

    void makeTextures() {
        for (int id = 1; id < NB; id++) tex[id] = Bitmap.createBitmap(texPixels(id), 16, 16, Bitmap.Config.ARGB_8888);
        int[] wp = texPixels(3);
        for (int i = 0; i < 256; i++) wp[i] = shade(wp[i], -62);
        wall = Bitmap.createBitmap(wp, 16, 16, Bitmap.Config.ARGB_8888);

        int[] pathX = new int[100], pathY = new int[100];
        Random r = new Random(5);
        int x = 8, y = 8;
        for (int k = 0; k < 100; k++) {
            x = Math.max(0, Math.min(15, x + r.nextInt(3) - 1));
            y = Math.max(0, Math.min(15, y + r.nextInt(3) - 1));
            if (k % 20 == 19) { x = 3 + r.nextInt(10); y = 3 + r.nextInt(10); }
            pathX[k] = x; pathY[k] = y;
        }
        for (int s = 0; s < 5; s++) {
            int[] cp = new int[256];
            for (int k = 0; k < (s + 1) * 20; k++) cp[pathY[k] * 16 + pathX[k]] = 0xB0000000;
            crack[s] = Bitmap.createBitmap(cp, 16, 16, Bitmap.Config.ARGB_8888);
        }
    }

    int[] texPixels(int id) {
        int[] px = new int[256];
        Random r = new Random(id * 7919L + 13);
        switch (id) {
            case 1: grass(px, r); break;
            case 2: dirt(px, r); break;
            case 3: stone(px, r); break;
            case 4: wood(px, r); break;
            case 5: leaves(px, r); break;
            case 6: stone(px, r); blobs(px, r, 30, 30, 34); break;
            case 7: stone(px, r); blobs(px, r, 214, 172, 146); break;
            case 8: sand(px, r); break;
            case 9: bedrock(px, r); break;
            case 10: planks(px, r); break;
            default: cobble(px, r); break;
        }
        return px;
    }

    void dirt(int[] px, Random r) {
        for (int i = 0; i < 256; i++) { int v = r.nextInt(25) - 12; px[i] = rgb(134 + v, 96 + v, 67 + v); }
        for (int k = 0; k < 12; k++) { int i = r.nextInt(256); px[i] = shade(px[i], -28); }
        for (int k = 0; k < 8; k++) { int i = r.nextInt(256); px[i] = shade(px[i], 18); }
    }

    void grass(int[] px, Random r) {
        dirt(px, r);
        for (int x = 0; x < 16; x++) {
            int depth = 3 + r.nextInt(2);
            for (int y = 0; y < depth; y++) {
                int v = r.nextInt(21) - 10;
                int c = rgb(95 + v, 168 + v, 58 + v);
                if (y == depth - 1) c = shade(c, -22);
                px[y * 16 + x] = c;
            }
        }
    }

    void stone(int[] px, Random r) {
        for (int i = 0; i < 256; i++) { int g = 128 + r.nextInt(17) - 8; px[i] = rgb(g, g, g + 2); }
        for (int k = 0; k < 4; k++) {
            int x = r.nextInt(12), y = r.nextInt(14);
            boolean hor = r.nextBoolean();
            for (int j = 0; j < 4; j++) {
                int xx = hor ? x + j : x, yy = hor ? y : y + j;
                if (xx < 16 && yy < 16) px[yy * 16 + xx] = shade(px[yy * 16 + xx], -30);
            }
        }
    }

    void blobs(int[] px, Random r, int R, int G, int B) {
        for (int k = 0; k < 6; k++) {
            int cx = 1 + r.nextInt(13), cy = 1 + r.nextInt(13);
            for (int dx = 0; dx < 2; dx++)
                for (int dy = 0; dy < 2; dy++)
                    if (r.nextInt(4) > 0) { int v = r.nextInt(16) - 8; px[(cy + dy) * 16 + cx + dx] = rgb(R + v, G + v, B + v); }
        }
    }

    void wood(int[] px, Random r) {
        for (int y = 0; y < 16; y++)
            for (int x = 0; x < 16; x++) {
                int v = r.nextInt(11) - 5;
                if (x % 4 == 0) v -= 24;
                if (x % 4 == 2) v += 8;
                px[y * 16 + x] = rgb(100 + v, 78 + v, 48 + v);
            }
        for (int k = 0; k < 3; k++) { int i = r.nextInt(256); px[i] = shade(px[i], -35); }
    }

    void leaves(int[] px, Random r) {
        for (int i = 0; i < 256; i++) {
            if (r.nextInt(100) < 14) { px[i] = 0; continue; }
            int v = r.nextInt(50) - 25;
            px[i] = rgb(46 + v, 120 + v, 38 + v);
        }
    }

    void sand(int[] px, Random r) {
        for (int i = 0; i < 256; i++) { int v = r.nextInt(17) - 8; px[i] = rgb(219 + v, 207 + v, 163 + v); }
        for (int k = 0; k < 10; k++) { int i = r.nextInt(256); px[i] = shade(px[i], -22); }
    }

    void bedrock(int[] px, Random r) {
        for (int i = 0; i < 256; i++) { int g = 30 + r.nextInt(60); px[i] = rgb(g, g, g); }
    }

    void planks(int[] px, Random r) {
        for (int y = 0; y < 16; y++)
            for (int x = 0; x < 16; x++) {
                int v = r.nextInt(9) - 4;
                if (y % 4 == 3) v -= 35;
                int seam = ((y / 4) % 2 == 0) ? 7 : 2;
                if (x == seam && y % 4 != 3) v -= 25;
                if (r.nextInt(14) == 0) v += 14;
                px[y * 16 + x] = rgb(157 + v, 129 + v, 78 + v);
            }
    }

    void cobble(int[] px, Random r) {
        for (int y = 0; y < 16; y++)
            for (int x = 0; x < 16; x++) {
                int row = y / 5, off = (row % 2) * 4;
                int cell = row * 4 + (x + off) / 8;
                int g = 120 + (((cell * 53) % 31) - 15) + r.nextInt(9) - 4;
                if (y % 5 == 4 || (x + off) % 8 == 7) g -= 45;
                px[y * 16 + x] = rgb(g, g, g);
            }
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
            for (int i = 0; i < a.length && i < NB; i++) inv[i] = Integer.parseInt(a[i]);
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
        for (int i = 0; i < NB; i++) is.append(i > 0 ? "," : "").append(inv[i]);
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

    // ------------------------------------------------ game logic
    boolean collides(float x, float y) {
        int x0 = (int) Math.floor(x - .3f), x1 = (int) Math.floor(x + .3f - 1e-4f);
        int y0 = (int) Math.floor(y - 1.8f), y1 = (int) Math.floor(y - 1e-4f);
        for (int a = x0; a <= x1; a++)
            for (int b = y0; b <= y1; b++) if (get(a, b) > 0) return true;
        return false;
    }

    void respawn() {
        px = 0.5f;
        py = height(0) - 3;
        vx = vy = 0;
        health = 20;
        deadT = 1.8f;
    }

    void update(float dt) {
        clock += dt;
        if (deadT > 0) deadT -= dt;
        float[] t;
        while ((t = taps.poll()) != null) worldTap(t[0], t[1], t[2] > 0);

        vx = ((kr ? 1 : 0) - (kl ? 1 : 0)) * 5f;
        if (kr && !kl) facing = 1;
        if (kl && !kr) facing = -1;
        if (kj && ground) { vy = -9.5f; ground = false; }
        vy = Math.min(vy + 28f * dt, 25f);

        float nx = px + vx * dt;
        if (!collides(nx, py)) px = nx;
        else if (ground && vx != 0 && !collides(nx, py - 1.01f)) { px = nx; py -= 1.01f; }

        float ny = py + vy * dt;
        ground = false;
        if (!collides(px, ny)) py = ny;
        else {
            if (vy > 0) {
                if (vy > 13) health -= (float) Math.ceil((vy - 13) * 2);
                py = (float) Math.floor(ny);
                ground = true;
            } else py = (float) Math.floor(ny - 1.8f) + 1f + 1.8f;
            vy = 0;
        }
        if (py > H + 10) { py = height((int) Math.floor(px)) - 3; vy = 0; }

        if (vx != 0 && ground) animT += dt * 12f; else if (ground) animT = 0;
        regenT += dt;
        if (regenT > 3f) { regenT = 0; if (health < 20) health += 1; }
        if (health <= 0) respawn();

        // mining (hold finger on a block)
        mining = false;
        if (touching && !placeMode) {
            int tx = (int) Math.floor((touchX - w / 2f) / ts + px);
            int ty = (int) Math.floor((touchY - h / 2f) / ts + py - .9f);
            float dx = tx + .5f - px, dy = ty + .5f - (py - .9f);
            int b = get(tx, ty);
            if (b > 0 && b != 9 && dx * dx + dy * dy <= 36) {
                if (!hadTarget || tx != mineX || ty != mineY) { mineX = tx; mineY = ty; mineProg = 0; }
                hadTarget = true;
                mining = true;
                mineProg += dt;
                if (mineProg >= TIME[b]) {
                    set(tx, ty, 0);
                    inv[b == 1 ? 2 : (b == 3 ? 11 : b)]++;
                    mineProg = 0;
                    hadTarget = false;
                    mining = false;
                }
            } else { hadTarget = false; mineProg = 0; }
        } else { hadTarget = false; mineProg = 0; }
    }

    void worldTap(float sx, float sy, boolean fresh) {
        if (!placeMode) return;
        int tx = (int) Math.floor((sx - w / 2f) / ts + px);
        int ty = (int) Math.floor((sy - h / 2f) / ts + py - .9f);
        long key = ((long) tx << 32) | (ty & 0xffffffffL);
        if (fresh) lastTile = Long.MIN_VALUE;
        if (key == lastTile) return;
        lastTile = key;
        float dx = tx + .5f - px, dy = ty + .5f - (py - .9f);
        if (dx * dx + dy * dy > 36) return;
        if (get(tx, ty) == 0 && inv[sel] > 0) {
            boolean overlap = tx + 1 > px - .3f && tx < px + .3f && ty + 1 > py - 1.8f && ty < py;
            if (!overlap) { set(tx, ty, sel); inv[sel]--; }
        }
    }

    // ------------------------------------------------ input
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked(), ai = e.getActionIndex();
        boolean l = false, r = false, j = false, world = false;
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
                else if (bc.contains(x, y)) { if (fresh && inv[4] > 0) { inv[4]--; inv[10] += 4; } }
                else {
                    int s = slotAt(x, y);
                    if (s > 0) { if (fresh) { sel = s; placeMode = true; } }
                    else {
                        world = true;
                        touchX = x; touchY = y;
                        if (fresh || move) taps.add(new float[]{x, y, fresh ? 1 : 0});
                    }
                }
            }
        }
        kl = l; kr = r; kj = j;
        touching = world;
        return true;
    }

    int slotAt(float x, float y) {
        for (int i = 0; i < HOT.length; i++) if (slots[i].contains(x, y)) return HOT[i];
        return 0;
    }

    // ------------------------------------------------ rendering
    void tile(Canvas c, Bitmap b, float sx, float sy) {
        dst.set(sx, sy, sx + ts + 1, sy + ts + 1);
        c.drawBitmap(b, src, dst, pb);
    }

    void render(Canvas c) {
        c.drawRect(0, 0, w, h, skyPaint);
        // sun
        p.setColor(0xFFFFF3A0);
        c.drawRect(w * .78f - ts * .8f, h * .1f - ts * .8f, w * .78f + ts * .8f, h * .1f + ts * .8f, p);
        p.setColor(0xFFFFE05A);
        c.drawRect(w * .78f - ts * .55f, h * .1f - ts * .55f, w * .78f + ts * .55f, h * .1f + ts * .55f, p);
        // clouds
        p.setColor(0xCCFFFFFF);
        float span = w + 400;
        for (int i = 0; i < 5; i++) {
            float x = (((i * span / 5f - px * ts * .12f + clock * ts * .15f) % span) + span) % span - 200;
            float y = h * .08f + (i % 3) * h * .09f;
            c.drawRect(x, y + ts * .3f, x + ts * 3f, y + ts * .75f, p);
            c.drawRect(x + ts * .6f, y, x + ts * 2.2f, y + ts * .45f, p);
        }

        float cx = px, cy = py - .9f;
        int x0 = (int) Math.floor(cx - w / 2f / ts) - 1, x1 = (int) Math.ceil(cx + w / 2f / ts) + 1;
        int y0 = Math.max(0, (int) Math.floor(cy - h / 2f / ts) - 1);
        int y1 = Math.min(H, (int) Math.ceil(cy + h / 2f / ts) + 1);
        for (int x = x0; x <= x1; x++) {
            float sx = (x - cx) * ts + w / 2f;
            int hh = height(x);
            for (int y = y0; y <= y1; y++) {
                int b = get(x, y);
                float sy = (y - cy) * ts + h / 2f;
                if (b == 0) {
                    if (y < hh) continue;
                    tile(c, wall, sx, sy);
                } else tile(c, tex[b], sx, sy);
                int d = y - hh - 2;
                if (d > 0) {
                    p.setColor(Color.argb((int) (Math.min(.7f, d / 70f) * 255), 0, 0, 0));
                    c.drawRect(sx, sy, sx + ts + 1, sy + ts + 1, p);
                }
            }
        }
        // mining crack + selection box
        if (mining) {
            int b = get(mineX, mineY);
            if (b > 0) {
                float sx = (mineX - cx) * ts + w / 2f, sy = (mineY - cy) * ts + h / 2f;
                int st = Math.max(0, Math.min(4, (int) (mineProg / TIME[b] * 5)));
                tile(c, crack[st], sx, sy);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                p.setColor(0xCCFFFFFF);
                c.drawRect(sx, sy, sx + ts, sy + ts, p);
                p.setStyle(Paint.Style.FILL);
            }
        }
        drawPlayer(c);
        drawHud(c);
    }

    void rect(Canvas c, float x, float y, float rw, float rh, int col) {
        p.setColor(col);
        c.drawRect(x, y, x + rw, y + rh, p);
    }

    void drawPlayer(Canvas c) {
        float u = ts * .075f;
        float left = w / 2f - 4 * u, top = h / 2f - 12 * u;
        float sw = (float) Math.sin(animT) * 2.5f * u;
        // back leg, back arm
        rect(c, left + 1 * u - sw, top + 16 * u, 3.5f * u, 8 * u, 0xFF232C6B);
        rect(c, left + 1 * u - sw, top + 22 * u, 3.5f * u, 2 * u, 0xFF2B2B2B);
        rect(c, left + 2.5f * u + sw, top + 7 * u, 3 * u, 6 * u, 0xFF2F7E3B);
        rect(c, left + 2.5f * u + sw, top + 13 * u, 3 * u, 3 * u, 0xFFD2A070);
        // front leg
        rect(c, left + 3.5f * u + sw, top + 16 * u, 3.5f * u, 8 * u, 0xFF2E3A8C);
        rect(c, left + 3.5f * u + sw, top + 22 * u, 3.5f * u, 2 * u, 0xFF333333);
        // torso
        rect(c, left + 1 * u, top + 7 * u, 6 * u, 9 * u, 0xFF3FA34D);
        rect(c, left + 1 * u, top + 15 * u, 6 * u, 1 * u, 0xFF6B4A1F);
        // head
        rect(c, left, top, 8 * u, 7 * u, 0xFFE8B98A);
        rect(c, left, top, 8 * u, 2.5f * u, 0xFF9A4B1F);
        if (facing > 0) rect(c, left, top, 2.5f * u, 5 * u, 0xFF9A4B1F);
        else rect(c, left + 5.5f * u, top, 2.5f * u, 5 * u, 0xFF9A4B1F);
        float ex = facing > 0 ? left + 4.8f * u : left + 1.7f * u;
        rect(c, ex, top + 3.2f * u, 1.6f * u, 1.6f * u, 0xFFFFFFFF);
        rect(c, facing > 0 ? ex + .8f * u : ex, top + 3.4f * u, .8f * u, 1.2f * u, 0xFF2A2A55);
        // front arm (swings; raised while mining)
        float armY = mining ? (float) Math.sin(clock * 14f) * 2f * u : 0;
        rect(c, left + 2.5f * u - sw, top + 7 * u + armY, 3 * u, 6 * u, 0xFF3FA34D);
        rect(c, left + 2.5f * u - sw, top + 13 * u + armY, 3 * u, 3 * u, 0xFFE8B98A);
    }

    void heartCells(Canvas c, float x, float y, float u, int col, int c0, int c1) {
        p.setColor(col);
        for (int r = 0; r < HEART.length; r++)
            for (int k = c0; k < c1; k++)
                if (HEART[r].charAt(k) == 'X') c.drawRect(x + k * u, y + r * u, x + (k + 1) * u, y + (r + 1) * u, p);
    }

    void text(Canvas c, String s, float x, float y) {
        p.setColor(0xFF000000);
        c.drawText(s, x + 2, y + 2, p);
        p.setColor(Color.WHITE);
        c.drawText(s, x, y, p);
    }

    void drawHud(Canvas c) {
        // hearts
        float hu = ts * .06f, hx = 12, hy = ts * .75f;
        for (int i = 0; i < 10; i++) {
            float x = hx + i * 9 * hu;
            heartCells(c, x - hu, hy, hu, 0xFF000000, 0, 7);
            heartCells(c, x + hu, hy, hu, 0xFF000000, 0, 7);
            heartCells(c, x, hy - hu, hu, 0xFF000000, 0, 7);
            heartCells(c, x, hy + hu, hu, 0xFF000000, 0, 7);
            heartCells(c, x, hy, hu, 0xFF3A3A3A, 0, 7);
            int hp = (int) health;
            if (hp >= 2 * i + 2) {
                heartCells(c, x, hy, hu, 0xFFE02020, 0, 7);
                rect(c, x + hu, hy + hu, hu, hu, 0xFFFF8A8A);
            } else if (hp == 2 * i + 1) heartCells(c, x, hy, hu, 0xFFE02020, 0, 4);
        }
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(ts * .35f);
        text(c, "X " + (int) Math.floor(px) + "   Y " + (int) (H - py), 12, ts * .5f);

        // buttons
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(ts * .7f);
        btn(c, bl, "<", kl);
        btn(c, br, ">", kr);
        btn(c, bj, "^", kj);
        p.setTextSize(ts * .38f);
        btn(c, bm, placeMode ? "PLACE" : "MINE", false);
        btn(c, bc, "WOOD>PLANKS", false);

        // hotbar
        p.setTextSize(ts * .34f);
        for (int i = 0; i < HOT.length; i++) {
            RectF s = slots[i];
            int id = HOT[i];
            p.setColor(0x99000000);
            c.drawRect(s, p);
            dst.set(s.left + 8, s.top + 8, s.right - 8, s.bottom - 8);
            c.drawBitmap(tex[id], src, dst, pb);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(id == sel ? 6 : 3);
            p.setColor(id == sel ? 0xFFFFE14D : 0xAAFFFFFF);
            c.drawRect(s, p);
            p.setStyle(Paint.Style.FILL);
            text(c, String.valueOf(inv[id]), s.right - ts * .25f, s.bottom - 5);
        }
        if (deadT > 0) {
            p.setTextSize(ts * 1.2f);
            p.setColor(0xFFCC2222);
            c.drawText("You died", w / 2f, h * .4f, p);
        }
    }

    void btn(Canvas c, RectF r, String t, boolean on) {
        p.setColor(on ? 0x99FFFFFF : 0x55FFFFFF);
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
        skyPaint.setShader(new LinearGradient(0, 0, 0, h, 0xFF5FA8F0, 0xFFBFE3FF, Shader.TileMode.CLAMP));
        float bs = h * .2f, m = h * .03f;
        bl.set(m, h - bs - m, m + bs, h - m);
        br.set(m * 2 + bs, h - bs - m, m * 2 + bs * 2, h - m);
        bj.set(w - bs - m, h - bs - m, w - m, h - m);
        bm.set(w - bs * 1.4f - m, m, w - m, m + bs * .5f);
        bc.set(w - bs * 2.2f - m, m * 2 + bs * .5f, w - m, m * 2 + bs);
        float s = h * .095f, gap = h * .008f, total = HOT.length * s + (HOT.length - 1) * gap;
        float x = (w - total) / 2f;
        for (int i = 0; i < HOT.length; i++) {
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
