package app.demusic;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;

/* JADX INFO: loaded from: classes2.dex */
public final class Onboarding {
    private static final long ANIM_MS = 460;
    private static final String KEY_SEEN = "onboarding_seen";
    private static final int PAGE_BYPASS = 4;
    private static final int PAGE_DL = 3;
    private static final int PAGE_FAB = 1;
    private static final int PAGE_NOTIF = 2;
    private static final int PAGE_PERM = 6;
    private static final int PAGE_UPD = 5;
    private static final int PAGE_WELCOME = 0;
    private static final String PREFS = "dm";
    private static final int REQ_NOTIF = 4242;
    private static Onboarding current;
    private final MainActivity act;
    private ValueAnimator animator;
    private LinearLayout bottomBar;
    private final int cBg;
    private final int cCard;
    private final int cInk;
    private final int cMuted;
    private final int cOnInk;
    private final int cRipple;
    private LinearLayout dots;
    private boolean finished;
    private final boolean guide;
    private int notifTries;
    private FrameLayout overlay;
    private final int pageCount;
    private TextView permStatus;
    private Stage stage;
    private LinearLayout track;
    private final boolean withPerm;
    private final ArrayList<FrameLayout> pageViews = new ArrayList<>();
    private float position = 0.0f;
    private int step = 0;

    private Onboarding(MainActivity mainActivity, boolean z) {
        DmWindow.Palette palette;
        boolean z2 = false;
        this.act = mainActivity;
        this.guide = z;
        if (!z) {
            try {
                if (Build.VERSION.SDK_INT >= 33 && !canNotify()) {
                    z2 = true;
                }
            } catch (Throwable th) {
            }
        }
        this.withPerm = z2;
        this.pageCount = z2 ? 7 : 6;
        try {
            palette = DmWindow.palette(mainActivity.isDark);
        } catch (Throwable th2) {
            palette = null;
        }
        if (palette != null) {
            this.cBg = palette.getBg();
            this.cCard = palette.getCard();
            this.cInk = palette.getInk();
            this.cMuted = palette.getMuted();
            this.cOnInk = palette.getOnInk();
            this.cRipple = palette.getRipple();
            return;
        }
        boolean z3 = mainActivity.isDark;
        this.cBg = z3 ? -15592940 : -592136;
        this.cCard = z3 ? -14869214 : -1;
        this.cInk = z3 ? -855308 : -15395558;
        this.cMuted = z3 ? -6645084 : -9671560;
        this.cOnInk = z3 ? -15395558 : -1;
        this.cRipple = z3 ? 872415231 : 570425344;
    }

    public static void showIfNeeded(Activity activity) {
        if (!(activity instanceof MainActivity) || current != null) {
            return;
        }
        try {
            if (activity.getSharedPreferences(PREFS, 0).getBoolean(KEY_SEEN, false)) {
                return;
            }
            show((MainActivity) activity, false);
        } catch (Throwable th) {
        }
    }

    public static boolean needsFirstRun(Context context) {
        try {
            return !context.getSharedPreferences(PREFS, 0).getBoolean(KEY_SEEN, false);
        } catch (Throwable th) {
            return false;
        }
    }

    public static void showGuide(Activity activity) {
        if (!(activity instanceof MainActivity) || current != null) {
            return;
        }
        show((MainActivity) activity, true);
    }

    public static boolean back(Activity activity) {
        Onboarding onboarding = current;
        if (onboarding == null || onboarding.act != activity || onboarding.finished) {
            return false;
        }
        if (onboarding.step > 0) {
            onboarding.go(onboarding.step - 1);
        } else {
            onboarding.finish();
        }
        return true;
    }

    public static boolean isShowing() {
        return current != null;
    }

