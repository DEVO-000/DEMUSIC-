package app.demusic;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewPropertyAnimator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * All floating windows of the app (menu, strategies, custom flags, download, about, memory).
 * A window always opens from the edge opposite to the floating button and is capped so it never
 * covers the button; the button stays visible and tappable (tap = close).
 */
public final class DmWindow {
    static final int COLOR_BRAND = 0xFFFF2D55;
    static final int COLOR_BRAND2 = 0xFFFF6B9D;
    static final int COLOR_DANGER = 0xFFE5484D;
    static final int COLOR_OK = 0xFF34C759;
    static final int COLOR_WARN = 0xFFF5A524;
    private static Typeface dmTypeface;

    private final MainActivity activity;
    private LinearLayout aboutCard;
    private LinearLayout customCard;
    private LinearLayout dlBtnRow;
    private ImageView dlHeart;
    private LinearLayout dlList;
    private ProgressBar dlProgress;
    private TextView dlStatus;
    private TextView dlSubtitle;
    private LinearLayout downloadCard;
    private List<DownloadService.Fmt> formats;
    private LinearLayout menuCard;
    private LinearLayout memoryCard;
    private FrameLayout scrim;
    private LinearLayout strategyCard;
    private int selected = 0;
    private String dlTitle = "";
    private String dlArtist = "";
    private String dlVideoId = "";
    private AnchorWrap menuWrap;
    private AnchorWrap stratWrap;
    private AnchorWrap dlWrap;
    private AnchorWrap aboutWrap;
    private AnchorWrap customWrap;
    private AnchorWrap memoryWrap;
    private AnchorWrap openWrap;
    private boolean fabWasRotated;
    private final View.OnLayoutChangeListener rootLayoutListener = (v, l, t, r, b, ol, ot, or2, ob) -> relayoutOpen();

    // ------------------------------------------------------------------ fonts / palette

    public static void dmFont(TextView tv) {
        if (tv == null) return;
        try {
            Typeface tf = dmTypeface;
            if (tf == null) {
                tf = Typeface.createFromAsset(tv.getContext().getAssets(), "dm_font.ttf");
                dmTypeface = tf;
            }
            if (tf != null) tv.setTypeface(tf);
        } catch (Throwable ignored) {
        }
    }

    public static void dmFontStyled(TextView tv, int style) {
        if (tv == null) return;
        try {
            Typeface tf = dmTypeface;
            if (tf == null) {
                tf = Typeface.createFromAsset(tv.getContext().getAssets(), "dm_font.ttf");
                dmTypeface = tf;
            }
            if (tf != null) tv.setTypeface(tf, style);
        } catch (Throwable ignored) {
        }
    }

    public static final class Palette {
        final int bg;
        final int card;
        final int field;
        final int ink;
        final int muted;
        final int onInk;
        final int ripple;
        final int sheetBg;

        Palette(int bg, int sheetBg, int card, int field, int ink, int onInk, int muted, int ripple) {
            this.bg = bg;
            this.sheetBg = sheetBg;
            this.card = card;
            this.field = field;
            this.ink = ink;
            this.onInk = onInk;
            this.muted = muted;
            this.ripple = ripple;
        }

        public int getBg() {
            return bg;
        }

        public int getSheetBg() {
            return sheetBg;
        }

        public int getCard() {
            return card;
        }

        public int getField() {
            return field;
        }

        public int getInk() {
            return ink;
        }

        public int getOnInk() {
            return onInk;
        }

        public int getMuted() {
            return muted;
        }

        public int getRipple() {
            return ripple;
        }
    }

    public static Palette palette(boolean dark) {
        if (dark) {
            return new Palette(0xFF000000, 0xFF0D0D0D, 0xFF1B1B1B, 0xFF161616, 0xFFFFFFFF, 0xFF000000, 0xFF9B9B9B, Color.argb(42, 255, 255, 255));
        }
        return new Palette(0xFFFFFFFF, 0xFFFFFFFF, 0xFFE5E5E5, 0xFFF2F2F2, 0xFF000000, 0xFFFFFFFF, 0xFF6E6E6E, Color.argb(30, 0, 0, 0));
    }

    Palette palette() {
        return palette(activity.isDark);
    }

    DmWindow(MainActivity mainActivity) {
        this.activity = mainActivity;
        try {
            activity.root.addOnLayoutChangeListener(rootLayoutListener);
        } catch (Throwable ignored) {
        }
    }

    int dp(int i) {
        return activity.dp(i);
    }

    // ------------------------------------------------------------------ open / close

    private void ensureScrim() {
        if (scrim != null && scrim.getParent() == activity.root) return;
        FrameLayout s = new FrameLayout(activity);
        s.setBackgroundColor(0);
        s.setVisibility(View.GONE);
        s.setAlpha(0f);
        s.setElevation(dp(120));
        s.setClickable(true);
        s.setFocusable(false);
        s.setOnClickListener(v -> close());
        scrim = s;
        activity.root.addView(s, new FrameLayout.LayoutParams(-1, -1));
    }

