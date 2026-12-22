// SPDX-License-Identifier: GPL-2.0-only
package com.izzy2lost.hyper64;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** One arcade cabinet: game picture behind the cabinet art's transparent screen, logo on the marquee. */
final class Cabinet extends FrameLayout {
    // Geometry in cabinet.webp pixels (949 x 1658).
    static final float ART_W = 949f, ART_H = 1658f;
    static final RectF SCREEN = new RectF(145, 448, 802, 911);   // transparent hole, plus a little overlap
    static final RectF MARQUEE = new RectF(172, 36, 778, 292);

    private final FrameLayout screen;
    private final ImageView art, logo;

    Cabinet(Context c, int posterRes, int logoRes) {
        super(c);
        screen = new FrameLayout(c);
        screen.setBackgroundColor(Color.BLACK);
        ImageView poster = new ImageView(c);
        poster.setScaleType(ImageView.ScaleType.FIT_XY);
        poster.setImageResource(posterRes);
        screen.addView(poster, new LayoutParams(-1, -1));
        screen.addView(new Glass(c), new LayoutParams(-1, -1));
        addView(screen);

        art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.FIT_XY);
        art.setImageResource(R.drawable.cabinet);
        addView(art);

        logo = new ImageView(c);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setImageResource(logoRes);
        addView(logo);
    }

    /** Puts the preview video between the still frame and the scanline glass. */
    void attachVideo(View video) {
        screen.addView(video, 1, new LayoutParams(-1, -1));
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        setMeasuredDimension(w, h);
        measure(screen, SCREEN, w, h);
        measure(art, new RectF(0, 0, ART_W, ART_H), w, h);
        measure(logo, MARQUEE, w, h);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        place(screen, SCREEN, w, h);
        place(art, new RectF(0, 0, ART_W, ART_H), w, h);
        place(logo, MARQUEE, w, h);
    }

    private static Rect scaled(RectF f, int w, int h) {
        return new Rect(Math.round(f.left / ART_W * w), Math.round(f.top / ART_H * h),
                Math.round(f.right / ART_W * w), Math.round(f.bottom / ART_H * h));
    }

    private static void measure(View v, RectF f, int w, int h) {
        Rect r = scaled(f, w, h);
        v.measure(MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY));
    }

    private static void place(View v, RectF f, int w, int h) {
        Rect r = scaled(f, w, h);
        v.layout(r.left, r.top, r.right, r.bottom);
    }

    /** CRT scanlines and a soft glare over the picture. */
    static final class Glass extends View {
        private final Paint line = new Paint(), glare = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glass(Context c) {
            super(c);
            line.setColor(0x38000000);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            glare.setShader(new LinearGradient(0, 0, w * 0.6f, h, 0x22ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            int h = getHeight(), w = getWidth();
            float step = Math.max(2f, h / 160f);
            for (float y = 0; y < h; y += step) c.drawRect(0, y, w, y + step / 2, line);
            c.drawRect(0, 0, w, h, glare);
        }
    }
}
