package org.offlineconvert.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class NativeGlyph extends Drawable {
    enum Mark { BRAND, MORE, ADD, FOLDER, ARROW, SEARCH, DOWN, TUNE, TICK, ALERT, COPY, CLOSE }
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Mark mark;
    private final int size;

    NativeGlyph(Mark mark, int color, int size) {
        this.mark = mark;
        this.size = size;
        paint.setColor(color);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(1.7f);
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        paint.setStyle(Paint.Style.STROKE);
        switch (mark) {
            case BRAND:
                canvas.drawLine(4, 8, 19, 8, paint);
                canvas.drawLine(19, 8, 15, 4, paint);
                canvas.drawLine(19, 8, 15, 12, paint);
                canvas.drawLine(20, 16, 5, 16, paint);
                canvas.drawLine(5, 16, 9, 12, paint);
                canvas.drawLine(5, 16, 9, 20, paint);
                break;
            case MORE:
                paint.setStyle(Paint.Style.FILL);
                for (int x = 5; x <= 19; x += 7) canvas.drawCircle(x, 12, 1.45f, paint);
                break;
            case ADD:
                canvas.drawLine(12, 5, 12, 19, paint);
                canvas.drawLine(5, 12, 19, 12, paint);
                break;
            case FOLDER:
                android.graphics.Path folder = new android.graphics.Path();
                folder.moveTo(3, 19);
                folder.lineTo(3, 6);
                folder.lineTo(10, 6);
                folder.lineTo(12, 8);
                folder.lineTo(21, 8);
                folder.lineTo(21, 19);
                folder.close();
                canvas.drawPath(folder, paint);
                break;
            case SEARCH:
                canvas.drawCircle(10, 10, 6.5f, paint);
                canvas.drawLine(15, 15, 21, 21, paint);
                break;
            case DOWN:
                canvas.drawLine(6, 9, 12, 15, paint);
                canvas.drawLine(12, 15, 18, 9, paint);
                break;
            case TUNE:
                canvas.drawLine(3, 7, 6, 7, paint);
                canvas.drawCircle(9, 7, 3, paint);
                canvas.drawLine(12, 7, 21, 7, paint);
                canvas.drawLine(3, 17, 12, 17, paint);
                canvas.drawCircle(15, 17, 3, paint);
                canvas.drawLine(18, 17, 21, 17, paint);
                break;
            case TICK:
                canvas.drawCircle(12, 12, 9, paint);
                canvas.drawLine(8, 12, 11, 15, paint);
                canvas.drawLine(11, 15, 16, 9, paint);
                break;
            case ALERT:
                canvas.drawCircle(12, 12, 9, paint);
                canvas.drawLine(12, 7, 12, 12, paint);
                canvas.drawPoint(12, 16, paint);
                break;
            case COPY:
                canvas.drawRoundRect(8, 8, 20, 21, 2, 2, paint);
                canvas.drawLine(4, 15, 4, 4, paint);
                canvas.drawLine(4, 4, 14, 4, paint);
                break;
            case CLOSE:
                canvas.drawLine(6, 6, 18, 18, paint);
                canvas.drawLine(6, 18, 18, 6, paint);
                break;
            case ARROW:
                canvas.drawLine(4, 12, 20, 12, paint);
                canvas.drawLine(14, 6, 20, 12, paint);
                canvas.drawLine(14, 18, 20, 12, paint);
                break;
        }
        canvas.restore();
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