    public static void detach(Activity activity) {
        Onboarding onboarding = current;
        if (onboarding == null || onboarding.act != activity) {
            return;
        }
        current = null;
        onboarding.finished = true;
        if (onboarding.act.fab != null) onboarding.act.fab.setVisibility(View.VISIBLE);
        try {
            if (onboarding.overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) onboarding.overlay.getParent()).removeView(onboarding.overlay);
            }
        } catch (Throwable th) {
        }
    }

    private static void show(MainActivity mainActivity, boolean z) {
        try {
            if (mainActivity.root == null) {
                return;
            }
            // The guide is full screen: the floating button must not float above it or open menus over it.
            if (mainActivity.fab != null) mainActivity.fab.setVisibility(View.GONE);
            Onboarding onboarding = new Onboarding(mainActivity, z);
            onboarding.build();
            current = onboarding;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            current = null;
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public boolean canNotify() {
        return Build.VERSION.SDK_INT < 33 || this.act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == 0;
    }

    private int dp(float f) {
        return Math.round(f * this.act.getResources().getDisplayMetrics().density);
    }

    private void build() {
        this.overlay = new FrameLayout(this.act);
        this.overlay.setBackgroundColor(this.cBg);
        this.overlay.setClickable(true);
        this.overlay.setFocusable(true);
        this.act.root.addView(this.overlay, new FrameLayout.LayoutParams(-1, -1));
        applyInsets();
        LinearLayout linearLayout = new LinearLayout(this.act);
        linearLayout.setOrientation(1);
        linearLayout.setPadding(dp(20.0f), dp(10.0f), dp(20.0f), dp(12.0f));
        this.overlay.addView(linearLayout, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout linearLayout2 = new LinearLayout(this.act);
        linearLayout2.setOrientation(0);
        linearLayout2.setGravity(16);
        linearLayout2.addView(text("DEMUSIC+", 20.0f, this.cInk, true), new LinearLayout.LayoutParams(0, -2, 1.0f));
        this.dots = new LinearLayout(this.act);
        this.dots.setOrientation(0);
        this.dots.setGravity(17);
        linearLayout2.addView(this.dots, new LinearLayout.LayoutParams(-2, -2));
        linearLayout.addView(linearLayout2, new LinearLayout.LayoutParams(-1, -2));
        this.stage = new Stage();
        this.stage.setClipChildren(true);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, 0, 1.0f);
        layoutParams.topMargin = dp(14.0f);
        linearLayout.addView(this.stage, layoutParams);
        this.track = new LinearLayout(this.act);
        this.track.setOrientation(0);
        this.stage.addView(this.track, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < this.pageCount; i++) {
            FrameLayout frameLayout = new FrameLayout(this.act);
            frameLayout.addView(buildPage(i), new FrameLayout.LayoutParams(-1, -1));
            this.track.addView(frameLayout, new LinearLayout.LayoutParams(0, -1, 1.0f));
            this.pageViews.add(frameLayout);
        }
        this.stage.addView(fade(true), new FrameLayout.LayoutParams(dp(26.0f), -1, 3));
        this.stage.addView(fade(false), new FrameLayout.LayoutParams(dp(26.0f), -1, 5));
        this.bottomBar = new LinearLayout(this.act);
        this.bottomBar.setOrientation(0);
        this.bottomBar.setGravity(16);
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-1, -2);
        layoutParams2.topMargin = dp(10.0f);
        linearLayout.addView(this.bottomBar, layoutParams2);
        renderChrome();
        // Slides in from the edge opposite to the floating button (bottom when the button is near the top).
        MainActivity.Anchor a = this.act.windowAnchor();
        int h = this.act.root.getHeight();
        this.overlay.setAlpha(0.0f);
        this.overlay.setTranslationY((a.fromBottom ? 1f : -1f) * Math.max(dp(60.0f), h * 0.3f));
        this.overlay.animate().alpha(1.0f).translationY(0.0f).setDuration(ANIM_MS).setInterpolator(new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)).start();
        this.stage.post(new Runnable() { // from class: app.demusic.Onboarding.1
            @Override // java.lang.Runnable
            public void run() {
                Onboarding.this.setPosition(Onboarding.this.position);
            }
        });
    }

    private View fade(boolean z) {
        View view = new View(this.act);
        view.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{z ? this.cBg : 0, z ? 0 : this.cBg}));
        return view;
    }

    private int systemDimen(String name) {
        try {
            Resources r = this.act.getResources();
            int id = r.getIdentifier(name, "dimen", "android");
            return id <= 0 ? 0 : r.getDimensionPixelSize(id);
        } catch (Throwable th) {
            return 0;
        }
    }

    private void applyInsets() {
        this.overlay.setPadding(0, systemDimen("status_bar_height"), 0, systemDimen("navigation_bar_height"));
    }

    private TextView text(String str, float f, int i, boolean z) {
        TextView textView = new TextView(this.act);
        if (str == null) {
            str = "";
        }
        textView.setText(str);
        textView.setTextSize(f);
        textView.setTextColor(i);
        textView.setLineSpacing(0.0f, 1.18f);
        textView.setPadding(0, 0, 0, 0);
        DmWindow.dmFont(textView);
        if (z) {
            textView.setTypeface(textView.getTypeface(), 1);
        }
        return textView;
    }

    private GradientDrawable rounded(int i, float f) {
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setShape(0);
        gradientDrawable.setColor(i);
        gradientDrawable.setCornerRadius(dp(f));
        return gradientDrawable;
    }

    private Drawable ripple(Drawable drawable) {
        try {
            return new RippleDrawable(ColorStateList.valueOf(this.cRipple), drawable, rounded(-1, 16.0f));
        } catch (Throwable th) {
            return drawable != null ? drawable : rounded(this.cCard, 16.0f);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void haptic() {
        try {
            this.overlay.performHapticFeedback(1);
        } catch (Throwable th) {
        }
    }

    private View buildPage(int i) {
        String str;
        String str2;
        int i2;
        LinearLayout linearLayout = new LinearLayout(this.act);
        linearLayout.setOrientation(1);
        linearLayout.setGravity(1);
        linearLayout.setPadding(dp(4.0f), dp(6.0f), dp(4.0f), dp(6.0f));
        switch (i) {
            case 1:
                str = "Она всегда поверх экрана — это главная кнопка приложения";
                str2 = "Круглая кнопка-логотип";
                i2 = 1;
                break;
            case 2:
                str = "Управляйте воспроизведением, не открывая приложение";
                str2 = "Уведомление плеера";
                i2 = 2;
                break;
            case 3:
                i2 = 3;
                str2 = "Скачивание песен";
                str = "Песни сохраняются в папку Music/DEMUSIC+";
                break;
            case 4:
                i2 = 4;
                str2 = "Обход блокировок";
                str = "Движок VelaMirel работает без VPN";
                break;
            case 5:
                i2 = 5;
                str2 = "Обновления";
                str = "Приложение проверяет их само";
                break;
            case 6:
                str = "Разрешите уведомления, чтобы управлять плеером с экрана блокировки и видеть прогресс скачивания";
                str2 = "Уведомления";
                i2 = 6;
                break;
            default:
                str = "YouTube Music в приложении: без рекламы, с фоновым воспроизведением, управлением из уведомления и скачиванием песен.";
                str2 = "Добро пожаловать в DEMUSIC+!";
                i2 = 0;
                break;
        }
        ObIcon obIcon = new ObIcon(this.act, i2, this.cInk);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(dp(72.0f), dp(72.0f));
        layoutParams.gravity = 1;
        layoutParams.bottomMargin = dp(14.0f);
        linearLayout.addView(obIcon, layoutParams);
        linearLayout.addView(text(str2, 25.0f, this.cInk, true), new LinearLayout.LayoutParams(-2, -2));
        TextView textViewText = text(str, 15.0f, this.cMuted, false);
        textViewText.setGravity(1);
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-2, -2);
        layoutParams2.topMargin = dp(8.0f);
        linearLayout.addView(textViewText, layoutParams2);
        if (i == 6) {
            this.permStatus = text("", 15.0f, this.cInk, true);
            this.permStatus.setGravity(1);
            LinearLayout.LayoutParams layoutParams3 = new LinearLayout.LayoutParams(-2, -2);
            layoutParams3.topMargin = dp(14.0f);
            linearLayout.addView(this.permStatus, layoutParams3);
            updatePermStatus();
        }
        Object[][] objArrRowsFor = rowsFor(i);
        linearLayout.addView(new View(this.act), new LinearLayout.LayoutParams(-2, dp(16.0f)));
        int i3 = 0;
        while (i3 < objArrRowsFor.length) {
            LinearLayout.LayoutParams layoutParams4 = new LinearLayout.LayoutParams(-1, -2);
            layoutParams4.bottomMargin = i3 == objArrRowsFor.length - 1 ? 0 : dp(8.0f);
            linearLayout.addView(row(((Integer) objArrRowsFor[i3][0]).intValue(), (String) objArrRowsFor[i3][1], (String) objArrRowsFor[i3][2]), layoutParams4);
            i3++;
        }
        ScrollView scrollView = new ScrollView(this.act);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setFillViewport(true);
        scrollView.addView(linearLayout, new FrameLayout.LayoutParams(-1, -2));
        return scrollView;
    }

    private Object[][] rowsFor(int i) {
        switch (i) {
            case 1:
                return new Object[][]{new Object[]{7, "Касание — меню", "Стратегии обхода, скачивание, инструкция и обновления"}, new Object[]{8, "Удерживание — скачивание", "Открывает окно загрузки текущей песни"}, new Object[]{9, "Можно перетаскивать", "Переместите кнопку в удобное место экрана"}};
            case 2:
                return new Object[][]{new Object[]{11, "Назад · Пауза · Вперёд", "Переключение треков и пауза прямо в уведомлении"}, new Object[]{10, "Сердечко — лайк", "Добавляет текущую песню в «Любимые»"}, new Object[]{0, "Логотип — стоп", "Останавливает песню и убирает уведомление"}};
            case 3:
                return new Object[][]{new Object[]{8, "Удержите логотип", "Выберите качество и нажмите «Скачать»"}, new Object[]{12, "До трёх песен одновременно", "Остальные встают в очередь и качаются по очереди"}, new Object[]{13, "Прогресс и отмена", "В уведомлении видно, сколько осталось; загрузку можно отменить"}};
            case 4:
                return new Object[][]{new Object[]{16, "Автопилот", "Сам подбирает стратегию и запоминает её для вашей сети"}, new Object[]{14, "Ручной режим", "Методы и свои флаги — в меню «Стратегии»"}, new Object[]{15, "Не мешает другим", "При включённом VPN трафик идёт напрямую; без музыки в фоне движок спит"}};
            case 5:
            default:
                return new Object[][]{new Object[]{16, "Проверка при запуске", "Не чаще раза в 6 часов, бесплатно и без рекламы"}, new Object[]{0, "Установка из приложения", "Скачанное обновление открывается системным установщиком"}, new Object[]{7, "Вручную", "Меню → «Проверить обновления»"}};
            case 6:
                return new Object[][]{new Object[]{6, "Плеер", "Кнопки треков, пауза и лайк на экране блокировки"}, new Object[]{3, "Загрузки", "Прогресс, остаток и кнопка «Отменить»"}};
        }
    }

    private View row(int i, String str, String str2) {
        LinearLayout linearLayout = new LinearLayout(this.act);
        linearLayout.setOrientation(0);
        linearLayout.setGravity(8388659);
        linearLayout.setPadding(dp(14.0f), dp(13.0f), dp(14.0f), dp(13.0f));
        linearLayout.setBackground(rounded(this.cCard, 16.0f));
        View obIcon = new ObIcon(this.act, i, this.cInk);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(dp(24.0f), dp(24.0f));
        layoutParams.rightMargin = dp(14.0f);
        layoutParams.topMargin = dp(1.0f);
        linearLayout.addView(obIcon, layoutParams);
        LinearLayout linearLayout2 = new LinearLayout(this.act);
        linearLayout2.setOrientation(1);
        linearLayout2.addView(text(str, 15.0f, this.cInk, true), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-2, -2);
        layoutParams2.topMargin = dp(2.0f);
        linearLayout2.addView(text(str2, 13.5f, this.cMuted, false), layoutParams2);
        linearLayout.addView(linearLayout2, new LinearLayout.LayoutParams(0, -2, 1.0f));
        return linearLayout;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void updatePermStatus() {
        if (this.permStatus == null) {
            return;
        }
        boolean zCanNotify = canNotify();
        this.permStatus.setText(zCanNotify ? "Разрешены" : "Пока не разрешены");
        this.permStatus.setTextColor(zCanNotify ? -13722021 : this.cMuted);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void renderChrome() {
        String str;
        this.dots.removeAllViews();
        int i = 0;
        while (true) {
            if (i >= this.pageCount) {
                break;
            }
            View view = new View(this.act);
            boolean z = i == this.step;
            view.setBackground(rounded(z ? this.cInk : this.cMuted & 1728053247, 4.0f));
            LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(dp(z ? 18.0f : 7.0f), dp(7.0f));
            layoutParams.leftMargin = dp(3.0f);
            layoutParams.rightMargin = dp(3.0f);
            this.dots.addView(view, layoutParams);
            i++;
        }
        this.bottomBar.removeAllViews();
        boolean z2 = this.step == this.pageCount - 1;
        boolean z3 = this.withPerm && this.step == 6;
        if (this.step > 0) {
            TextView textViewText = text("‹ Назад", 15.0f, this.cMuted, false);
            textViewText.setPadding(dp(4.0f), dp(12.0f), dp(14.0f), dp(12.0f));
            textViewText.setBackground(ripple(null));
            textViewText.setOnClickListener(new View.OnClickListener() { // from class: app.demusic.Onboarding.2
                @Override // android.view.View.OnClickListener
                public void onClick(View view2) {
                    Onboarding.this.haptic();
                    Onboarding.this.go(Onboarding.this.step - 1);
                }
            });
            this.bottomBar.addView(textViewText, new LinearLayout.LayoutParams(-2, -2));
        }
        if (z3 && !canNotify()) {
            this.bottomBar.addView(button("Пропустить", false, new Runnable() { // from class: app.demusic.Onboarding.3
                @Override // java.lang.Runnable
                public void run() {
                    Onboarding.this.finish();
                }
            }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        }
        if (this.step == 0) {
            str = "Начать";
        } else if (z3 && !canNotify()) {
            str = "Разрешить";
        } else if (z2) {
            str = "Готово";
        } else {
            str = "Далее";
        }
        this.bottomBar.addView(button(str, true, new Runnable() { // from class: app.demusic.Onboarding.4
            @Override // java.lang.Runnable
            public void run() {
                Onboarding.this.next();
            }
        }), new LinearLayout.LayoutParams(0, -2, 1.4f));
    }

    private TextView button(String str, boolean z, final Runnable runnable) {
        TextView textViewText = text(str, 15.0f, z ? this.cOnInk : this.cInk, true);
        textViewText.setGravity(17);
        textViewText.setPadding(dp(10.0f), dp(14.0f), dp(10.0f), dp(14.0f));
        textViewText.setBackground(ripple(rounded(z ? this.cInk : this.cCard, 16.0f)));
        textViewText.setOnClickListener(new View.OnClickListener() { // from class: app.demusic.Onboarding.5
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                Onboarding.this.haptic();
                runnable.run();
            }
        });
        return textViewText;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void next() {
        if ((this.withPerm && this.step == 6) && !canNotify()) {
            this.notifTries++;
            try {
                this.act.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            } catch (Throwable th) {
            }
            this.stage.postDelayed(new Runnable() { // from class: app.demusic.Onboarding.6
                @Override // java.lang.Runnable
                public void run() {
                    if (!Onboarding.this.finished) {
                        if (!Onboarding.this.canNotify() && Onboarding.this.notifTries >= 2) {
                            try {
                                Intent intent = new Intent("android.settings.APP_NOTIFICATION_SETTINGS");
                                intent.putExtra("android.provider.extra.APP_PACKAGE", Onboarding.this.act.getPackageName());
                                intent.addFlags(268435456);
                                Onboarding.this.act.startActivity(intent);
                                DlHelper.infoToast(Onboarding.this.act, "Открываю настройки Android — разрешите уведомления для DEMUSIC+");
                            } catch (Throwable th2) {
                                DlHelper.infoToast(Onboarding.this.act, "Разрешите уведомления в настройках приложения");
                            }
                        }
                        Onboarding.this.updatePermStatus();
                        Onboarding.this.renderChrome();
                    }
                }
            }, 900L);
        } else if (this.step >= this.pageCount - 1) {
            finish();
        } else {
            go(this.step + 1);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void go(int i) {
        if (i < 0 || i >= this.pageCount || this.finished) {
            return;
        }
        if (this.animator != null) {
            this.animator.cancel();
            this.animator = null;
        }
        this.step = i;
        renderChrome();
        if (this.stage.getWidth() == 0) {
            this.position = i;
            return;
        }
        float f = this.position;
        float f2 = i;
        float fAbs = Math.abs(f2 - f);
        if (fAbs < 0.001f) {
            setPosition(f2);
            return;
        }
        ValueAnimator valueAnimatorOfFloat = ValueAnimator.ofFloat(f, f2);
        valueAnimatorOfFloat.setDuration(Math.max(180L, (long) (Math.min(1.0f, fAbs) * 460.0f)));
        valueAnimatorOfFloat.setInterpolator(new PathInterpolator(0.22f, 0.8f, 0.2f, 1.0f));
        valueAnimatorOfFloat.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() { // from class: app.demusic.Onboarding.7
            @Override // android.animation.ValueAnimator.AnimatorUpdateListener
            public void onAnimationUpdate(ValueAnimator valueAnimator) {
                Onboarding.this.setPosition(((Float) valueAnimator.getAnimatedValue()).floatValue());
            }
        });
        this.animator = valueAnimatorOfFloat;
        valueAnimatorOfFloat.start();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void setPosition(float f) {
        this.position = f;
        int width = this.stage.getWidth();
        if (width == 0) {
            return;
        }
        this.track.setTranslationX((-f) * width);
        for (int i = 0; i < this.pageViews.size(); i++) {
            FrameLayout frameLayout = this.pageViews.get(i);
            float fMin = Math.min(1.0f, Math.abs(i - f));
            frameLayout.setAlpha(1.0f - (0.55f * fMin));
            float f2 = 1.0f - (fMin * 0.05f);
            frameLayout.setScaleX(f2);
            frameLayout.setScaleY(f2);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void finish() {
        if (this.finished) {
            return;
        }
        this.finished = true;
        try {
            this.act.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_SEEN, true).apply();
        } catch (Throwable th) {
        }
        if (this.act.fab != null) this.act.fab.setVisibility(View.VISIBLE);
        final FrameLayout frameLayout = this.overlay;
        current = null;
        frameLayout.animate().alpha(0.0f).setDuration(220L).withEndAction(new Runnable() { // from class: app.demusic.Onboarding.8
            @Override // java.lang.Runnable
            public void run() {
                try {
                    Onboarding.this.act.root.removeView(frameLayout);
                } catch (Throwable th2) {
                }
            }
        }).start();
        if (!this.guide) {
            DlHelper.infoToast(this.act, "Готово! Коснитесь круглого логотипа — это меню приложения");
        }
    }

    private final class Stage extends FrameLayout {
        private boolean decided;
        private float downX;
        private float downY;
        private boolean dragging;
        private final int slop;
        private float startPosition;
        private VelocityTracker velocity;

        Stage() {
            super(Onboarding.this.act);
            this.slop = ViewConfiguration.get(Onboarding.this.act).getScaledTouchSlop();
        }

        private void begin(MotionEvent motionEvent) {
            this.downX = motionEvent.getX();
            this.downY = motionEvent.getY();
            this.dragging = false;
            this.decided = false;
            this.startPosition = Onboarding.this.position;
            if (Onboarding.this.animator != null) {
                Onboarding.this.animator.cancel();
                Onboarding.this.animator = null;
            }
            obtain(motionEvent);
        }

        private void decide(MotionEvent motionEvent) {
            if (this.decided) {
                return;
            }
            float x = motionEvent.getX() - this.downX;
            float y = motionEvent.getY() - this.downY;
            if (Math.abs(x) > this.slop || Math.abs(y) > this.slop) {
                this.decided = true;
                this.dragging = Math.abs(x) > Math.abs(y) * 1.2f;
            }
        }

        @Override // android.view.ViewGroup
        public boolean onInterceptTouchEvent(MotionEvent motionEvent) {
            switch (motionEvent.getActionMasked()) {
                case 0:
                    begin(motionEvent);
                    return false;
                case 1:
                case 3:
                    release(motionEvent);
                    return false;
                case 2:
                    decide(motionEvent);
                    if (this.dragging) {
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        }

        @Override // android.view.View
        public boolean onTouchEvent(MotionEvent motionEvent) {
            switch (motionEvent.getActionMasked()) {
                case 0:
                    begin(motionEvent);
                    break;
                case 1:
                case 3:
                    if (this.velocity != null) {
                        this.velocity.addMovement(motionEvent);
                    }
                    release(motionEvent);
                    break;
                case 2:
                    decide(motionEvent);
                    if (this.velocity != null) {
                        this.velocity.addMovement(motionEvent);
                    }
                    if (this.dragging && getWidth() > 0) {
                        Onboarding.this.setPosition(clamp(this.startPosition + ((this.downX - motionEvent.getX()) / getWidth())));
                    }
                    break;
            }
            return true;
        }

        private void obtain(MotionEvent motionEvent) {
            if (this.velocity != null) {
                this.velocity.recycle();
            }
            this.velocity = VelocityTracker.obtain();
            this.velocity.addMovement(motionEvent);
        }

        private float clamp(float f) {
            return Math.max(-0.12f, Math.min((Onboarding.this.pageCount - 1) + 0.12f, f));
        }

        private void release(MotionEvent motionEvent) {
            float xVelocity = 0.0f;
            if (this.velocity != null) {
                try {
                    this.velocity.computeCurrentVelocity(1000);
                    xVelocity = this.velocity.getXVelocity();
                } catch (Throwable th) {
                }
                this.velocity.recycle();
                this.velocity = null;
            }
            int i = Onboarding.this.step;
            if (this.dragging) {
                float f = Onboarding.this.position - this.startPosition;
                if (f < -0.25f || (f < -0.05f && xVelocity > 600.0f)) {
                    i = Onboarding.this.step - 1;
                } else if (f > 0.25f || (f > 0.05f && xVelocity < -600.0f)) {
                    i = Onboarding.this.step + 1;
                }
            }
            this.dragging = false;
            this.decided = true;
            Onboarding.this.go(Math.max(0, Math.min(Onboarding.this.pageCount - 1, i)));
        }
    }
}
