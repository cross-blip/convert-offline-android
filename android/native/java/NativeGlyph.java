package org.offlineconvert.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class NativeGlyph extends Drawable {
    enum Mark { BRAND, MORE, ADD, FOLDER, ARROW }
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
