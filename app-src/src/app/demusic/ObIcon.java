package app.demusic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/* JADX INFO: loaded from: classes2.dex */
final class ObIcon extends View {
    static final int BELL = 6;
    static final int DOWNLOAD = 3;
    static final int DRAG = 9;
    static final int FAB = 1;
    static final int GEAR = 14;
    static final int HEART = 10;
    static final int HOLD = 8;
    static final int LOGO = 0;
    static final int NOTIF = 2;
    static final int PROGRESS = 13;
    static final int QUEUE = 12;
    static final int REFRESH = 16;
    static final int SHIELD = 4;
    static final int SKIP = 11;
    static final int SLEEP = 15;
    static final int TAP = 7;
    static final int UPDATE = 5;
    private final int color;
    private final Paint fill;
    private final int glyph;
    private final Path path;
    private final RectF rect;
    private final Paint stroke;

    ObIcon(Context context, int i, int i2) {
        super(context);
        this.stroke = new Paint(1);
        this.fill = new Paint(1);
        this.path = new Path();
        this.rect = new RectF();
        this.glyph = i;
        this.color = i2;
        this.stroke.setStyle(Paint.Style.STROKE);
        this.stroke.setStrokeWidth(1.9f);
        this.stroke.setStrokeCap(Paint.Cap.ROUND);
        this.stroke.setStrokeJoin(Paint.Join.ROUND);
        this.stroke.setColor(i2);
        this.fill.setStyle(Paint.Style.FILL);
        this.fill.setColor(i2);
    }