    private List<AnchorWrap> allWraps() {
        List<AnchorWrap> l = new ArrayList<>();
        if (menuWrap != null) l.add(menuWrap);
        if (stratWrap != null) l.add(stratWrap);
        if (dlWrap != null) l.add(dlWrap);
        if (aboutWrap != null) l.add(aboutWrap);
        if (customWrap != null) l.add(customWrap);
        if (memoryWrap != null) l.add(memoryWrap);
        return l;
    }

    private void closeCardsOnly() {
        for (AnchorWrap w : allWraps()) MenuFx.closeMenu(w, null);
        openWrap = null;
        setFabOverWindow(false);
        LiquidGlassFab f = activity.fab;
        if (f != null) {
            f.animate().cancel();
            f.animate().alpha(1f).rotation(0f).setDuration(200L).start();
        }
        fabWasRotated = false;
    }

    public void close() {
        closeCardsOnly();
        FrameLayout s = scrim;
        if (s != null) {
            s.animate().cancel();
            s.animate().alpha(0f).setDuration(180L).setInterpolator(activity.getEase()).withEndAction(() -> scrim.setVisibility(View.GONE)).start();
        }
        hideKeyboard();
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && activity.getCurrentFocus() != null) imm.hideSoftInputFromWindow(activity.getCurrentFocus().getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
    }

    public boolean isOpen() {
        for (AnchorWrap w : allWraps()) {
            if (w.getVisibility() == View.VISIBLE) return true;
        }
        return false;
    }

    /** Opens a card: places it away from the floating button and animates it in from its edge. */
    private void openCard(AnchorWrap wrap) {
        if (wrap == null) return;
        ensureScrim();
        closeCardsOnly();
        openWrap = wrap;
        applyAnchor(wrap);
        scrim.animate().cancel();
        scrim.setVisibility(View.VISIBLE);
        scrim.animate().alpha(1f).setDuration(200L).setInterpolator(activity.getEase()).start();
        MenuFx.openMenu(wrap, activity.fab);
        fabWasRotated = true;
    }

    /** A "full" window covers the button's place: keep the button on top of it so it still closes the window. */
    private void setFabOverWindow(boolean over) {
        LiquidGlassFab f = activity.fab;
        if (f == null) return;
        try {
            f.setElevation(over ? activity.dp(170) : activity.dp(130));
            if (over) f.bringToFront();
        } catch (Throwable ignored) {
        }
    }

    /** Lays the window out next to the button (above or below it, wherever there is more room). */
    private void applyAnchor(AnchorWrap wrap) {
        MainActivity.Anchor a = activity.windowAnchor();
        int width = Math.max(dp(200), Math.min(dp(280), activity.root.getWidth() - dp(24)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, -2, a.gravity());
        lp.setMargins(a.alignStart ? a.sideMargin : 0, a.topMargin, a.alignStart ? 0 : a.sideMargin, a.bottomMargin);
        wrap.setMaxHeight(activity.windowMaxHeight(a));
        wrap.setAnchor(a.fromBottom());
        setFabOverWindow(a.full);
        ViewParent p = wrap.getParent();
        if (p instanceof FrameLayout) wrap.setLayoutParams(lp);
    }

    /** Re-anchor the open window when the root size changes (keyboard, rotation) or the button moved. */
    private void relayoutOpen() {
        AnchorWrap w = openWrap;
        if (w == null || w.getVisibility() != View.VISIBLE) return;
        MainActivity.Anchor a = activity.windowAnchor();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) w.getLayoutParams();
        lp.gravity = a.gravity();
        lp.setMargins(a.alignStart ? a.sideMargin : 0, a.topMargin, a.alignStart ? 0 : a.sideMargin, a.bottomMargin);
        w.setMaxHeight(activity.windowMaxHeight(a));
        w.setAnchor(a.fromBottom());
        setFabOverWindow(a.full);
        w.setLayoutParams(lp);
    }

    /** The floating button was dragged: keep the open window out of its way. */
    public void onFabMoved() {
        relayoutOpen();
    }

    /** The page switched light/dark while a window is open: keep the window, it only re-styles on the next open. */
    public void onThemeChanged() {
        AnchorWrap w = openWrap;
        if (w == null || w.getVisibility() != View.VISIBLE) return;
        if (menuCard != null) restyle(menuCard, 28);
    }

    public void onLikeChanged() {
        ImageView iv = dlHeart;
        if (iv != null) iv.setImageResource(PlaybackService.isLiked() ? R.drawable.ic_dm_heart : R.drawable.ic_dm_heart_border);
    }

    // ------------------------------------------------------------------ anchored, swipe-dismissable container

    /** FrameLayout with a height cap; the card inside scrolls when it does not fit. Swipe to dismiss along the anchor axis. */
    final class AnchorWrap extends FrameLayout {
        private int maxHeight;
        private boolean fromBottom = true;
        private final View card;
        private float downX, downY, startRawY, startY;
        private long t0;
        private boolean tracking;
        private final ScrollView scroll;

        AnchorWrap(Context context, View card, boolean fillViewport) {
            super(context);
            this.card = card;
            setElevation(dp(150));
            setClipToOutline(true);
            scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            scroll.setFillViewport(fillViewport);
            scroll.addView(card, new ViewGroup.LayoutParams(-1, -2));
            addView(scroll, new FrameLayout.LayoutParams(-1, -2));
            setVisibility(View.GONE);
            setAlpha(0f);
        }

