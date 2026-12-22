// SPDX-License-Identifier: GPL-2.0-only
package com.izzy2lost.hyper64;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import java.util.*;

/** Wrap-around row of cabinets: the centred one is full size, its neighbours shrink and fade behind it. */
final class Carousel extends FrameLayout {
    interface Listener {
        void onFocus(int index);      // centred item changed (also while dragging)
        void onSettle(int index);     // motion stopped on an item
        void onTap(int index);        // centred item tapped
        void onLongPress(int index);  // centred item long-pressed
    }

    private static final float SPACING = 0.8f;  // centre-to-centre distance, in cabinet widths

    private final List<Cabinet> items = new ArrayList<>();
    private final Paint floor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int slop;
    private Integer[] order = new Integer[0];
    private Listener listener;
    private float pos, target, downX, downY, startPos;
    private int cw, ch, focus = -1;
    private boolean dragging, longFired;
    private ValueAnimator anim;
    private VelocityTracker velocity;
    private final Runnable longPress = () -> {
        if (dragging) return;
        int hit = hit(downX, downY);
        if (hit >= 0 && Math.abs(dist(hit)) < 0.5f) {
            longFired = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            listener.onLongPress(hit);
        }
    };

    Carousel(Context c, Listener listener) {
        super(c);
        this.listener = listener;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setChildrenDrawingOrderEnabled(true);
        setClipChildren(false);
        setWillNotDraw(false);
    }

    void add(Cabinet c) {
        items.add(c);
        addView(c);
    }

    int count() { return items.size(); }

    Cabinet get(int i) { return items.get(i); }

    int index() {
        int n = count();
        return ((Math.round(pos) % n) + n) % n;
    }

    /** Signed shortest distance of item i from the centre, wrapping around. */
    private float dist(int i) {
        int n = count();
        float d = ((i - pos) % n + n) % n;
        return d > n / 2f ? d - n : d;
    }

    void jumpTo(int i) {
        if (anim != null) anim.cancel();
        pos = target = i;
        apply();
        listener.onSettle(index());
    }

    void step(int delta) {
        animateTo((anim != null && anim.isRunning() ? Math.round(target) : Math.round(pos)) + delta);
    }

    private void animateTo(float to) {
        if (anim != null) anim.cancel();
        target = to;
        float from = pos;
        anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration((long) Math.min(650, 260 + 110 * Math.abs(to - from)));
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> { pos = (float) a.getAnimatedValue(); apply(); });
        anim.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                int n = count();
                pos = target = ((Math.round(target) % n) + n) % n;
                apply();
                listener.onSettle(index());
            }
        });
        anim.start();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        setMeasuredDimension(w, h);
        ch = Math.round(h * 0.94f);
        cw = Math.round(ch * Cabinet.ART_W / Cabinet.ART_H);
        if (cw > w * 0.7f) {  // narrow screens: limit by width
            cw = Math.round(w * 0.7f);
            ch = Math.round(cw * Cabinet.ART_H / Cabinet.ART_W);
        }
        for (Cabinet c : items)
            c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        // Stand the cabinets near the bottom, leaving a strip for the floor glow.
        int left = (r - l - cw) / 2, top = Math.max(0, b - t - ch - Math.round(ch * 0.05f));
        for (Cabinet c : items) {
            c.layout(left, top, left + cw, top + ch);
            c.setPivotX(cw / 2f);
            c.setPivotY(ch);  // shrink towards the floor so all cabinets stand on one line
        }
        apply();
    }

    private void apply() {
        if (cw == 0) return;
        for (int i = 0; i < count(); i++) {
            Cabinet c = items.get(i);
            float d = dist(i), ad = Math.abs(d);
            if (ad > 2.6f) { c.setVisibility(INVISIBLE); continue; }
            c.setVisibility(VISIBLE);
            float s = Math.max(0.5f, 1 - 0.22f * ad);
            c.setScaleX(s);
            c.setScaleY(s);
            c.setTranslationX(d * cw * SPACING);
            c.setAlpha(Math.max(0f, Math.min(1f, 1.1f - 0.55f * ad)));
        }
        order = new Integer[count()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Float.compare(Math.abs(dist(b)), Math.abs(dist(a))));
        int idx = index();
        if (idx != focus) { focus = idx; post(() -> listener.onFocus(idx)); }
        invalidate();
    }

    @Override protected int getChildDrawingOrder(int childCount, int i) {
        return order.length == childCount ? order[i] : i;
    }

    @Override protected void onDraw(Canvas c) {
        if (cw == 0) return;
        float cx = getWidth() / 2f, fy = items.isEmpty() ? 0 : items.get(0).getBottom();
        floor.setShader(new RadialGradient(cx, fy, cw * 1.1f, 0x50bcfa59, 0x00bcfa59, Shader.TileMode.CLAMP));
        c.save();
        c.scale(1f, 0.06f, cx, fy);
        c.drawCircle(cx, fy, cw * 1.1f, floor);
        c.restore();
    }

    /** Front-most item under a point, using the scaled and shifted bounds. */
    private int hit(float x, float y) {
        for (int k = order.length - 1; k >= 0; k--) {
            int i = order[k];
            Cabinet c = items.get(i);
            if (c.getVisibility() != VISIBLE) continue;
            float s = c.getScaleX(), mid = c.getLeft() + cw / 2f + c.getTranslationX(), bottom = c.getTop() + ch;
            if (Math.abs(x - mid) <= cw * s / 2 && y <= bottom && y >= bottom - ch * s) return i;
        }
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (count() == 0 || cw == 0) return false;
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (anim != null) anim.cancel();
                downX = x; downY = y; startPos = pos;
                dragging = longFired = false;
                velocity = VelocityTracker.obtain();
                velocity.addMovement(e);
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (velocity != null) velocity.addMovement(e);
                if (!dragging && Math.abs(x - downX) > slop) {
                    dragging = true;
                    removeCallbacks(longPress);
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) { pos = startPos - (x - downX) / (cw * SPACING); apply(); }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (dragging) {
                    velocity.addMovement(e);
                    velocity.computeCurrentVelocity(1000);
                    float fling = -velocity.getXVelocity() / (cw * SPACING) * 0.2f;
                    float to = Math.round(pos + Math.max(-3f, Math.min(3f, fling)));
                    animateTo(to);
                } else if (!longFired) {
                    int hit = hit(x, y);
                    if (hit >= 0) {
                        float d = dist(hit);
                        if (Math.abs(d) < 0.5f) { playSoundEffect(SoundEffectConstants.CLICK); listener.onTap(hit); }
                        else animateTo(Math.round(pos + d));
                    } else animateTo(Math.round(pos));
                }
                recycle();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                if (dragging) animateTo(Math.round(pos));
                recycle();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void recycle() {
        if (velocity != null) { velocity.recycle(); velocity = null; }
    }
}
