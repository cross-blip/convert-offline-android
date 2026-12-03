package org.offlineconvert.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** A scalable illustration for the empty converter screen. */
final class NativeArtwork extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path arrow = new Path();

    NativeArtwork(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth() / 300f, getHeight() / 145f);
        canvas.save();
        canvas.translate((getWidth() - 300 * scale) / 2, (getHeight() - 145 * scale) / 2);
        canvas.scale(scale, scale);
        orbit(canvas, 21, 28, 279, 122);
        orbit(canvas, 43, 13, 257, 135);
        document(canvas, 94, 66, -15, 0xff4e7669, 0xffe2eee5, "PNG");
        document(canvas, 204, 69, 13, 0xffe5f994, 0xff26382f, "JPG");
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff1e3a32);
        canvas.drawCircle(150, 71, 23, paint);
        paint.setColor(0xffe5f994);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        canvas.drawCircle(150, 71, 22, paint);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        arrow.reset();
        arrow.moveTo(139, 71);
        arrow.lineTo(160, 71);
        arrow.moveTo(153, 64);
        arrow.lineTo(160, 71);
        arrow.lineTo(153, 78);
        canvas.drawPath(arrow, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(30, 52, 2.6f, paint);
        canvas.drawCircle(266, 100, 3, paint);
        canvas.restore();
    }

    private void orbit(Canvas canvas, int left, int top, int right, int bottom) {
        paint.setColor(0xff4f756a);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        rect.set(left, top, right, bottom);
        canvas.drawOval(rect, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void document(Canvas canvas, float x, float y, float rotation, int paper, int ink, String extension) {
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate(rotation);
        paint.setColor(0x44061410);
        rect.set(-35, -43, 42, 54);
        canvas.drawRoundRect(rect, 13, 13, paint);
        paint.setColor(paper);
        rect.set(-39, -49, 38, 47);
        canvas.drawRoundRect(rect, 12, 12, paint);
        paint.setColor(ink);
        paint.setAlpha(135);
        rect.set(-25, -28, 17, -25);
        canvas.drawRoundRect(rect, 1.5f, 1.5f, paint);
        rect.set(-25, -20, 5, -17);
        canvas.drawRoundRect(rect, 1.5f, 1.5f, paint);
        paint.setColor(ink);
        paint.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        paint.setTextSize(18);
        canvas.drawText(extension, -25, 26, paint);
        canvas.restore();
    }
}
