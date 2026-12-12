package org.offlineconvert.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** Resolution-independent folder illustration. Purely decorative. */
final class NativeArtwork extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final LinearGradient blue = new LinearGradient(90, 93, 175, 178,
        0xff6699ff, 0xff2454e8, Shader.TileMode.CLAMP);
    private final boolean night;

    NativeArtwork(Context context, boolean night) {
        super(context);
        this.night = night;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        ink.setStrokeCap(Paint.Cap.ROUND);
    }

    private void tile(Canvas c, int color, int x, int y, int w, int h, int radius) {
        ink.setColor(color);
        c.drawRoundRect(x, y, x+w, y+h, radius, radius, ink);
    }

    private void star(Canvas c, int color, int x, int y, int size) {
        c.save();
        c.translate(x, y);
        c.scale(size, size);
        ink.setColor(color);
        path.reset();
        path.moveTo(0, -1);
        path.quadTo(.1f, -.1f, 1, 0);
        path.quadTo(.1f, .1f, 0, 1);
        path.quadTo(-.1f, .1f, -1, 0);
        path.quadTo(-.1f, -.1f, 0, -1);
        c.drawPath(path, ink);
        c.restore();
    }

    @Override protected void onDraw(Canvas c) {
        float scale = Math.min(getWidth() / 300f, getHeight() / 200f);
        c.save();
        c.translate((getWidth()-300*scale)/2, (getHeight()-200*scale)/2);
        c.scale(scale, scale);
        ink.setColor(night ? 0xff1c2c4b : 0xffe6edff);
        c.drawCircle(150, 102, 93, ink);
        ink.setColor(0x21214ed4);
        c.drawOval(64, 168, 236, 184, ink);
        star(c, 0xff648cff, 42, 89, 10);
        star(c, 0xffff9761, 249, 47, 11);
        star(c, 0xff719dff, 266, 132, 6);
        ink.setColor(0xffffae70);
        c.drawCircle(63, 149, 4, ink);
        ink.setColor(0xff93bafa);
        c.drawCircle(87, 30, 3, ink);

        tile(c, 0xff2049cb, 75, 73, 150, 94, 12);
        c.save();
        c.rotate(-16, 116, 78);
        tile(c, 0xffff925e, 74, 43, 76, 86, 10);
        int[] wave = {10, 22, 34, 18, 26, 12};
        for (int i=0; i<wave.length; i++)
            tile(c, 0xfffff7ed, 88+8*i, 73-wave[i]/2, 4, wave[i], 2);
        c.restore();

        c.save();
        c.rotate(14, 193, 79);
        tile(c, 0xff95dacf, 157, 40, 73, 90, 10);
        ink.setColor(0xfffff2bf);
        c.drawCircle(208, 59, 9, ink);
        path.reset();
        path.moveTo(157, 93);
        path.lineTo(183, 63);
        path.lineTo(204, 86);
        path.lineTo(215, 75);
        path.lineTo(230, 91);
        path.lineTo(230, 112);
        path.lineTo(157, 112);
        path.close();
        ink.setColor(0xff208785);
        c.drawPath(path, ink);
        c.restore();

        c.save();
        c.rotate(-4, 150, 80);
        tile(c, 0x21173998, 117, 27, 70, 96, 9);
        tile(c, 0xffffffff, 115, 24, 70, 96, 9);
        tile(c, 0xff4573ef, 128, 40, 23, 6, 3);
        tile(c, 0xffc0d1fa, 128, 55, 44, 4, 2);
        tile(c, 0xffc0d1fa, 128, 65, 36, 4, 2);
        tile(c, 0xffc0d1fa, 128, 75, 41, 4, 2);
        c.restore();

        path.reset();
        path.moveTo(68, 95);
        path.quadTo(66, 84, 78, 84);
        path.lineTo(122, 84);
        path.cubicTo(136, 84, 134, 98, 150, 98);
        path.lineTo(222, 98);
        path.quadTo(235, 98, 232, 111);
        path.lineTo(223, 163);
        path.quadTo(221, 174, 209, 174);
        path.lineTo(91, 174);
        path.quadTo(79, 174, 77, 163);
        path.close();
        ink.setShader(blue);
        c.drawPath(path, ink);
        ink.setShader(null);
        ink.setColor(0xffffffff);
        ink.setStrokeWidth(5);
        c.drawLine(132, 127, 168, 127, ink);
        c.drawLine(168, 127, 159, 118, ink);
        c.drawLine(168, 143, 132, 143, ink);
        c.drawLine(132, 143, 141, 152, ink);
        c.restore();
    }
}