    @Override // android.view.View
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = (getWidth() - getPaddingLeft()) - getPaddingRight();
        int height = (getHeight() - getPaddingTop()) - getPaddingBottom();
        if (width <= 0 || height <= 0) {
            return;
        }
        if (this.glyph == 0) {
            try {
                Drawable drawable = getContext().getDrawable(R.drawable.ic_dm_logo);
                if (drawable != null) {
                    drawable.setTint(this.color);
                    drawable.setBounds(getPaddingLeft(), getPaddingTop(), getPaddingLeft() + width, getPaddingTop() + height);
                    drawable.draw(canvas);
                    return;
                }
                return;
            } catch (Throwable th) {
                return;
            }
        }
        canvas.save();
        canvas.translate(getPaddingLeft(), getPaddingTop());
        float fMin = Math.min(width, height) / 24.0f;
        canvas.scale(fMin, fMin);
        this.path.reset();
        switch (this.glyph) {
            case 1:
                canvas.drawCircle(12.0f, 12.0f, 8.5f, this.stroke);
                canvas.drawCircle(12.0f, 12.0f, 3.2f, this.fill);
                break;
            case 2:
                this.rect.set(3.0f, 5.0f, 21.0f, 19.0f);
                canvas.drawRoundRect(this.rect, 3.0f, 3.0f, this.stroke);
                canvas.drawLine(7.0f, 10.0f, 17.0f, 10.0f, this.stroke);
                canvas.drawLine(7.0f, 14.0f, 14.0f, 14.0f, this.stroke);
                break;
            case 3:
                canvas.drawLine(12.0f, 4.0f, 12.0f, 15.0f, this.stroke);
                canvas.drawLine(7.5f, 10.5f, 12.0f, 15.0f, this.stroke);
                canvas.drawLine(16.5f, 10.5f, 12.0f, 15.0f, this.stroke);
                canvas.drawLine(4.0f, 19.5f, 20.0f, 19.5f, this.stroke);
                break;
            case 4:
                this.path.moveTo(12.0f, 3.0f);
                this.path.lineTo(19.5f, 6.0f);
                this.path.lineTo(19.5f, 12.0f);
                this.path.quadTo(19.5f, 17.5f, 12.0f, 21.0f);
                this.path.quadTo(4.5f, 17.5f, 4.5f, 12.0f);
                this.path.lineTo(4.5f, 6.0f);
                this.path.close();
                canvas.drawPath(this.path, this.stroke);
                canvas.drawLine(8.8f, 12.0f, 11.3f, 14.5f, this.stroke);
                canvas.drawLine(11.3f, 14.5f, 15.4f, 10.0f, this.stroke);
                break;
            case 5:
                canvas.drawCircle(12.0f, 12.0f, 9.0f, this.stroke);
                canvas.drawLine(12.0f, 16.5f, 12.0f, 7.5f, this.stroke);
                canvas.drawLine(8.3f, 11.2f, 12.0f, 7.5f, this.stroke);
                canvas.drawLine(15.7f, 11.2f, 12.0f, 7.5f, this.stroke);
                break;
            case 6:
                this.path.moveTo(6.0f, 16.0f);
                this.path.lineTo(6.0f, 11.0f);
                this.path.quadTo(6.0f, 4.5f, 12.0f, 4.5f);
                this.path.quadTo(18.0f, 4.5f, 18.0f, 11.0f);
                this.path.lineTo(18.0f, 16.0f);
                this.path.lineTo(20.0f, 18.5f);
                this.path.lineTo(4.0f, 18.5f);
                this.path.close();
                canvas.drawPath(this.path, this.stroke);
                canvas.drawCircle(12.0f, 21.0f, 1.4f, this.fill);
                break;
            case 7:
                canvas.drawCircle(12.0f, 12.0f, 2.4f, this.fill);
                canvas.drawCircle(12.0f, 12.0f, 7.0f, this.stroke);
                canvas.drawLine(12.0f, 1.5f, 12.0f, 3.5f, this.stroke);
                canvas.drawLine(1.5f, 12.0f, 3.5f, 12.0f, this.stroke);
                canvas.drawLine(20.5f, 12.0f, 22.5f, 12.0f, this.stroke);
                canvas.drawLine(4.6f, 4.6f, 6.0f, 6.0f, this.stroke);
                canvas.drawLine(18.0f, 6.0f, 19.4f, 4.6f, this.stroke);
                break;
            case 8:
                canvas.drawCircle(12.0f, 12.0f, 5.5f, this.fill);
                canvas.drawCircle(12.0f, 12.0f, 9.0f, this.stroke);
                break;
            case 9:
                canvas.drawLine(4.0f, 12.0f, 20.0f, 12.0f, this.stroke);
                canvas.drawLine(7.5f, 8.5f, 4.0f, 12.0f, this.stroke);
                canvas.drawLine(7.5f, 15.5f, 4.0f, 12.0f, this.stroke);
                canvas.drawLine(16.5f, 8.5f, 20.0f, 12.0f, this.stroke);
                canvas.drawLine(16.5f, 15.5f, 20.0f, 12.0f, this.stroke);
                break;
            case 10:
                this.path.moveTo(12.0f, 20.0f);
                this.path.cubicTo(4.5f, 14.5f, 3.0f, 8.5f, 7.5f, 6.2f);
                this.path.cubicTo(10.0f, 5.0f, 12.0f, 7.0f, 12.0f, 9.2f);
                this.path.cubicTo(12.0f, 7.0f, 14.0f, 5.0f, 16.5f, 6.2f);
                this.path.cubicTo(21.0f, 8.5f, 19.5f, 14.5f, 12.0f, 20.0f);
                canvas.drawPath(this.path, this.stroke);
                break;
            case 11:
                this.path.moveTo(8.5f, 6.5f);
                this.path.lineTo(8.5f, 17.5f);
                this.path.lineTo(17.5f, 12.0f);
                this.path.close();
                canvas.drawPath(this.path, this.fill);
                canvas.drawLine(5.5f, 6.5f, 5.5f, 17.5f, this.stroke);
                break;
            case 12:
                for (int i = 7; i <= 17; i += 5) {
                    float f = i;
                    canvas.drawCircle(5.5f, f, 1.4f, this.fill);
                    canvas.drawLine(9.5f, f, 20.0f, f, this.stroke);
                }
                break;
            case 13:
                this.rect.set(3.0f, 10.0f, 21.0f, 14.0f);
                this.fill.setAlpha(70);
                canvas.drawRoundRect(this.rect, 2.0f, 2.0f, this.fill);
                this.fill.setAlpha(255);
                this.rect.set(3.0f, 10.0f, 15.0f, 14.0f);
                canvas.drawRoundRect(this.rect, 2.0f, 2.0f, this.fill);
                break;
            case 14:
                canvas.drawCircle(12.0f, 12.0f, 4.0f, this.stroke);
                for (int i2 = 0; i2 < 8; i2++) {
                    double radians = Math.toRadians(((double) i2) * 45.0d);
                    canvas.drawLine((((float) Math.cos(radians)) * 6.5f) + 12.0f, (((float) Math.sin(radians)) * 6.5f) + 12.0f, (((float) Math.cos(radians)) * 9.0f) + 12.0f, (((float) Math.sin(radians)) * 9.0f) + 12.0f, this.stroke);
                }
                break;
            case 15:
                canvas.drawLine(6.0f, 5.0f, 13.0f, 5.0f, this.stroke);
                canvas.drawLine(13.0f, 5.0f, 6.0f, 12.0f, this.stroke);
                canvas.drawLine(6.0f, 12.0f, 13.0f, 12.0f, this.stroke);
                canvas.drawLine(13.5f, 13.0f, 19.0f, 13.0f, this.stroke);
                canvas.drawLine(19.0f, 13.0f, 13.5f, 18.5f, this.stroke);
                canvas.drawLine(13.5f, 18.5f, 19.0f, 18.5f, this.stroke);
                break;
            default:
                this.rect.set(4.0f, 4.0f, 20.0f, 20.0f);
                canvas.drawArc(this.rect, 35.0f, 290.0f, false, this.stroke);
                canvas.drawLine(16.5f, 4.2f, 19.8f, 8.0f, this.stroke);
                canvas.drawLine(16.5f, 4.2f, 12.6f, 6.2f, this.stroke);
                break;
        }
        canvas.restore();
    }
}
