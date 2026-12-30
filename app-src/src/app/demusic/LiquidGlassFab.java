package app.demusic;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewOutlineProvider;
import androidx.core.view.ViewCompat;
import java.io.InputStream;

/* JADX INFO: loaded from: classes.dex */
public final class LiquidGlassFab extends View {
    private boolean activeDrag;
    private final Paint bmpPaint;
    private final Path clipPath;
    private final float density;
    private final Paint dotPaint;
    private final Paint dotRingPaint;
    private final RectF dstRect;
    private boolean isDark;
    private Bitmap logoDarkBmp;
    private Bitmap logoLightBmp;
    private final int sizeDp;
    private final int sizePx;
    private final Paint tintPaint;

    public LiquidGlassFab(Context context, int i) {
        super(context);
        this.clipPath = new Path();
        this.dstRect = new RectF();
        this.bmpPaint = new Paint(3);
        Paint paint = new Paint(1);
        this.tintPaint = paint;
        Paint paint2 = new Paint(1);
        this.dotPaint = paint2;
        Paint paint3 = new Paint(1);
        this.dotRingPaint = paint3;
        this.isDark = true;
        this.sizeDp = i;
        float f = getResources().getDisplayMetrics().density;
        this.density = f;
        this.sizePx = Math.round(i * f);
        paint.setColor(Color.argb(18, 255, 255, 255));
        paint2.setColor(Color.parseColor("#34C759"));
        paint3.setStyle(Paint.Style.STROKE);
        paint3.setStrokeWidth(1.2f * f);
        paint3.setColor(Color.argb(60, 255, 255, 255));
        setElevation(f * 10.0f);
        setOutlineProvider(new ViewOutlineProvider() { // from class: app.demusic.LiquidGlassFab.1
            @Override // android.view.ViewOutlineProvider
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        setClipToOutline(true);
        loadLogos();
    }

    private void loadLogos() {
        AssetManager assets = getContext().getAssets();
        try {
            InputStream inputStreamOpen = assets.open("logo_dark.jpg");
            this.logoDarkBmp = BitmapFactory.decodeStream(inputStreamOpen);
            inputStreamOpen.close();
        } catch (Throwable unused) {
        }
        try {
            InputStream inputStreamOpen2 = assets.open("logo_light.jpg");
            this.logoLightBmp = BitmapFactory.decodeStream(inputStreamOpen2);
            inputStreamOpen2.close();
        } catch (Throwable unused2) {
        }
    }

    public void setStatusColor(int i) {
        this.dotPaint.setColor(i);
        invalidate();
    }

    public void setThemeDark(boolean z) {
        this.isDark = z;
        this.tintPaint.setColor(Color.argb(z ? 18 : 26, 255, 255, 255));
        invalidate();
    }

    public void setDragging(boolean z) {
        if (this.activeDrag == z) {
            return;
        }
        this.activeDrag = z;
        setElevation(this.density * (z ? 18.0f : 10.0f));
    }

    public void triggerRefresh() {
        invalidate();
    }

    @Override // android.view.View
    protected void onSizeChanged(int i, int i2, int i3, int i4) {
        super.onSizeChanged(i, i2, i3, i4);
        this.dstRect.set(0.0f, 0.0f, i, i2);
        this.clipPath.reset();
        this.clipPath.addOval(this.dstRect, Path.Direction.CW);
    }

    @Override // android.view.View
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0.0f || height <= 0.0f) {
            return;
        }
        canvas.save();
        canvas.clipPath(this.clipPath);
        canvas.drawColor(this.isDark ? ViewCompat.MEASURED_STATE_MASK : -1);
        Bitmap bitmap = this.isDark ? this.logoDarkBmp : this.logoLightBmp;
        if (bitmap != null) {
            canvas.drawBitmap(bitmap, (Rect) null, this.dstRect, this.bmpPaint);
        }
        float f = this.density;
        float f2 = f * 11.0f;
        canvas.drawCircle(width - f2, f2, f * 4.5f, this.tintPaint);
        canvas.restore();
        float f3 = this.density;
        float f4 = 11.0f * f3;
        float f5 = width - f4;
        float f6 = f3 * 4.5f;
        canvas.drawCircle(f5, f4, f6, this.dotPaint);
        canvas.drawCircle(f5, f4, f6, this.dotRingPaint);
    }
}