        void setMaxHeight(int maxPx) {
            maxHeight = maxPx;
        }

        void setAnchor(boolean bottom) {
            fromBottom = bottom;
            MenuFx.anchor(this, bottom);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            // the same 28 dp rounding as the card inside
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 28f * view.getResources().getDisplayMetrics().density);
                }
            });
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int cap = MeasureSpec.getSize(heightSpec);
            if (maxHeight > 0) cap = Math.min(cap, maxHeight);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            if (getMeasuredHeight() > cap) setMeasuredDimension(getMeasuredWidth(), cap);
        }

        private boolean canSwipe() {
            return false;      // closing is by the floating button (or a tap outside), not by a swipe
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                startRawY = ev.getRawY();
                startY = ev.getY();
                t0 = System.currentTimeMillis();
                tracking = false;
            } else if (a == MotionEvent.ACTION_MOVE && !tracking) {
                float dy = ev.getY() - downY;
                float adx = Math.abs(ev.getX() - downX);
                boolean outward = fromBottom ? dy > dp(14) : dy < -dp(14);
                if (outward && Math.abs(dy) > adx * 1.2f && canSwipe()) {
                    tracking = true;
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_MOVE) {
                if (!tracking) {
                    float dy = ev.getY() - downY;
                    float adx = Math.abs(ev.getX() - downX);
                    boolean outward = fromBottom ? dy > dp(14) : dy < -dp(14);
                    if (outward && Math.abs(dy) > adx * 1.2f && canSwipe()) tracking = true;
                }
                if (tracking) {
                    float d = ev.getY() - startY;
                    float outward = fromBottom ? Math.max(0f, d) : Math.min(0f, d);
                    card.setTranslationY(outward);
                    card.setAlpha(Math.max(0.35f, 1f - Math.abs(outward) / (card.getHeight() * 1.6f)));
                }
                return tracking;
            }
            if ((a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL) || !tracking) return false;
            float raw = ev.getRawY() - startRawY;
            long dt = Math.max(1L, System.currentTimeMillis() - t0);
            boolean outwardNow = fromBottom ? raw > 0 : raw < 0;
            boolean far = Math.abs(raw) > card.getHeight() * 0.22f;
            boolean fast = Math.abs(raw) / dt > 0.7f;
            if (a != MotionEvent.ACTION_UP || !outwardNow || (!far && !fast)) {
                card.animate().translationY(0f).alpha(1f).setDuration(200L).setInterpolator(activity.getEase()).start();
            } else {
                card.animate().translationY(raw).alpha(0f).setDuration(140L).setInterpolator(activity.getEase()).withEndAction(DmWindow.this::close).start();
            }
            tracking = false;
            return true;
        }
    }

    private AnchorWrap wrap(View card, boolean fill) {
        return new AnchorWrap(activity, card, fill);
    }

    private void attach(AnchorWrap w) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(280), -2, Gravity.BOTTOM | Gravity.END);
        activity.root.addView(w, lp);
    }


    private LinearLayout baseCard(int radiusDp, int padL, int padT, int padR, int padB) {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(padL), dp(padT), dp(padR), dp(padB));
        GradientDrawable g = new GradientDrawable();
        g.setColor(palette().getSheetBg());
        g.setCornerRadius(dp(radiusDp));
        l.setBackground(g);
        return l;
    }

    private void restyle(View v, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(palette().getSheetBg());
        g.setCornerRadius(dp(radiusDp));
        v.setBackground(g);
    }

    // ------------------------------------------------------------------ menu

    public void showMenu() {
        if (menuWrap == null) {
            menuCard = baseCard(28, 14, 14, 14, 14);
            menuWrap = wrap(menuCard, false);
            attach(menuWrap);
        }
        closeCardsOnly();
        menuCard.removeAllViews();
        restyle(menuCard, 28);
        Palette p = palette();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(pillButton("Обновить", p.getCard(), p.getInk(), () -> {
            close();
            activity.reload();
        }), new LinearLayout.LayoutParams(0, dp(42), 1f));
        ((LinearLayout.LayoutParams) row.getChildAt(0).getLayoutParams()).setMarginEnd(dp(6));
        row.addView(pillButton("На главную", p.getCard(), p.getInk(), () -> {
            close();
            activity.goHome();
        }), new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.bottomMargin = dp(4);
        menuCard.addView(row, rowLp);
        addMenuRow(menuCard, "Скачать песню", "Текущий трек", () -> activity.openDownloadWindow());
        addMenuRow(menuCard, "Стратегии VelaMirel", activity.currentStrategyText(), this::showStrategies);
        addMenuRow(menuCard, "Поиск стратегии", TimeStrategy.describe(activity) + " · переподбор", () -> {
            close();
            activity.autoFindStrategy();
        });
        addMenuRow(menuCard, "Строка состояния", MainActivity.immersiveWanted(activity) ? "Скрыта · нажать, чтобы показать" : "Показана · нажать, чтобы скрыть", () -> {
            close();
            activity.toggleImmersive();
        });
        if (activity.isDetubeInstalled()) {
            addMenuRow(menuCard, "Открыть DeTube+ (YouTube)", "", () -> {
                close();
                activity.openDetube();
            });
        }
        addMenuRow(menuCard, "Проверить обновления", AppUpdate.menuSubtitle(activity), new MenuActions.UpdateCheck(this, activity));
        addMenuRow(menuCard, "О приложении", "Версия " + MainActivity.VERSION, this::showAbout);
        LinearLayout seekRow = new LinearLayout(activity);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.addView(pillButton("−15 с", p.getCard(), p.getInk(), () -> activity.seekBy(-15)), new LinearLayout.LayoutParams(0, dp(40), 1f));
        ((LinearLayout.LayoutParams) seekRow.getChildAt(0).getLayoutParams()).setMarginEnd(dp(6));
        seekRow.addView(pillButton("+15 с", p.getCard(), p.getInk(), () -> activity.seekBy(15)), new LinearLayout.LayoutParams(0, dp(40), 1f));
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(-1, -2);
        seekLp.topMargin = dp(10);
        seekLp.bottomMargin = dp(2);
        menuCard.addView(seekRow, seekLp);
        openCard(menuWrap);
    }

    // ------------------------------------------------------------------ strategies

    public void showStrategies() {
        if (stratWrap == null) {
            strategyCard = baseCard(28, 14, 14, 14, 14);
            stratWrap = wrap(strategyCard, false);
            attach(stratWrap);
        }
        strategyCard.removeAllViews();
        restyle(strategyCard, 28);
        strategyCard.addView(header("Стратегии VelaMirel"), new LinearLayout.LayoutParams(-2, -2));
        if (activity.vpnRouted) {
            TextView tv = new TextView(activity);
            dmFont(tv);
            tv.setText("Активен системный VPN — трафик идёт напрямую, обход не используется");
            tv.setTextColor(COLOR_WARN);
            tv.setTextSize(11.5f);
            strategyCard.addView(tv, padParams(10, 0, 10, 10));
        }
        addMenuRow(strategyCard, "Поиск стратегии", "Автопилот VelaMirel · переподбор", () -> {
            close();
            activity.autoFindStrategy();
        });
        String customArgs = activity.getCustomArgs();
        boolean hasCustom = !customArgs.isEmpty();
        String customSub = !hasCustom ? "Своя строка стратегии" : customArgs.length() > 40 ? customArgs.substring(0, 40) + "…" : customArgs;
        addMenuRow(strategyCard, "Свои флаги DPI…", customSub, this::showCustomArgs);
        boolean direct = !Bypass.isAlive() || activity.vpnRouted;
        addStrategyRow(strategyCard, "Прямое соединение (без обхода)", direct, () -> {
            close();
            activity.useDirectConnection();
        });
        if (hasCustom) {
            addStrategyRow(strategyCard, "Свои флаги", !direct && "Свои флаги".equals(Bypass.getActiveLabel()), () -> {
                close();
                activity.useCustomArgs(activity.getCustomArgs());
            });
        }
        for (final Bypass.Preset preset : RemoteStrategies.load(activity)) {
            addStrategyRow(strategyCard, preset.getLabel(), !direct && preset.getLabel().equals(Bypass.getActiveLabel()), () -> {
                close();
                activity.useStrategy(preset);
            });
        }
        openCard(stratWrap);
    }

    // ------------------------------------------------------------------ remembered strategies

    private void showMemory() {
        if (memoryWrap == null) {
            memoryCard = baseCard(26, 20, 18, 20, 18);
            memoryWrap = wrap(memoryCard, false);
            attach(memoryWrap);
        }
        memoryCard.removeAllViews();
        restyle(memoryCard, 26);
        Palette p = palette();
        memoryCard.addView(header("Запомненные стратегии", p), new LinearLayout.LayoutParams(-2, -2));
        TextView intro = new TextView(activity);
        dmFont(intro);
        intro.setText("Приложение запоминает, какая стратегия сработала для каждой сети и времени суток, и в следующий раз начинает сразу с неё.");
        intro.setTextColor(p.getMuted());
        intro.setTextSize(13f);
        memoryCard.addView(intro, padParams(0, 8, 0, 0));
        String[] nets = {"wifi", "cell", "other"};
        String[] buckets = {"utro", "den", "vecher", "noch"};
        for (String net : nets) {
            for (String b : buckets) {
                String label = TimeStrategy.netLabel(net) + " · " + TimeStrategy.bucketLabel(b);
                String value;
                String m = TimeStrategy.rememberedFor(activity, net, b);
                if (m == null) {
                    value = "—";
                } else if (m.startsWith("method:")) {
                    value = m.substring(7);
                } else {
                    value = m;
                }
                addMenuRow(memoryCard, label, value.isEmpty() ? "—" : value, null);
            }
        }
        memoryCard.addView(pillButton("OK", COLOR_BRAND, -1, this::close), padParams(0, 16, 0, 0));
        if (memoryCard.getChildCount() == 0) return;
        openCard(memoryWrap);
    }

    // ------------------------------------------------------------------ custom flags

    public void showCustomArgs() {
        if (customWrap == null) {
            customCard = baseCard(26, 14, 14, 14, 14);
            customWrap = wrap(customCard, false);
            attach(customWrap);
        }
        customCard.removeAllViews();
        restyle(customCard, 26);
        Palette p = palette();
        customCard.addView(header("Свои флаги DPI", p), new LinearLayout.LayoutParams(-2, -2));
        TextView intro = new TextView(activity);
        dmFont(intro);
        intro.setText("Строка стратегии DPI для движка VelaMirel (подходит синтаксис списков ByeByeDPI; лишние -i, -p и кавычки убираются автоматически).");
        intro.setTextColor(p.getMuted());
        intro.setTextSize(11.5f);
        customCard.addView(intro, padParams(10, 0, 10, 8));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        final EditText edit = new EditText(activity);
        dmFont(edit);
        String customArgs = activity.getCustomArgs();
        edit.setHint("-d1 -s4 -As -q1+s …");
        edit.setText(customArgs.isEmpty() ? RemoteStrategies.CUSTOM_EXAMPLE : customArgs);
        edit.setTextColor(p.getInk());
        edit.setHintTextColor(p.getMuted());
        edit.setTextSize(13.5f);
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable field = new GradientDrawable();
        field.setCornerRadius(dp(16));
        field.setColor(p.getField());
        edit.setBackground(field);
        edit.setMaxLines(5);
        edit.setSingleLine(false);
        edit.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        col.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout pasteRow = new LinearLayout(activity);
        pasteRow.setOrientation(LinearLayout.HORIZONTAL);
        pasteRow.addView(pillButton("Вставить из буфера", p.getCard(), p.getInk(), () -> {
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = cm == null ? null : cm.getPrimaryClip();
                if (clip == null || clip.getItemCount() <= 0) return;
                CharSequence text = clip.getItemAt(0).coerceToText(activity);
                if (text == null) return;
                edit.setText(text.toString());
                edit.setSelection(edit.getText().length());
            } catch (Throwable ignored) {
            }
        }), new LinearLayout.LayoutParams(-1, dp(38)));
        col.addView(pasteRow, padParams(0, 8, 0, 0));
        customCard.addView(col, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.addView(pillButton("Применить", COLOR_BRAND, -1, () -> {
            close();
            activity.useCustomArgs(edit.getText().toString());
        }), new LinearLayout.LayoutParams(0, dp(42), 1f));
        ((LinearLayout.LayoutParams) btnRow.getChildAt(0).getLayoutParams()).setMarginEnd(dp(6));
        btnRow.addView(pillButton("Отмена", p.getCard(), p.getInk(), this::close), new LinearLayout.LayoutParams(0, dp(42), 1f));
        customCard.addView(btnRow, padParams(0, 10, 0, 0));
        openCard(customWrap);
        edit.requestFocus();
        edit.postDelayed(() -> showKeyboard(edit), 120L);
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                edit.setSelection(s.length());
            }
        });
    }

    private void showKeyboard(View v) {
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(v, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        } catch (Throwable ignored) {
        }
        relayoutOpen();
    }

    // ------------------------------------------------------------------ download

    public void showDownload(final String videoId, String title, String artist) {
        if (dlWrap == null) {
            buildDownloadCard();
        }
        this.dlVideoId = videoId == null ? "" : videoId;
        this.dlTitle = title == null ? "" : title;
        this.dlArtist = artist == null ? "" : artist;
        this.formats = DownloadService.quickFormats(videoId == null ? "" : videoId);
        this.selected = 0;
        StringBuilder sb = new StringBuilder();
        if (!dlArtist.isEmpty()) sb.append(dlArtist).append(" — ");
        sb.append(dlTitle.isEmpty() ? dlVideoId : dlTitle);
        dlSubtitle.setText(sb.toString());
        restyle(downloadCard, 28);
        if (dlHeart != null) dlHeart.setImageResource(PlaybackService.isLiked() ? R.drawable.ic_dm_heart : R.drawable.ic_dm_heart_border);
        dlList.removeAllViews();
        dlList.setVisibility(View.VISIBLE);
        dlBtnRow.setVisibility(View.VISIBLE);
        if (dlBtnRow.getChildCount() > 0) dlBtnRow.getChildAt(0).setVisibility(View.VISIBLE);
        if (reportBtn != null) reportBtn.setVisibility(View.GONE);
        dlStatus.setVisibility(View.VISIBLE);
        dlStatus.setText("Ищем ещё варианты…");
        dlProgress.setIndeterminate(true);
        dlProgress.setVisibility(View.VISIBLE);
        buildFormatRows();
        openCard(dlWrap);
        final String vid = this.dlVideoId;
        new Thread(() -> {
            List<DownloadService.Fmt> list;
            try {
                list = DownloadService.extraFormats(vid);
            } catch (Throwable th) {
                list = null;
            }
            final List<DownloadService.Fmt> result = list;
            activity.runOnUiThread(() -> fetchFormatsDone(result));
        }, "dm-fmt").start();
    }

    private TextView reportBtn;

    private void buildDownloadCard() {
        Palette p = palette();
        downloadCard = baseCard(28, 14, 14, 14, 14);          // the same card as the menu
        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        dmFont(title);
        title.setText("Скачать песню");
        dmFontStyled(title, 1);
        title.setTextColor(p.getInk());
        title.setTextSize(17f);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        final ImageView heart = new ImageView(activity);
        heart.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        heart.setImageResource(R.drawable.ic_dm_heart_border);
        heart.setColorFilter(0xFFE5484D);
        heart.setPadding(dp(4), dp(4), dp(4), dp(4));
        heart.setContentDescription("Нравится");
        heart.setOnClickListener(v -> {
            PlaybackService.toggleLike();
            heart.setImageResource(PlaybackService.isLiked() ? R.drawable.ic_dm_heart : R.drawable.ic_dm_heart_border);
        });
        titleRow.addView(heart, new LinearLayout.LayoutParams(dp(40), dp(40)));
        dlHeart = heart;
        downloadCard.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = new TextView(activity);
        dmFont(sub);
        sub.setTextColor(p.getMuted());
        sub.setTextSize(11.5f);
        sub.setMaxLines(2);
        sub.setPadding(dp(15), 0, dp(15), 0);
        downloadCard.addView(sub, padParams(0, 2, 0, 0));
        dlSubtitle = sub;
        LinearLayout list = new LinearLayout(activity);
        dlList = list;
        list.setOrientation(LinearLayout.VERTICAL);
        downloadCard.addView(list, padParams(0, 2, 0, 0));
        TextView status = new TextView(activity);
        dmFont(status);
        dlStatus = status;
        status.setTextColor(p.getMuted());
        status.setTextSize(12.5f);
        status.setPadding(dp(15), dp(12), dp(15), dp(4));
        downloadCard.addView(status, padParams(0, 0, 0, 0));
        ProgressBar pb = new ProgressBar(activity);
        dlProgress = pb;
        pb.setIndeterminate(true);
        try {
            pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(COLOR_BRAND));
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-2, -2);
        pbLp.gravity = Gravity.CENTER_HORIZONTAL;
        pbLp.topMargin = dp(10);
        downloadCard.addView(pb, pbLp);
        LinearLayout btns = new LinearLayout(activity);
        dlBtnRow = btns;
        btns.setOrientation(LinearLayout.VERTICAL);
        btns.setVisibility(View.GONE);
        downloadCard.addView(btns, padParams(0, 4, 0, 0));
        TextView dlBtn = pillButton("Скачать", p.getCard(), p.getInk(), this::onDownloadPressed);
        btns.addView(dlBtn, new LinearLayout.LayoutParams(-1, -2));
        TextView rep = pillButton("Скопировать отчёт", p.getCard(), p.getInk(), null);
        reportBtn = rep;
        rep.setVisibility(View.GONE);
        LinearLayout.LayoutParams repLp = new LinearLayout.LayoutParams(-1, -2);
        repLp.topMargin = dp(8);
        btns.addView(rep, repLp);
        dlWrap = wrap(downloadCard, false);
        attach(dlWrap);
    }

    private static final int Gravity_CENTER_VERTICAL = android.view.Gravity.CENTER_VERTICAL;
    private static final int Gravity_CENTER_HORIZONTAL = android.view.Gravity.CENTER_HORIZONTAL;
    private static final int Gravity_CENTER = android.view.Gravity.CENTER;

    private void onDownloadPressed() {
        List<DownloadService.Fmt> list = formats;
        if (list == null || selected >= list.size()) return;
        DownloadService.Fmt fmt = list.get(selected);
        int jobId = DownloadService.download(activity, fmt.url, DownloadService.fileName(dlArtist, dlTitle, dlVideoId, fmt.ext), dlVideoId, fmt.kind, dlTitle, dlArtist);
        showJob(jobId);
    }

    /** The window stays open and shows what the download is doing, so a failure explains itself. */
    private void showJob(final int jobId) {
        if (dlList != null) dlList.setVisibility(View.GONE);
        if (dlBtnRow != null) dlBtnRow.setVisibility(View.GONE);
        if (reportBtn != null) reportBtn.setVisibility(View.GONE);
        if (reportBtn != null) reportBtn.setOnClickListener(v -> copyReport(jobId));
        dlStatus.setVisibility(View.VISIBLE);
        dlStatus.setText("Запуск…");
        dlProgress.setIndeterminate(true);
        dlProgress.setVisibility(View.VISIBLE);
        relayoutOpen();
        pollJob(jobId);
    }

    private void pollJob(final int jobId) {
        if (downloadCard == null || dlWrap == null || dlWrap.getVisibility() != View.VISIBLE) return;
        DownloadService.Status st = DownloadService.status(jobId);
        if (st == null) {
            dlStatus.setText("Загрузка не запустилась");
            dlProgress.setVisibility(View.GONE);
            return;
        }
        dlStatus.setText(st.pct >= 0 && st.ok == null ? st.line + " · " + st.pct + "%" : st.line);
        if (st.ok == null) {
            activity.root.postDelayed(() -> pollJob(jobId), 350L);
            return;
        }
        dlProgress.setVisibility(View.GONE);
        dlStatus.setText(Boolean.TRUE.equals(st.ok) ? st.line : "Не получилось.\n" + st.line);
        if (dlBtnRow != null) {
            dlBtnRow.setVisibility(View.VISIBLE);
            if (dlBtnRow.getChildCount() > 0) dlBtnRow.getChildAt(0).setVisibility(View.GONE);
        }
        if (reportBtn != null) reportBtn.setVisibility(View.VISIBLE);
        relayoutOpen();
    }

    /** Everything the download did, ready to paste into a message. */
    private String reportText(int jobId) {
        DownloadService.Status st = DownloadService.status(jobId);
        StringBuilder sb = new StringBuilder();
        sb.append("DEMUSIC+ ").append(MainActivity.VERSION).append(", Android ").append(android.os.Build.VERSION.RELEASE)
                .append(", ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n');
        sb.append("Песня: ").append(dlArtist.isEmpty() ? "" : dlArtist + " — ").append(dlTitle.isEmpty() ? dlVideoId : dlTitle).append('\n');
        if (st == null) {
            sb.append("Задание ").append(jobId).append(" не найдено");
        } else {
            synchronized (st.log) {
                for (String line : st.log) sb.append(line).append('\n');
            }
            synchronized (st.tail) {
                for (String line : st.tail) sb.append("  ").append(line).append('\n');
            }
        }
        sb.append("Обход: ").append(activity.currentStrategyText()).append('\n');
        sb.append("VPN: ").append(VpnUtil.isVpnActive(activity) ? "да" : "нет");
        return sb.toString();
    }

    private void copyReport(int jobId) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            android.content.ClipData clip = android.content.ClipData.newPlainText("DEMUSIC+ отчёт", reportText(jobId));
            if (cm != null) {
                cm.setPrimaryClip(clip);
                android.widget.Toast.makeText(activity, "Отчёт скопирован — вставьте его в сообщение", android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (Throwable th) {
            DlHelper.noteError(th);
        }
    }

    private void fetchFormatsDone(List<DownloadService.Fmt> list) {
        if (downloadCard == null || dlWrap == null || dlWrap.getVisibility() != View.VISIBLE) return;
        dlProgress.setVisibility(View.GONE);
        if (formats == null) formats = DownloadService.quickFormats(dlVideoId);
        if (list != null && !list.isEmpty()) {
            for (DownloadService.Fmt f : list) formats.add(f);
        }
        if (list == null || list.isEmpty()) {
            dlStatus.setVisibility(View.VISIBLE);
            dlStatus.setText("Других вариантов нет — работают два основных");
            buildFormatRows();
            return;
        }
        dlStatus.setVisibility(View.GONE);
        buildFormatRows();
        dlBtnRow.setVisibility(View.VISIBLE);
        relayoutOpen();
    }

    private void buildFormatRows() {
        dlList.removeAllViews();
        Palette p = palette();
        for (int i = 0; i < formats.size(); i++) {
            final int idx = i;
            boolean sel = i == selected;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(15), dp(12), dp(15), dp(12));
            row.setBackground(rippleRounded(sel ? p.getInk() : p.getCard(), p.getRipple(), 18));
            row.setOnClickListener(v -> {
                selected = idx;
                buildFormatRows();
            });
            TextView label = new TextView(activity);
            dmFont(label);
            label.setText(formats.get(i).label);
            dmFontStyled(label, 1);
            label.setTextColor(sel ? p.getOnInk() : p.getInk());
            label.setTextSize(14f);
            row.addView(label, new LinearLayout.LayoutParams(-2, -2));
            String sub = formats.get(i).sub;
            if (sub == null || sub.isEmpty()) sub = formats.get(i).ext.toUpperCase(Locale.US) + (formats.get(i).bitrate > 0 ? " · " + ((formats.get(i).bitrate + 500) / 1000) + " кбит/с" : "");
            TextView s = new TextView(activity);
            dmFont(s);
            s.setText(sub);
            s.setTextColor(sel ? p.getOnInk() : p.getMuted());
            s.setTextSize(11.5f);
            s.setPadding(0, dp(2), 0, 0);
            row.addView(s, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10);
            dlList.addView(row, lp);
        }
    }


    // ------------------------------------------------------------------ about

    public void showAbout() {
        if (aboutWrap == null) {
            aboutCard = baseCard(26, 20, 18, 20, 18);
            aboutWrap = wrap(aboutCard, false);
            attach(aboutWrap);
        }
        aboutCard.removeAllViews();
        restyle(aboutCard, 26);
        Palette p = palette();
        aboutCard.addView(header("О приложении", p), new LinearLayout.LayoutParams(-2, -2));
        TextView tv = new TextView(activity);
        dmFont(tv);
        tv.setText(aboutText());
        tv.setTextColor(p.getInk());
        tv.setTextSize(13f);
        aboutCard.addView(tv, padParams(0, 8, 0, 0));
        aboutCard.addView(pillButton("OK", COLOR_BRAND, -1, this::close), padParams(0, 16, 0, 0));
        openCard(aboutWrap);
    }

    private static String aboutText() {
        return "DEMUSIC+ " + MainActivity.VERSION + " — YouTube Music в приложении: без рекламы и баннеров «в приложении», с фоновым воспроизведением и медиа-уведомлением (название, исполнитель, обложка, переключение треков, любимые и ползунок позиции).\n\n"
                + "Круглая кнопка-лого: касание — меню, удерживание — окно скачивания песни, можно перетаскивать. Окна открываются снизу рядом с кнопкой и никогда её не перекрывают; закрыть окно можно свайпом или касанием кнопки. Строка состояния телефона скрыта — показать её обратно можно в меню («Строка состояния»).\n\n"
                + "Если после нажатия «плей» звук не пошёл — приложение само перезапускает воспроизведение, при необходимости меняет стратегию или перезагружает страницу.\n\n"
                + "Скачивание — без yt-dlp: ссылка на звук берётся напрямую у YouTube (как в YoutubeToMP3), файл сохраняется как MP3 192 кбит/с с названием, исполнителем и обложкой либо как M4A без перекодирования; очередь до трёх файлов одновременно, уведомление с прогрессом и кнопкой «Отменить»; файлы лежат в Music/DEMUSIC+.\n\n"
                + "Обход блокировок — движок VelaMirel: локальный прокси без VPN на свободном порту, автопилот DPI сам подбирает и запоминает стратегию для каждой сети (Wi-Fi и оператора) и времени суток (утро, день, вечер, ночь) — стратегия показана в меню под «Поиск стратегии»; есть ручные методы и свои флаги; при активном VPN трафик идёт напрямую. Когда приложение свёрнуто и ничего не играет, движок останавливается, чтобы не мешать другим приложениям с обходом.\n\n"
                + "Обновления проверяются автоматически при запуске; установить их можно прямо из приложения.\n\n"
                + "Приложение использует движок VelaMirel (https://github.com/FershAni/VelaMirel), yt-dlp (https://github.com/yt-dlp/yt-dlp) и Java-порт кодировщика LAME (java-lame, https://github.com/nwaldispuehl/java-lame, LGPL). Это неофициальное приложение; авторы VelaMirel и yt-dlp не связаны с DEMUSIC+ и не поддерживают его.\n\n"
                + "--- Лицензия MIT (движок VelaMirel) ---\n"
                + "Copyright (c) 2026 FershAni / Vela Mirel\n\n"
                + "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the \"Software\"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:\n\n"
                + "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.\n\n"
                + "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.\n\n"
                + "Это неофициальное приложение и не связано с Google.";
    }

    // ------------------------------------------------------------------ small builders

    private TextView header(String title) {
        return header(title, palette());
    }

    private TextView header(String title, Palette p) {
        TextView tv = new TextView(activity);
        dmFont(tv);
        tv.setText(title);
        tv.setTextColor(p.getInk());
        tv.setTextSize(15f);
        dmFontStyled(tv, 1);
        tv.setPadding(dp(10), dp(4), dp(10), dp(2));
        return tv;
    }

    private LinearLayout.LayoutParams padParams(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private TextView pillButton(String text, int bg, int fg, final Runnable onClick) {
        Palette p = palette();
        TextView tv = new TextView(activity);
        dmFont(tv);
        tv.setText(text);
        dmFontStyled(tv, 1);
        tv.setGravity(Gravity_CENTER);
        tv.setTextColor(fg);
        tv.setTextSize(13f);
        tv.setBackground(rippleRounded(bg, p.getRipple(), 999));
        tv.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });
        return tv;
    }

    private void addMenuRow(LinearLayout parent, String title, String sub, final Runnable onClick) {
        Palette p = palette();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(15), dp(12), dp(15), dp(12));
        row.setBackground(rippleRounded(p.getCard(), p.getRipple(), 18));
        if (onClick != null) row.setOnClickListener(v -> onClick.run());
        TextView t = new TextView(activity);
        dmFont(t);
        t.setText(title);
        dmFontStyled(t, 1);
        t.setTextColor(p.getInk());
        t.setTextSize(14f);
        row.addView(t, new LinearLayout.LayoutParams(-2, -2));
        TextView s = new TextView(activity);
        dmFont(s);
        s.setText(sub == null ? "" : sub);
        s.setTextColor(p.getMuted());
        s.setTextSize(11.5f);
        s.setPadding(0, dp(2), 0, 0);
        row.addView(s, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        parent.addView(row, lp);
    }

    private void addStrategyRow(LinearLayout parent, String title, boolean active, final Runnable onClick) {
        Palette p = palette();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity_CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(rippleRounded(active ? p.getInk() : p.getCard(), p.getRipple(), 16));
        row.setOnClickListener(v -> onClick.run());
        View dot = new View(activity);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(active ? COLOR_OK : p.getMuted());
        dot.setBackground(g);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMarginEnd(dp(8));
        row.addView(dot, dotLp);
        TextView t = new TextView(activity);
        dmFont(t);
        t.setText(title);
        dmFontStyled(t, active ? 1 : 0);
        t.setTextColor(active ? p.getOnInk() : p.getInk());
        t.setTextSize(12.5f);
        row.addView(t, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(7);
        parent.addView(row, lp);
    }

    private Drawable rippleRounded(int bg, int ripple, int radiusDp) {
        GradientDrawable content = new GradientDrawable();
        content.setCornerRadius(dp(radiusDp));
        content.setColor(bg);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(radiusDp));
        mask.setColor(0xFFFFFFFF);
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }
}
