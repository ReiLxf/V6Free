package com.ustb.v6free;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 简洁仪表盘：无 root。状态全读模块写好的 status.json，操作只写指令/配置给模块。 */
public final class MainActivity extends Activity implements View.OnClickListener {

    private static final int ID_REFRESH = 1001;
    private static final int ID_AUTH = 1002;
    private static final int ID_DIRECT_RULES = 1004;
    private static final int ID_FREEFLOW = 1005;
    private static final int ID_NOTIFICATION_PERMISSION = 2001;
    private static final long AUTH_RESULT_HOLD_MS = 60000L;
    private static final int AUTH_DIALOG_INSET_DP = 12;
    private static final int AUTH_DIALOG_WINDOW_INSET_X_DP = 7;
    private static final int AUTH_DIALOG_WINDOW_INSET_Y_DP = 5;
    private static final int AUTH_LABEL_WIDTH_DP = 74;
    private static final int AUTH_TEXT_MIN_WIDTH_DP = 104;
    private static final String AUTH_PASSWORD_MASK =
            "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService probePool = Executors.newSingleThreadExecutor();
    private final ExecutorService configPool = Executors.newSingleThreadExecutor();
    private final ExecutorService authPool = Executors.newSingleThreadExecutor();
    private Runnable pollTask;
    private Runnable uiRenderTask;
    private UiState.Listener uiStateListener;
    private volatile StatusModel pendingUiState;
    private volatile boolean resumed;
    TextView badgeNet;
    TextView badgeV6;
    TextView badgeHotspot;
    TextView badgeFree;
    TextView flowText;
    TextView lastRefresh;
    TextView deviceInfo;
    TextView lastBootTime;
    TextView bootTime;
    Button freeflowButton;
    Button directRulesButton;
    TextView flowV4Up;
    TextView flowV4Dn;
    TextView flowV6Up;
    TextView flowV6Dn;
    SpeedCellView rateV4Up;
    SpeedCellView rateV4Dn;
    SpeedCellView rateV6Up;
    SpeedCellView rateV6Dn;
    Button authButton;
    TextView cfLatencyText;
    LinearLayout flowCard;
    LinearLayout bootCard;
    long freeflowPendingUntil;
    boolean freeflowPendingClose;
    volatile boolean cfProbeRunning;
    long lastCfProbeAt;
    long lastCfDisplayAt;
    long cfResultHoldUntil;
    long authStatusResetAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppLog.init(this);
        requestNotificationPermission();
        AppLog.i("activity create");
        buildUi();
        pollTask = new PollTask(this);
        uiRenderTask = new UiRenderTask(this);
        uiStateListener = new UiStateListener(this);
        MonitorService.start(this);
        ensureConfigOnFirst(true);
    }

    private void startPoll() {
        if (!resumed || pollTask == null) {
            return;
        }
        handler.removeCallbacks(pollTask);
        handler.postDelayed(pollTask, 1200L);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    ID_NOTIFICATION_PERMISSION);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        UiState.addListener(uiStateListener);
        StatusModel current = UiState.last;
        if (current != null) {
            render(current);
        }
        MonitorService s = MonitorService.instance();
        if (s != null) {
            s.refresh();
        } else {
            MonitorService.start(this);
        }
        startPoll();
    }

    @Override
    protected void onPause() {
        resumed = false;
        pendingUiState = null;
        UiState.removeListener(uiStateListener);
        if (uiRenderTask != null) {
            handler.removeCallbacks(uiRenderTask);
        }
        if (pollTask != null) {
            handler.removeCallbacks(pollTask);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        resumed = false;
        UiState.removeListener(uiStateListener);
        handler.removeCallbacksAndMessages(null);
        probePool.shutdownNow();
        configPool.shutdownNow();
        authPool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            boolean landscape = getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            applyImmersive(landscape);
        }
    }

    private void buildUi() {
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        applyImmersive(landscape);
        int pad = dp(16);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setPadding(pad, dp(8), pad, dp(8));
        root.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout left;
        LinearLayout right;
        if (landscape) {
            left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setGravity(Gravity.TOP);
            right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.rightMargin = dp(12);
            root.addView(left, lp);
            root.addView(right, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            left = root;
            right = root;
        }

        makeStatusCard(left);
        makeRelayCard(left);
        makeFlowCard(right);
        if (landscape) {
            makeBootCard(right);
        }
        if (landscape) {
            setContentView(root);
            final LinearLayout lv = left;
            final LinearLayout rv = right;
            root.getViewTreeObserver().addOnGlobalLayoutListener(new FlowAligner(this, lv, rv, root));
        } else {
            scroll.addView(root, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setContentView(scroll);
        }
    }

    /** 状态徽章 2x2 放进"当前状态"卡，绿色=正常/灰色=异常；第4个免流显示出口或 ---。 */
    private void makeStatusCard(LinearLayout parent) {
        LinearLayout c = card(parent);
        if (getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
            lp.topMargin = 0;
        }
        deviceInfo = sectionTitleRight(c, "状态", "设备:0台", 22);
        String[] labels = {"网络", "V6", "热点", "---"};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(4), 0, 0);
            c.addView(row, wrap());
            for (int col = 0; col < 2; col++) {
                int idx = r * 2 + col;
                TextView b = makeBadge(labels[idx]);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(49), 1f);
                lp.rightMargin = col == 0 ? dp(6) : 0;
                lp.leftMargin = col == 0 ? 0 : dp(6);
                row.addView(b, lp);
                if (idx == 0) badgeNet = b;
                if (idx == 1) badgeV6 = b;
                if (idx == 2) badgeHotspot = b;
                if (idx == 3) badgeFree = b;
            }
        }
    }

    private TextView makeBadge(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(Color.WHITE);
        v.setTextSize(18);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setSingleLine(true);
        v.setPadding(dp(8), dp(6), dp(8), dp(6));
        setBadgeColor(v, 0xFF475569);
        return v;
    }

    /** 徽章保持圆角的同时切换颜色（绿=开/正常，灰=关/异常）。 */
    private void setBadgeColor(TextView v, int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(6));
        v.setBackground(g);
    }

    /** 横屏时隐藏系统状态栏，沉浸式全屏。 */
    private void applyImmersive(boolean landscape) {
        int flags;
        if (landscape) {
            flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        } else {
            flags = View.SYSTEM_UI_FLAG_VISIBLE;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    private void makeRelayCard(LinearLayout parent) {
        LinearLayout c = card(parent);
        if (getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
            lp.topMargin = dp(14);
        }
        lastRefresh = sectionTitleRight(c, "控制", "刷新时间:-", 22);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0, dp(4), 0, 0);
        c.addView(rows, wrap());

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(4), 0, 0);
        rows.addView(row1, wrap());
        freeflowButton = makeButton("重启免流", 0xFFD97706, ID_FREEFLOW);
        Button b2 = makeButton("立即刷新", 0xFF475569, ID_REFRESH);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(49), 1f);
        p1.rightMargin = dp(5);
        row1.addView(freeflowButton, p1);
        row1.addView(b2, new LinearLayout.LayoutParams(0, dp(49), 1f));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(4), 0, 0);
        rows.addView(row2, wrap());
        authButton = makeButton("认证", 0xFF2563EB, ID_AUTH);
        directRulesButton = makeButton("直连URL", 0xFF0F766E, ID_DIRECT_RULES);
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(0, dp(49), 1f);
        p3.rightMargin = dp(5);
        row2.addView(authButton, p3);
        row2.addView(directRulesButton,
                new LinearLayout.LayoutParams(0, dp(49), 1f));
    }

    private void makeFlowCard(LinearLayout parent) {
        LinearLayout c = card(parent);
        flowCard = c;
        if (getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            c.setPadding(c.getPaddingLeft(), c.getPaddingTop(), c.getPaddingRight(), 0);
        }
        flowText = sectionTitleRight(c, "流量", "本月流量 -", 22);
        flowText.setTextSize(14);

        boolean flowLandscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        if (flowLandscape) {
            c.addView(new View(this), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        c.addView(table, wrap());

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(0, dp(6), 0, 0);
        table.addView(header, wrap());
        header.addView(cellHeader("方向", Gravity.LEFT), cellLabelLp());
        header.addView(cellHeader("当前速度", Gravity.END), cellSpeedLp());
        header.addView(cellHeader("开机累计", Gravity.END), cellCumLp());

        String[] labels = {"v4 上行", "v4 下行", "v6 上行", "v6 下行"};
        for (int i = 0; i < 4; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(5), 0, dp(2));
            table.addView(row, wrap());
            row.addView(cellLabel(labels[i]), cellLabelLp());
            SpeedCellView spd = new SpeedCellView(this);
            row.addView(spd, cellSpeedLp());
            TextView cum = cellValue(Gravity.END);
            cum.setTypeface(Typeface.MONOSPACE);
            row.addView(cum, cellCumLp());
            switch (i) {
                case 0: rateV4Up = spd; flowV4Up = cum; break;
                case 1: rateV4Dn = spd; flowV4Dn = cum; break;
                case 2: rateV6Up = spd; flowV6Up = cum; break;
                case 3: rateV6Dn = spd; flowV6Dn = cum; break;
            }
        }
        LinearLayout cfRow = new LinearLayout(this);
        cfRow.setOrientation(LinearLayout.HORIZONTAL);
        cfRow.setPadding(0, dp(7), 0, dp(2));
        table.addView(cfRow, wrap());
        cfRow.addView(cellLabel("CF延迟"), cellLabelLp());
        cfLatencyText = cellValue(Gravity.END);
        cfLatencyText.setSingleLine(true);
        cfLatencyText.setOnClickListener(new CfLatencyClick(this));
        LinearLayout.LayoutParams cfTextLp =
                new LinearLayout.LayoutParams(cellSpeedLp().width, dp(26));
        cfRow.addView(cfLatencyText, cfTextLp);
        cfRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        if (flowLandscape) {
            c.addView(new View(this), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
            lp.topMargin = 0;
            lp.height = 0;
            lp.weight = 1f;
        } else {
            addBootRows(c);
        }
    }

    private void makeBootCard(LinearLayout parent) {
        LinearLayout c = card(parent);
        bootCard = c;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
        lp.topMargin = dp(14);
        addBootRows(c);
    }

    private void addBootRows(LinearLayout parent) {
        addBlank(parent, dp(6));
        lastBootTime = kvRight(parent, "开机时间");
        lastBootTime.setTextSize(14);
        bootTime = kvRight(parent, "开机时长");
        bootTime.setTextSize(14);
    }

    private LinearLayout.LayoutParams cellLabelLp() {
        return new LinearLayout.LayoutParams(dp(88), dp(26));
    }

    private LinearLayout.LayoutParams cellSpeedLp() {
        return new LinearLayout.LayoutParams(dp(88), dp(26));
    }

    private LinearLayout.LayoutParams cellCumLp() {
        return new LinearLayout.LayoutParams(0, dp(26), 1f);
    }

    private TextView cellHeader(String text, int gravity) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(0xFFB8C4CF);
        v.setTextSize(14);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(gravity);
        return v;
    }

    private TextView cellLabel(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(0xFFB8C4CF);
        v.setTextSize(14);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView cellValue(int gravity) {
        TextView v = new TextView(this);
        v.setText("-");
        v.setTextColor(0xFFD7E2EC);
        v.setTextSize(14);
        v.setGravity(gravity);
        return v;
    }

    /** Speed number and unit are separate cells so the numeric right edge is shared. */
    private static final class SpeedCellView extends LinearLayout {
        private final MainActivity act;
        private final TextView value;
        private final TextView unit;

        SpeedCellView(MainActivity act) {
            super(act);
            this.act = act;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

            value = act.cellValue(Gravity.END);
            value.setTypeface(Typeface.MONOSPACE);
            value.setSingleLine(true);
            unit = act.cellValue(Gravity.END);
            unit.setSingleLine(true);

            addView(value, new LinearLayout.LayoutParams(act.dp(52), act.dp(26)));
            addView(unit, new LinearLayout.LayoutParams(act.dp(36), act.dp(26)));
        }

        void setRate(long bps) {
            String text = NetworkProbe.fmtSpeed(bps);
            int split = text.indexOf(' ');
            if (split < 0) {
                value.setText(text);
                unit.setText("");
            } else {
                value.setText(text.substring(0, split));
                unit.setText(text.substring(split + 1));
            }
        }
    }

    @Override
    public void onClick(View v) {
        switch (v.getId()) {
            case ID_REFRESH:
                configPool.execute(new ApplyRulesTask(this, ApplyRulesTask.REFRESH));
                MonitorService s = MonitorService.instance();
                if (s != null) {
                    s.refreshAll();
                } else {
                    MonitorService.start(this);
                    handler.postDelayed(new RefreshOnce(this), 500L);
                }
                break;
            case ID_AUTH:
                showCampusAuthDialog();
                break;
            case ID_FREEFLOW:
                handleFreeflowButton();
                break;
            case ID_DIRECT_RULES:
                DirectRulesDialog.show(this, null);
                break;
            default:
                break;
        }
    }

    private void handleFreeflowButton() {
        StatusModel m = UiState.last;
        boolean healthy = m != null && m.moduleOnline
                && m.net.tunnelIfUp && m.freeflowOn;
        freeflowPendingClose = healthy;
        freeflowPendingUntil = android.os.SystemClock.elapsedRealtime()
                + (healthy ? 15000L : 75000L);
        freeflowButton.setEnabled(false);
        freeflowButton.setText(healthy ? "关闭中..." : "重启中...");
        setBadgeColor(freeflowButton, 0xFF475569);
        if (healthy || cfLatencyText != null) {
            cfResultHoldUntil = 0L;
            lastCfDisplayAt = 0L;
            if (cfLatencyText != null) {
                cfLatencyText.setText("---");
            }
        }

        if (healthy) {
            AppLog.i("freeflow action -> stop");
            configPool.execute(new ApplyRulesTask(this, ApplyRulesTask.STOP));
        } else {
            AppLog.i("freeflow action -> restart");
            configPool.execute(new ApplyRulesTask(this, ApplyRulesTask.RESTART));
        }
        handler.postDelayed(new RefreshOnce(this), 500L);
        handler.postDelayed(new RefreshOnce(this), 1500L);
        handler.postDelayed(new RefreshOnce(this), 3000L);
    }

    private void showCampusAuthDialog() {
        CampusAuthStore.Credentials saved = CampusAuthStore.load(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(
                dp(AUTH_DIALOG_INSET_DP + AUTH_DIALOG_WINDOW_INSET_X_DP),
                dp(AUTH_DIALOG_INSET_DP + AUTH_DIALOG_WINDOW_INSET_Y_DP),
                dp(AUTH_DIALOG_INSET_DP + AUTH_DIALOG_WINDOW_INSET_X_DP),
                dp(AUTH_DIALOG_INSET_DP + AUTH_DIALOG_WINDOW_INSET_Y_DP));

        EditText account = makeAuthInput(false);
        account.setHint("点击输入账号");
        account.setText(saved.username);
        addAuthInputRow(content, "账号", account, 0);

        EditText password = makeAuthInput(true);
        password.setHint("点击输入密码");
        password.setText(saved.password);
        addAuthInputRow(content, "密码", password, dp(6));

        TextView status = new TextView(this);
        status.setText("");
        status.setTextColor(0xFFF59E0B);
        status.setTextSize(12);
        status.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        status.setSingleLine(false);
        status.setMaxLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);

        Button cancel = new Button(this);
        cancel.setText("取消");
        styleDialogButton(cancel, 0xFFDC2626);
        cancel.setPadding(dp(6), 0, dp(6), 0);

        Button submit = new Button(this);
        submit.setText("认证");
        styleDialogButton(submit, 0xFF16A34A);
        submit.setPadding(dp(6), 0, dp(6), 0);

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                0, dp(42), 1f);
        bottomRow.addView(status, statusLp);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(dp(62), dp(42));
        cancelLp.leftMargin = dp(4);
        bottomRow.addView(cancel, cancelLp);
        LinearLayout.LayoutParams submitLp = new LinearLayout.LayoutParams(dp(62), dp(42));
        submitLp.leftMargin = dp(6);
        bottomRow.addView(submit, submitLp);
        LinearLayout.LayoutParams bottomLp = wrap();
        bottomLp.topMargin = dp(6);
        content.addView(bottomRow, bottomLp);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(content)
                .create();
        cancel.setOnClickListener(new DialogDismissClick(dialog));
        submit.setOnClickListener(new CampusAuthSubmitClick(
                this, dialog, account, password, submit, status));
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.getDecorView().setPadding(0, 0, 0, 0);
            android.graphics.drawable.GradientDrawable background =
                    new android.graphics.drawable.GradientDrawable();
            background.setColor(0xFF161D26);
            background.setCornerRadius(dp(10));
            background.setStroke(dp(1), 0xFF2A3542);
            window.setBackgroundDrawable(background);
            applyAuthDialogWidth(window, account, password);
        }
        account.addTextChangedListener(new AuthDialogWidthWatcher(
                this, dialog, account, password));
    }

    private void applyAuthDialogWidth(android.view.Window window,
                                      EditText account, EditText password) {
        if (window == null) {
            return;
        }
        CharSequence accountText = account.getText();
        if (accountText == null || accountText.length() == 0) {
            accountText = account.getHint();
        }
        float accountWidth = account.getPaint().measureText(
                accountText == null ? "" : accountText.toString());
        float passwordWidth = password.getPaint().measureText(AUTH_PASSWORD_MASK);
        int textWidth = (int) Math.ceil(Math.max(accountWidth, passwordWidth));
        textWidth = Math.max(textWidth, dp(AUTH_TEXT_MIN_WIDTH_DP));
        int desiredWidth = dp(AUTH_DIALOG_INSET_DP) * 3
                + dp(AUTH_LABEL_WIDTH_DP) + textWidth
                + dp(AUTH_DIALOG_WINDOW_INSET_X_DP) * 2;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(desiredWidth, screenWidth - dp(24));
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addAuthInputRow(LinearLayout parent, String label, EditText input, int topMargin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));

        Button labelButton = new Button(this);
        labelButton.setText(label);
        labelButton.setTextColor(Color.WHITE);
        labelButton.setTextSize(17);
        labelButton.setTypeface(Typeface.DEFAULT_BOLD);
        labelButton.setAllCaps(false);
        labelButton.setGravity(Gravity.CENTER);
        labelButton.setMinHeight(0);
        labelButton.setMinimumHeight(dp(44));
        labelButton.setSingleLine(true);
        android.graphics.drawable.GradientDrawable labelBackground =
                new android.graphics.drawable.GradientDrawable();
        labelBackground.setColor(0xFF16A34A);
        labelBackground.setCornerRadius(dp(5));
        labelButton.setBackground(labelBackground);
        labelButton.setOnClickListener(new AuthInputFocusClick(this, input));

        row.addView(labelButton, new LinearLayout.LayoutParams(
                dp(AUTH_LABEL_WIDTH_DP), dp(44)));
        row.addView(input, new LinearLayout.LayoutParams(
                0, dp(44), 1f));
        LinearLayout.LayoutParams rowLp = wrap();
        rowLp.topMargin = topMargin;
        parent.addView(row, rowLp);
    }

    private EditText makeAuthInput(boolean password) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        input.setTextColor(0xFFF1F5F9);
        input.setHintTextColor(0xFF7F8B98);
        input.setTextSize(17);
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        input.setPadding(dp(AUTH_DIALOG_INSET_DP), 0, 0, 0);
        input.setSelectAllOnFocus(false);
        input.setBackgroundColor(Color.TRANSPARENT);
        if (password) {
            input.setTransformationMethod(new EightDotPasswordTransformation());
        }
        return input;
    }

    void showKeyboard(EditText input) {
        input.requestFocus();
        input.setSelection(input.length());
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void styleDialogButton(Button button, int color) {
        button.setTextColor(Color.WHITE);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(dp(42));
        button.setSingleLine(true);
        button.setPadding(dp(16), 0, dp(16), 0);
        android.graphics.drawable.GradientDrawable background =
                new android.graphics.drawable.GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(6));
        button.setBackground(background);
    }

    void setAuthButtonState(String text, int color, boolean enabled, long holdMs) {
        if (authButton == null) {
            return;
        }
        authButton.setText(text);
        authButton.setEnabled(enabled);
        setBadgeColor(authButton, color);
        authStatusResetAt = holdMs > 0L
                ? android.os.SystemClock.elapsedRealtime() + holdMs : 0L;
    }

    void refreshAuthButtonTimer() {
        if (authButton != null && authStatusResetAt > 0L
                && android.os.SystemClock.elapsedRealtime() >= authStatusResetAt) {
            authButton.setText("认证");
            authButton.setEnabled(true);
            setBadgeColor(authButton, 0xFF2563EB);
            authStatusResetAt = 0L;
        }
    }

    private void startCfProbe() {
        if (cfProbeRunning) {
            return;
        }
        if (!cfProbeAllowed()) {
            cfResultHoldUntil = 0L;
            lastCfDisplayAt = 0L;
            if (cfLatencyText != null) {
                cfLatencyText.setText("---");
            }
            return;
        }
        cfProbeRunning = true;
        lastCfProbeAt = android.os.SystemClock.elapsedRealtime();
        if (cfLatencyText != null) {
            cfLatencyText.setText("CF-测试中");
        }
        probePool.execute(new ProbeTask(this));
    }

    private boolean cfProbeAllowed() {
        StatusModel m = UiState.last;
        long now = android.os.SystemClock.elapsedRealtime();
        if (freeflowPendingUntil > now) {
            return false;
        }
        return m != null && m.moduleOnline && m.net.tunnelIfUp && m.freeflowOn;
    }

    /** 确保 WARP 账号存在并生成 sing-box 配置写到共享目录（模块据此启动）。 */
    private void ensureConfigOnFirst(final boolean registerIfMissing) {
        configPool.execute(new EnsureConfig(this, registerIfMissing, null, false));
    }

    void render(StatusModel m) {
        refreshAuthButtonTimer();
        NetworkProbe.Snapshot s = m.net;
        boolean ipv4Valid = validValue(s.ipv4);
        boolean ipv6Valid = validValue(s.ipv6);
        int authState = s.portalAuthState != NetworkProbe.WIFI_AUTH_UNKNOWN
                ? s.portalAuthState : s.wifiAuthState;
        boolean wifiUnauth = m.moduleOnline
                && authState == NetworkProbe.WIFI_AUTH_UNVALIDATED;
        boolean netOk = m.moduleOnline && !wifiUnauth
                && ("WIFI".equals(s.activeNet) || ipv4Valid);
        boolean v6Ok = m.moduleOnline && ipv6Valid && m.v6InternetOk();
        long elapsedNow = android.os.SystemClock.elapsedRealtime();
        boolean restartPending = freeflowPendingUntil > elapsedNow
                && !freeflowPendingClose;
        boolean cfAvailable = m.moduleOnline && s.tunnelIfUp && m.freeflowOn
                && !restartPending;
        setBadgeColor(badgeNet, wifiUnauth ? 0xFFF59E0B
                : (netOk ? 0xFF16A34A : 0xFF475569));
        setBadgeColor(badgeV6, restartPending ? 0xFFB45309
                : (v6Ok ? 0xFF16A34A
                : (m.moduleOnline && ipv6Valid ? 0xFFB45309 : 0xFF475569)));
        setBadgeColor(badgeHotspot, m.moduleOnline && s.hotspotUp ? 0xFF16A34A : 0xFF475569);
        setBadgeColor(badgeFree, m.moduleOnline && m.freeflowOn ? 0xFF16A34A : 0xFF475569);
        badgeNet.setText(wifiUnauth ? "网络未认证" : "网络");
        if (!m.moduleOnline) {
            badgeV6.setText("V6");
        } else if (restartPending) {
            badgeV6.setText("V6 重启中");
        } else if (!ipv6Valid) {
            badgeV6.setText("V6 无");
        } else if (!s.hasIpv6Route) {
            badgeV6.setText("V6 本地");
        } else {
            badgeV6.setText(v6Ok ? "V6" : "V6 未通");
        }
        badgeHotspot.setText("热点");
        badgeFree.setText(m.moduleOnline && m.freeflowOn && validValue(m.warpExit)
                ? m.warpExit : "---");

        if (!m.campusV4.equals("-") || !m.campusV6.equals("-")) {
            flowText.setText("v4: " + NetworkProbe.fmtMB(m.campusV4)
                    + "   v6: " + NetworkProbe.fmtMB(m.campusV6));
        } else {
            flowText.setText("本月流量获取失败");
        }
        String[] cumulative = NetworkProbe.fmtBytesCompactColumn(
                m.flowV4Up, m.flowV4Dn, m.flowV6Up, m.flowV6Dn);
        flowV4Up.setText(cumulative[0]);
        flowV4Dn.setText(cumulative[1]);
        flowV6Up.setText(cumulative[2]);
        flowV6Dn.setText(cumulative[3]);
        rateV4Up.setRate(m.rateV4Up);
        rateV4Dn.setRate(m.rateV4Dn);
        rateV6Up.setRate(m.rateV6Up);
        rateV6Dn.setRate(m.rateV6Dn);
        if (!cfAvailable) {
            cfResultHoldUntil = 0L;
            lastCfDisplayAt = 0L;
            if (cfLatencyText != null) {
                cfLatencyText.setText("---");
            }
        } else if (!cfProbeRunning
                && elapsedNow >= cfResultHoldUntil
                && m.moduleHealthFresh
                && cfLatencyText != null) {
            boolean healthAbnormal = !m.healthWarpOn || m.healthLatencyMs <= 0;
            if (healthAbnormal
                    || lastCfDisplayAt == 0L
                    || elapsedNow - lastCfDisplayAt >= 30000L) {
                cfLatencyText.setText(m.healthDisplayText());
                if (!healthAbnormal) {
                    lastCfDisplayAt = elapsedNow;
                }
            }
        }
        deviceInfo.setText("设备:" + s.hotspotClients + "台");
        lastRefresh.setText("刷新时间:" + m.lastCheck + (m.statusStale ? " 延迟" : ""));
        lastBootTime.setText(formatClock(
                System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()));
        bootTime.setText(formatUptime(android.os.SystemClock.elapsedRealtime()));

        boolean freeflow = m.moduleOnline && s.tunnelIfUp && m.freeflowOn;
        long now = android.os.SystemClock.elapsedRealtime();
        boolean pending = freeflowPendingUntil > 0L && now < freeflowPendingUntil;
        boolean actionFinished = pending
                && (freeflowPendingClose ? !freeflow : freeflow);
        if (actionFinished) {
            freeflowPendingUntil = 0L;
            pending = false;
        }
        if (pending) {
            freeflowButton.setText(
                    freeflowPendingClose ? "关闭中..." : "重启中...");
            freeflowButton.setEnabled(false);
            setBadgeColor(freeflowButton, 0xFF475569);
        } else {
            freeflowPendingUntil = 0L;
            freeflowButton.setEnabled(true);
            freeflowButton.setText(freeflow ? "关闭免流" : "重启免流");
            setBadgeColor(freeflowButton,
                    freeflow ? 0xFF16A34A : 0xFFD97706);
        }
    }

    private static boolean validValue(String value) {
        return value != null && !value.isEmpty() && !"-".equals(value);
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xFF161D26);
        g.setCornerRadius(dp(10));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        parent.addView(c, lp);
        return c;
    }

    private void sectionTitle(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(0xFF2DD4BF);
        v.setTextSize(22);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, 0, 0, dp(4));
        parent.addView(v, wrap());
    }

    private TextView sectionTitleRight(LinearLayout parent, String left, String right) {
        return sectionTitleRight(parent, left, right, 15);
    }

    private TextView sectionTitleRight(LinearLayout parent, String left, String right, int leftSize) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView l = new TextView(this);
        l.setText(left);
        l.setTextColor(0xFF2DD4BF);
        l.setTextSize(leftSize);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        l.setPadding(0, 0, dp(6), 0);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.rightMargin = dp(20);
        row.addView(l, llp);

        TextView r = new TextView(this);
        r.setText(right);
        r.setTextColor(0xFFD7E2EC);
        r.setTextSize(16);
        r.setGravity(Gravity.END);
        r.setSingleLine(true);
        row.addView(r, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row, wrap());
        return r;
    }

    private void addBlank(LinearLayout parent, int height) {
        View blank = new View(this);
        parent.addView(blank, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height));
    }

    private TextView kvRight(LinearLayout parent, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(0xFFB8C4CF);
        l.setTextSize(14);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = new TextView(this);
        v.setText("-");
        v.setTextColor(0xFFD7E2EC);
        v.setTextSize(14);
        v.setGravity(Gravity.END);
        v.setSingleLine(true);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row, wrap());
        return v;
    }

    private TextView kv(LinearLayout parent, String label, String value) {
        TextView v = new TextView(this);
        v.setText(label + "  " + value);
        v.setTextColor(0xFFD7E2EC);
        v.setTextSize(13);
        v.setPadding(0, dp(4), 0, 0);
        parent.addView(v, wrap());
        return v;
    }

    private TextView kv(LinearLayout parent, String label) {
        return kv(parent, label, "-");
    }

    private Button makeButton(String text, int bg, int id) {
        Button b = new Button(this);
        b.setId(id);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(17);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(dp(49));
        b.setSingleLine(true);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(6));
        b.setBackground(g);
        b.setOnClickListener(this);
        return b;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private static final class PollTask implements Runnable {
        private final MainActivity act;
        PollTask(MainActivity act) { this.act = act; }
        @Override
        public void run() {
            if (!act.resumed) {
                return;
            }
            if (MonitorService.instance() == null) {
                MonitorService.start(act);
            }
            StatusModel m = UiState.last;
            if (m != null) {
                act.render(m);
            } else {
                act.refreshAuthButtonTimer();
            }
            long now = android.os.SystemClock.elapsedRealtime();
            if (m != null && m.moduleOnline && m.net.tunnelIfUp && m.freeflowOn
                    && !m.moduleHealthFresh
                    && !act.cfProbeRunning
                    && now >= act.cfResultHoldUntil
                    && (act.lastCfProbeAt == 0L
                    || now - act.lastCfProbeAt >= 30000L)) {
                act.startCfProbe();
            }
            act.handler.postDelayed(act.pollTask, 5000L);
        }
    }

    private static final class UiStateListener implements UiState.Listener {
        private final MainActivity act;

        UiStateListener(MainActivity act) {
            this.act = act;
        }

        @Override
        public void onUiState(StatusModel state) {
            if (!act.resumed || state == null) {
                return;
            }
            act.pendingUiState = state;
            act.handler.removeCallbacks(act.uiRenderTask);
            act.handler.post(act.uiRenderTask);
        }
    }

    private static final class UiRenderTask implements Runnable {
        private final MainActivity act;

        UiRenderTask(MainActivity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (!act.resumed || act.isFinishing() || act.isDestroyed()) {
                return;
            }
            StatusModel state = act.pendingUiState;
            if (state != null) {
                act.render(state);
            }
        }
    }

    /** 横屏时把右侧“流量”卡对齐到左列“状态”卡顶边和“控制”卡底边。 */
    private static final class FlowAligner
            implements android.view.ViewTreeObserver.OnGlobalLayoutListener {
        private final MainActivity act;
        private final LinearLayout left;
        private final LinearLayout right;
        private final View observer;

        FlowAligner(MainActivity act, LinearLayout left, LinearLayout right, View observer) {
            this.act = act;
            this.left = left;
            this.right = right;
            this.observer = observer;
        }

        @Override
        public void onGlobalLayout() {
            if (act.flowCard == null || act.bootCard == null || left.getChildCount() < 2) {
                return;
            }
            View first = left.getChildAt(0);
            View last = left.getChildAt(left.getChildCount() - 1);
            int top = first.getTop();
            int bottom = last.getBottom();
            int rightHeight = right.getHeight();
            if (bottom > top && rightHeight >= bottom) {
                right.setPadding(0, top, 0, rightHeight - bottom);
                LinearLayout.LayoutParams lp =
                        (LinearLayout.LayoutParams) act.flowCard.getLayoutParams();
                lp.topMargin = 0;
                lp.bottomMargin = 0;
                LinearLayout.LayoutParams bp =
                        (LinearLayout.LayoutParams) act.bootCard.getLayoutParams();
                bp.bottomMargin = 0;
                act.flowCard.requestLayout();
                act.bootCard.requestLayout();
                right.requestLayout();
            }
            observer.getViewTreeObserver().removeOnGlobalLayoutListener(this);
        }
    }

    private static String formatUptime(long ms) {
        long s = ms / 1000L;
        final long DAY = 86400L;
        long mo = s / (30L * DAY);
        s %= 30L * DAY;
        long d = s / DAY;
        s %= 86400L;
        long h = s / 3600L;
        s %= 3600L;
        long m = s / 60L;
        return mo + "月 " + d + "天 " + h + "小时 " + m + "分";
    }

    private static String formatClock(long ms) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date(ms));
    }

    private static final class RefreshOnce implements Runnable {
        private final MainActivity act;
        RefreshOnce(MainActivity act) { this.act = act; }
        @Override
        public void run() {
            MonitorService s = MonitorService.instance();
            if (s != null) {
                s.refresh();
            }
        }
    }

    private static final class ApplyRulesTask implements Runnable {
        static final int REFRESH = 0;
        static final int RESTART = 1;
        static final int STOP = 2;

        private final MainActivity act;
        private final int action;

        ApplyRulesTask(MainActivity act, int action) {
            this.act = act;
            this.action = action;
        }

        @Override
        public void run() {
            final Context ctx = act.getApplicationContext();
            if (action == STOP) {
                ModuleBridge.sendCmd(ctx, "stop");
                return;
            }
            final DirectRulesStore.ReloadResult reload =
                    DirectRulesStore.reloadPublicAndPersist(ctx);
            act.handler.post(new RulesToastTask(act, reload));
            if (action == RESTART) {
                AccountConfigManager.ensure(ctx, true, "restart", false);
            } else {
                ModuleBridge.sendCmd(ctx, "refresh");
                AccountConfigManager.ensure(ctx, true, null, false);
            }
        }
    }

    private static final class RulesToastTask implements Runnable {
        private final MainActivity act;
        private final DirectRulesStore.ReloadResult reload;

        RulesToastTask(MainActivity act, DirectRulesStore.ReloadResult reload) {
            this.act = act;
            this.reload = reload;
        }

        @Override
        public void run() {
            if (act.isFinishing() || act.isDestroyed()) {
                return;
            }
            if (!reload.valid) {
                android.widget.Toast.makeText(act, reload.message,
                        android.widget.Toast.LENGTH_LONG).show();
            } else if (reload.changed) {
                android.widget.Toast.makeText(act, reload.message,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static final class ProbeTask implements Runnable {
        private final MainActivity act;
        ProbeTask(MainActivity act) {
            this.act = act;
        }
        @Override
        public void run() {
            final NetworkProbe.CloudflareProbeResult result =
                    NetworkProbe.probeCloudflareLatency();
            AppLog.i("cloudflare latency -> " + result.logText());
            act.handler.post(new CloudflareResultTask(act, result));
        }
    }

    private static final class CloudflareResultTask implements Runnable {
        private final MainActivity act;
        private final NetworkProbe.CloudflareProbeResult result;
        CloudflareResultTask(MainActivity act, NetworkProbe.CloudflareProbeResult result) {
            this.act = act;
            this.result = result;
        }
        @Override
        public void run() {
            act.cfProbeRunning = false;
            if (act.isFinishing() || act.isDestroyed() || act.cfLatencyText == null) {
                return;
            }
            if (!act.cfProbeAllowed()) {
                act.cfResultHoldUntil = 0L;
                act.lastCfDisplayAt = 0L;
                act.cfLatencyText.setText("---");
                return;
            }
            act.cfLatencyText.setText(result.displayText());
            act.lastCfDisplayAt = android.os.SystemClock.elapsedRealtime();
            act.cfResultHoldUntil =
                    android.os.SystemClock.elapsedRealtime() + 5000L;
        }
    }

    private static final class AuthInputFocusClick implements View.OnClickListener {
        private final MainActivity act;
        private final EditText input;

        AuthInputFocusClick(MainActivity act, EditText input) {
            this.act = act;
            this.input = input;
        }

        @Override
        public void onClick(View v) {
            act.showKeyboard(input);
        }
    }

    private static final class CampusAuthTask implements Runnable {
        private final MainActivity act;
        private final AlertDialog dialog;
        private final EditText account;
        private final EditText password;
        private final Button submit;
        private final TextView status;
        private final String username;
        private final String pass;

        CampusAuthTask(MainActivity act, AlertDialog dialog, EditText account,
                       EditText password, Button submit, TextView status,
                       String username, String pass) {
            this.act = act;
            this.dialog = dialog;
            this.account = account;
            this.password = password;
            this.submit = submit;
            this.status = status;
            this.username = username;
            this.pass = pass;
        }

        @Override
        public void run() {
            final CampusAuthClient.Result result =
                    CampusAuthClient.login(act.getApplicationContext(), username, pass);
            act.handler.post(new CampusAuthResultTask(
                    act, dialog, account, password, submit, status,
                    username, pass, result));
        }
    }

    private static final class CfLatencyClick implements View.OnClickListener {
        private final MainActivity act;

        CfLatencyClick(MainActivity act) {
            this.act = act;
        }

        @Override
        public void onClick(View v) {
            act.startCfProbe();
            ModuleBridge.sendCmd(act, "refresh");
            MonitorService service = MonitorService.instance();
            if (service != null) {
                service.refreshAll();
            } else {
                MonitorService.start(act);
                act.handler.postDelayed(new RefreshOnce(act), 500L);
            }
        }
    }

    private static final class DialogDismissClick implements View.OnClickListener {
        private final AlertDialog dialog;

        DialogDismissClick(AlertDialog dialog) {
            this.dialog = dialog;
        }

        @Override
        public void onClick(View v) {
            dialog.dismiss();
        }
    }

    private static final class AuthDialogWidthWatcher implements TextWatcher {
        private final MainActivity act;
        private final AlertDialog dialog;
        private final EditText account;
        private final EditText password;

        AuthDialogWidthWatcher(MainActivity act, AlertDialog dialog,
                               EditText account, EditText password) {
            this.act = act;
            this.dialog = dialog;
            this.account = account;
            this.password = password;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            act.applyAuthDialogWidth(dialog.getWindow(), account, password);
        }
    }

    private static final class EightDotPasswordTransformation
            extends PasswordTransformationMethod {
        @Override
        public CharSequence getTransformation(CharSequence source, View view) {
            return AUTH_PASSWORD_MASK;
        }
    }

    private static final class CampusAuthSubmitClick implements View.OnClickListener {
        private final MainActivity act;
        private final AlertDialog dialog;
        private final EditText account;
        private final EditText password;
        private final Button submit;
        private final TextView status;

        CampusAuthSubmitClick(MainActivity act, AlertDialog dialog, EditText account,
                              EditText password, Button submit, TextView status) {
            this.act = act;
            this.dialog = dialog;
            this.account = account;
            this.password = password;
            this.submit = submit;
            this.status = status;
        }

        @Override
        public void onClick(View v) {
            String user = account.getText().toString().trim();
            String pass = password.getText().toString();
            if (user.isEmpty()) {
                account.setError("请输入账号");
                act.showKeyboard(account);
                return;
            }
            if (pass.isEmpty()) {
                password.setError("请输入密码");
                act.showKeyboard(password);
                return;
            }
            account.setEnabled(false);
            password.setEnabled(false);
            submit.setEnabled(false);
            status.setTextColor(0xFFB8C4CF);
            status.setText("认证中...");
            act.setAuthButtonState("认证中", 0xFF2563EB, false, 0L);
            act.authPool.execute(new CampusAuthTask(
                    act, dialog, account, password, submit, status, user, pass));
        }
    }

    private static final class CampusAuthResultTask implements Runnable {
        private final MainActivity act;
        private final AlertDialog dialog;
        private final EditText account;
        private final EditText password;
        private final Button submit;
        private final TextView status;
        private final String username;
        private final String pass;
        private final CampusAuthClient.Result result;

        CampusAuthResultTask(MainActivity act, AlertDialog dialog, EditText account,
                             EditText password, Button submit, TextView status,
                             String username, String pass,
                             CampusAuthClient.Result result) {
            this.act = act;
            this.dialog = dialog;
            this.account = account;
            this.password = password;
            this.submit = submit;
            this.status = status;
            this.username = username;
            this.pass = pass;
            this.result = result;
        }

        @Override
        public void run() {
            if (act.isFinishing() || act.isDestroyed()) {
                return;
            }
            if (result.success) {
                boolean saved = CampusAuthStore.save(act, username, pass);
                if (!saved) {
                    android.widget.Toast.makeText(act,
                            "认证成功，但凭据未保存", android.widget.Toast.LENGTH_SHORT).show();
                }
                act.setAuthButtonState(
                        "认证成功", 0xFF16A34A, true, AUTH_RESULT_HOLD_MS);
                dialog.dismiss();
                ModuleBridge.sendCmd(act, "refresh");
                MonitorService service = MonitorService.instance();
                if (service != null) {
                    service.refreshAll();
                }
            } else {
                account.setEnabled(true);
                password.setEnabled(true);
                submit.setEnabled(true);
                status.setTextColor(0xFFF59E0B);
                AppLog.i("campus auth failed: " + result.message);
                status.setText(shortAuthMessage(result.message));
                act.setAuthButtonState(
                        "认证失败", 0xFFDC2626, true, AUTH_RESULT_HOLD_MS);
            }
        }

        private static String shortAuthMessage(String raw) {
            String message = raw == null ? "" : raw.trim();
            if (message.isEmpty()) {
                return "认证失败";
            }
            String lower = message.toLowerCase(java.util.Locale.US);
            if (lower.contains("wifi") || lower.contains("wi-fi")
                    || message.contains("无线网络")) {
                return "校园 Wi-Fi 不可用";
            }
            if (message.contains("超时") || lower.contains("timeout")) {
                return "服务器超时";
            }
            if (message.contains("密码") || message.contains("账号")
                    || message.contains("用户")) {
                return "账号或密码错误";
            }
            if (message.contains("HTTP") || message.contains("服务")) {
                return "认证服务异常";
            }
            return "认证失败";
        }
    }

    private static final class EnsureConfig implements Runnable {
        private final Context ctx;
        private final boolean registerIfMissing;
        private final String command;
        private final boolean forceValidate;
        EnsureConfig(MainActivity act, boolean registerIfMissing, String command,
                     boolean forceValidate) {
            this.ctx = act.getApplicationContext();
            this.registerIfMissing = registerIfMissing;
            this.command = command;
            this.forceValidate = forceValidate;
        }
        @Override
        public void run() {
            DirectRulesStore.ensurePublicFiles(ctx);
            AccountConfigManager.ensure(ctx, registerIfMissing, command, forceValidate);
        }
    }
}
