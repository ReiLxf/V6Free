package com.ustb.v6free;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Small editor for the public direct-domain list. */
public final class DirectRulesDialog {

    private DirectRulesDialog() {}

    public interface SavedCallback {
        void onSaved();
    }

    public static void show(final Activity activity, final SavedCallback callback) {
        new Thread(new LoadRulesTask(activity, callback),
                "direct-rules-load").start();
    }

    private static void showLoaded(final Activity activity, final SavedCallback callback,
                                   final DirectRulesStore.Rules initial) {
        final List<String> domains = new ArrayList<String>(initial.domains);

        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 16), dp(activity, 14),
                dp(activity, 16), dp(activity, 14));

        final CheckBox enabled = new CheckBox(activity);
        enabled.setText("启用直连规则");
        enabled.setTextColor(Color.WHITE);
        enabled.setTextSize(16);
        enabled.setChecked(initial.enabled);
        content.addView(enabled, wrap());

        final LinearLayout inputRow = new LinearLayout(activity);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams inputRowLp = wrap();
        inputRowLp.topMargin = dp(activity, 8);
        content.addView(inputRow, inputRowLp);

        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextColor(0xFFF1F5F9);
        input.setHintTextColor(0xFF7F8B98);
        input.setTextSize(16);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("输入域名或完整 URL");
        input.setPadding(dp(activity, 10), 0, dp(activity, 10), 0);
        input.setBackgroundColor(0xFF0F151C);
        inputRow.addView(input, new LinearLayout.LayoutParams(
                0, dp(activity, 44), 1f));

        Button add = dialogButton(activity, "添加", 0xFF2563EB);
        LinearLayout.LayoutParams addLp =
                new LinearLayout.LayoutParams(dp(activity, 66), dp(activity, 44));
        addLp.leftMargin = dp(activity, 6);
        inputRow.addView(add, addLp);

        final ScrollView listScroll = new ScrollView(activity);
        final LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(list, wrap());
        LinearLayout.LayoutParams listLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 190));
        listLp.topMargin = dp(activity, 8);
        content.addView(listScroll, listLp);

        TextView path = new TextView(activity);
        path.setText(DirectRulesStore.publicJsonPath());
        path.setTextColor(0xFF8FA3B5);
        path.setTextSize(12);
        path.setSingleLine(false);
        LinearLayout.LayoutParams pathLp = wrap();
        pathLp.topMargin = dp(activity, 5);
        content.addView(path, pathLp);

        final LinearLayout bottom = new LinearLayout(activity);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.END);
        LinearLayout.LayoutParams bottomLp = wrap();
        bottomLp.topMargin = dp(activity, 8);
        content.addView(bottom, bottomLp);

        Button cancel = dialogButton(activity, "取消", 0xFF475569);
        bottom.addView(cancel, new LinearLayout.LayoutParams(
                dp(activity, 72), dp(activity, 42)));
        Button save = dialogButton(activity, "保存", 0xFF16A34A);
        LinearLayout.LayoutParams saveLp =
                new LinearLayout.LayoutParams(dp(activity, 72), dp(activity, 42));
        saveLp.leftMargin = dp(activity, 7);
        bottom.addView(save, saveLp);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .create();

        renderDomainList(activity, list, domains);

        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    String domain = DirectRulesStore.normalizeUserInput(
                            input.getText().toString());
                    if (domains.contains(domain)) {
                        Toast.makeText(activity, "已存在", Toast.LENGTH_SHORT).show();
                    } else {
                        domains.add(domain);
                        renderDomainList(activity, list, domains);
                    }
                    input.setText("");
                } catch (IllegalArgumentException ex) {
                    input.setError(ex.getMessage());
                }
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String pending = input.getText().toString().trim();
                if (!pending.isEmpty()) {
                    try {
                        String domain = DirectRulesStore.normalizeUserInput(pending);
                        if (!domains.contains(domain)) {
                            domains.add(domain);
                        }
                    } catch (IllegalArgumentException ex) {
                        input.setError(ex.getMessage());
                        return;
                    }
                }
                save.setEnabled(false);
                final boolean enabledValue = enabled.isChecked();
                final List<String> snapshot = new ArrayList<String>(domains);
                new Thread(new SaveRulesTask(activity, dialog, save,
                        enabledValue, snapshot, callback),
                        "direct-rules-save").start();
            }
        });

        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.getDecorView().setPadding(0, 0, 0, 0);
            GradientDrawable background = new GradientDrawable();
            background.setColor(0xFF161D26);
            background.setCornerRadius(dp(activity, 10));
            background.setStroke(dp(activity, 1), 0xFF2A3542);
            window.setBackgroundDrawable(background);
            int width = Math.min(dp(activity, 430),
                    activity.getResources().getDisplayMetrics().widthPixels
                            - dp(activity, 24));
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static final class LoadRulesTask implements Runnable {
        private final Activity activity;
        private final SavedCallback callback;

        LoadRulesTask(Activity activity, SavedCallback callback) {
            this.activity = activity;
            this.callback = callback;
        }

        @Override
        public void run() {
            final DirectRulesStore.Rules initial =
                    DirectRulesStore.loadEditable(activity.getApplicationContext());
            activity.runOnUiThread(new ShowLoadedTask(activity, callback, initial));
        }
    }

    private static final class ShowLoadedTask implements Runnable {
        private final Activity activity;
        private final SavedCallback callback;
        private final DirectRulesStore.Rules initial;

        ShowLoadedTask(Activity activity, SavedCallback callback,
                       DirectRulesStore.Rules initial) {
            this.activity = activity;
            this.callback = callback;
            this.initial = initial;
        }

        @Override
        public void run() {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            showLoaded(activity, callback, initial);
        }
    }

    private static final class SaveRulesTask implements Runnable {
        private final Activity activity;
        private final AlertDialog dialog;
        private final Button save;
        private final boolean enabled;
        private final List<String> domains;
        private final SavedCallback callback;

        SaveRulesTask(Activity activity, AlertDialog dialog, Button save,
                      boolean enabled, List<String> domains,
                      SavedCallback callback) {
            this.activity = activity;
            this.dialog = dialog;
            this.save = save;
            this.enabled = enabled;
            this.domains = domains;
            this.callback = callback;
        }

        @Override
        public void run() {
            final boolean saved = DirectRulesStore.savePublic(
                    activity.getApplicationContext(), enabled, domains);
            activity.runOnUiThread(new SaveRulesResultTask(
                    activity, dialog, save, saved, callback));
        }
    }

    private static final class SaveRulesResultTask implements Runnable {
        private final Activity activity;
        private final AlertDialog dialog;
        private final Button save;
        private final boolean saved;
        private final SavedCallback callback;

        SaveRulesResultTask(Activity activity, AlertDialog dialog, Button save,
                            boolean saved, SavedCallback callback) {
            this.activity = activity;
            this.dialog = dialog;
            this.save = save;
            this.saved = saved;
            this.callback = callback;
        }

        @Override
        public void run() {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            if (saved) {
                dialog.dismiss();
                Toast.makeText(activity, "配置已保存", Toast.LENGTH_SHORT).show();
                if (callback != null) {
                    callback.onSaved();
                }
            } else {
                save.setEnabled(true);
                Toast.makeText(activity, "保存失败", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static Button dialogButton(Activity activity, String text, int color) {
        Button button = new Button(activity);
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(dp(activity, 42));
        button.setSingleLine(true);
        button.setPadding(dp(activity, 8), 0, dp(activity, 8), 0);
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(activity, 6));
        button.setBackground(background);
        return button;
    }

    private static void renderDomainList(Activity activity, LinearLayout list,
                                         List<String> domains) {
        list.removeAllViews();
        if (domains.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("空");
            empty.setTextColor(0xFF7F8B98);
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            list.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)));
            return;
        }
        for (int i = 0; i < domains.size(); i++) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rowLp = wrap();
            rowLp.topMargin = i == 0 ? 0 : dp(activity, 5);
            list.addView(row, rowLp);

            TextView value = new TextView(activity);
            value.setText(domains.get(i));
            value.setTextColor(0xFFD7E2EC);
            value.setTextSize(15);
            value.setTypeface(Typeface.MONOSPACE);
            value.setSingleLine(true);
            value.setPadding(dp(activity, 10), 0, dp(activity, 10), 0);
            value.setBackgroundColor(0xFF0F151C);
            row.addView(value, new LinearLayout.LayoutParams(
                    0, dp(activity, 42), 1f));

            Button remove = dialogButton(activity, "删除", 0xFFDC2626);
            LinearLayout.LayoutParams removeLp =
                    new LinearLayout.LayoutParams(
                            dp(activity, 66), dp(activity, 42));
            removeLp.leftMargin = dp(activity, 6);
            row.addView(remove, removeLp);
            remove.setOnClickListener(new RemoveDomainClick(
                    activity, list, domains, domains.get(i)));
        }
    }

    private static final class RemoveDomainClick implements View.OnClickListener {
        private final Activity activity;
        private final LinearLayout list;
        private final List<String> domains;
        private final String domain;

        RemoveDomainClick(Activity activity, LinearLayout list,
                          List<String> domains, String domain) {
            this.activity = activity;
            this.list = list;
            this.domains = domains;
            this.domain = domain;
        }

        @Override
        public void onClick(View v) {
            domains.remove(domain);
            renderDomainList(activity, list, domains);
        }
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(activity.getResources().getDisplayMetrics().density
                * value);
    }
}
