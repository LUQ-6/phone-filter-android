package com.luq.phonefilter;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 设置 / 状态 / 记录界面（纯代码 UI，不依赖 AndroidX 与 XML 布局）。 */
public class MainActivity extends Activity {

    private static final int C_BG = Color.parseColor("#F5F7FB");
    private static final int C_TEXT = Color.parseColor("#0F172A");
    private static final int C_GRAY = Color.parseColor("#64748B");
    private static final int C_PRIMARY = Color.parseColor("#2563EB");
    private static final int C_GREEN = Color.parseColor("#047857");
    private static final int C_RED = Color.parseColor("#B91C1C");

    private FilterEngine.Profile profile;
    private boolean updating = false;

    private RadioGroup modeGroup;
    private RadioButton rbStandard, rbStudy, rbStrict;
    private TextView modeDesc;
    private SeekBar thresholdBar;
    private TextView thresholdLabel;
    private CheckBox cbBlockFold, cbBlockEnt;
    private TextView blockListText, passListText, appListText;
    private TextView statusText, statsText, recordsText, serviceHint;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            refreshLive();
            handler.postDelayed(this, 1500);
        }
    };

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private LinearLayout.LayoutParams lpTop(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1.0f);
        return t;
    }

    private Button button(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        b.setTextColor(primary ? Color.WHITE : C_PRIMARY);
        b.setBackgroundColor(primary ? C_PRIMARY : Color.parseColor("#EFF6FF"));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        return b;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), Color.parseColor("#E2E8F0"));
        l.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(12);
        l.setLayoutParams(p);
        return l;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        refreshAll();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
        tryRebind();
        handler.removeCallbacks(poller);
        handler.postDelayed(poller, 1500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poller);
    }

    private void tryRebind() {
        if (isAccessGranted() && !FilterService.connected) {
            try {
                NotificationListenerService.requestRebind(new ComponentName(this, FilterService.class));
            } catch (Exception ignored) {
            }
        }
    }

    private boolean isAccessGranted() {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            return enabled != null && enabled.contains(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    // ===================================================================== UI
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(C_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));
        scroll.addView(root);

        // 标题
        TextView title = text("消息过滤器", 24f, C_TEXT, true);
        root.addView(title);
        TextView sub = text("本地离线分类 · 真实拦截通知栏推送（模型 + 规则 + 学习模式）", 12f, C_GRAY, false);
        root.addView(sub);

        // ---------------- 通知使用权 ----------------
        LinearLayout c1 = card();
        root.addView(c1);
        c1.addView(text("① 开启通知使用权", 16f, C_TEXT, true));
        statusText = text("通知使用权：检查中…", 13f, C_TEXT, false);
        addViewWrap(c1, statusText);
        Button openBtn = button("打开「通知使用权」设置", true);
        openBtn.setLayoutParams(lpTop(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), 8));
        openBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_SETTINGS));
                    } catch (Exception ignored) {
                    }
                }
            }
        });
        c1.addView(openBtn);
        serviceHint = text("在系统列表里找到「消息过滤器」并允许；开启后本 App 才能读取通知。", 11.5f, C_GRAY, false);
        addViewWrap(c1, serviceHint);

        // ---------------- 模式 ----------------
        LinearLayout c2 = card();
        root.addView(c2);
        c2.addView(text("② 过滤模式", 16f, C_TEXT, true));
        modeGroup = new RadioGroup(this);
        modeGroup.setOrientation(RadioGroup.HORIZONTAL);
        rbStandard = new RadioButton(this);
        rbStandard.setText("标准模式");
        rbStudy = new RadioButton(this);
        rbStudy.setText("学习模式");
        rbStrict = new RadioButton(this);
        rbStrict.setText("严格模式");
        rbStandard.setId(View.generateViewId());
        rbStudy.setId(View.generateViewId());
        rbStrict.setId(View.generateViewId());
        modeGroup.addView(rbStandard);
        modeGroup.addView(rbStudy);
        modeGroup.addView(rbStrict);
        addViewWrap(c2, modeGroup);
        modeDesc = text("", 11.5f, C_GRAY, false);
        addViewWrap(c2, modeDesc);
        modeGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (updating) return;
                String mode = checkedId == rbStudy.getId() ? "study" : (checkedId == rbStrict.getId() ? "strict" : "standard");
                profile.mode = mode;
                profile.threshold = "strict".equals(mode) ? 0.35f : 0.5f;
                Store.saveProfile(MainActivity.this, profile);
                updating = true;
                thresholdBar.setProgress(Math.round((profile.threshold - 0.2f) * 100));
                thresholdLabel.setText(thresholdText(profile.threshold));
                updating = false;
                modeDesc.setText(modeDesc(mode));
                Toast.makeText(MainActivity.this, "已切换：" + modeName(mode), Toast.LENGTH_SHORT).show();
            }
        });

        // ---------------- 阈值 ----------------
        addViewTop(c2, text("③ 判定阈值", 16f, C_TEXT, true), 12);
        thresholdBar = new SeekBar(this);
        thresholdBar.setMax(70); // 0.20 ~ 0.90
        thresholdBar.setLayoutParams(lpTop(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        c2.addView(thresholdBar);
        thresholdLabel = text("", 12.5f, C_TEXT, false);
        addViewWrap(c2, thresholdLabel);
        thresholdBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (updating || !fromUser) return;
                profile.threshold = 0.2f + progress / 100f;
                thresholdLabel.setText(thresholdText(profile.threshold));
                Store.saveProfile(MainActivity.this, profile);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        // ---------------- 个性化 ----------------
        LinearLayout c3 = card();
        root.addView(c3);
        c3.addView(text("④ 个性化屏蔽方案", 16f, C_TEXT, true));
        addViewTop(c3, text("长按下方列表可清空；设置保存在本机，不上传网络。", 11f, C_GRAY, false), 4);
        blockListText = addKeywordRow(c3, "自定义屏蔽词（命中即拦截，如：兼职、抽奖）", "输入后点添加", 0);
        passListText = addKeywordRow(c3, "自定义放行词（命中即放行，如：导师、补课）", "输入后点添加", 1);
        appListText = addKeywordRow(c3, "屏蔽 App / 发送者（命中即拦截，如：抖音、微博）", "输入后点添加", 2);
        cbBlockFold = new CheckBox(this);
        cbBlockFold.setText("营销 / 内容推送直接拦截（不折叠）");
        cbBlockFold.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cbBlockFold.setTextColor(C_TEXT);
        cbBlockFold.setLayoutParams(lpTop(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        c3.addView(cbBlockFold);
        cbBlockEnt = new CheckBox(this);
        cbBlockEnt.setText("学习模式下娱乐类直接拦截（不折叠）");
        cbBlockEnt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cbBlockEnt.setTextColor(C_TEXT);
        c3.addView(cbBlockEnt);
        cbBlockFold.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updating) return;
            profile.blockFold = isChecked;
            Store.saveProfile(MainActivity.this, profile);
        });
        cbBlockEnt.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updating) return;
            profile.blockEnt = isChecked;
            Store.saveProfile(MainActivity.this, profile);
        });

        // ---------------- 统计与记录 ----------------
        LinearLayout c4 = card();
        root.addView(c4);
        c4.addView(text("⑤ 拦截 / 折叠记录", 16f, C_TEXT, true));
        statsText = text("已处理 0 · 拦截 0 · 折叠 0 · 放行 0", 13f, C_TEXT, true);
        addViewWrap(c4, statsText);
        recordsText = text("暂无记录 —— 收到通知后，命中拦截/折叠的记录会显示在这里。", 12f, C_GRAY, false);
        addViewWrap(c4, recordsText);
        Button reset = button("清空记录与统计", false);
        reset.setLayoutParams(lpTop(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38), 8));
        reset.setOnClickListener(v -> {
            Store.resetRecords(MainActivity.this);
            refreshLive();
            Toast.makeText(MainActivity.this, "已清空记录与统计", Toast.LENGTH_SHORT).show();
        });
        c4.addView(reset);

        // ---------------- 说明 ----------------
        LinearLayout c5 = card();
        root.addView(c5);
        c5.addView(text("使用说明与边界", 15f, C_TEXT, true));
        addViewTop(c5, text(
                "1. 开启通知使用权后，收到新通知时：模型 + 规则判定为「拦截」或「折叠」的，会取消该通知并记入上方记录；「放行」的保持原样。\n"
                        + "2. 学习模式：学习通/教务/老师/图书馆/作业/考试等学业消息优先放行；抖音/游戏/追剧/微博等娱乐内容与营销推送折叠。\n"
                        + "3. 严格模式：营销/内容/娱乐与折叠区一律拦截（阈值预设 0.35）。\n"
                        + "4. 仅处理文字通知；系统常驻、媒体播放、前台服务与通知组汇总会被跳过。\n"
                        + "5. 本 App 只取消通知栏通知，不删除短信 —— 短信仍会留在系统短信 App 的收件箱里。\n"
                        + "6. 部分手机需在系统设置里允许本 App 后台运行/自启动，否则服务可能被系统清理。\n"
                        + "7. 模型文件内嵌在 APK（约 230 KB 资源），完全离线；卸载 App 或撤销通知使用权即恢复原状。",
                11.5f, C_GRAY, false), 6);

        setContentView(scroll);
    }

    private void addViewWrap(LinearLayout parent, View v) {
        parent.addView(v, lpTopWrap(v));
    }

    private void addViewTop(LinearLayout parent, View v, int top) {
        parent.addView(v, lpTop(v, top));
    }

    private LinearLayout.LayoutParams lpTopWrap(View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6);
        return p;
    }

    private LinearLayout.LayoutParams lpTop(View v, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }

    private String modeName(String mode) {
        if ("study".equals(mode)) return "学习模式";
        if ("strict".equals(mode)) return "严格模式";
        return "标准模式";
    }

    private String modeDesc(String mode) {
        if ("study".equals(mode)) return "学习模式：学习通/教务/老师/图书馆等学业消息优先放行；抖音、游戏、追剧、微博等娱乐与营销推送静默折叠。";
        if ("strict".equals(mode)) return "严格模式：营销/内容/娱乐与折叠区一律拦截，阈值预设 0.35。";
        return "标准模式：模型概率 + 通用白名单/风险规则（与网页版默认一致）。";
    }

    private String thresholdText(float t) {
        return String.format(Locale.ROOT, "阈值 %.2f：概率 ≥ %.2f 拦截；≥ %.2f 折叠；低于 %.2f 放行", t, t, t * 0.65f, t * 0.65f);
    }

    /** 一行关键词输入：label + [EditText][添加] + 列表（长按清空）。返回列表 TextView。 */
    private TextView addKeywordRow(LinearLayout parent, String label, String hint, final int which) {
        addViewTop(parent, text(label, 13f, C_TEXT, true), 10);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(lpTop(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        final EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, dp(42), 1f);
        row.addView(input, ip);
        Button add = button("添加", false);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        bp.leftMargin = dp(8);
        row.addView(add, bp);
        parent.addView(row);
        final TextView listView = text("（空）", 12f, C_GRAY, false);
        listView.setLayoutParams(lpTop(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        parent.addView(listView);
        listView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                currentList(which).clear();
                Store.saveProfile(MainActivity.this, profile);
                updateLists();
                Toast.makeText(MainActivity.this, "已清空", Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String s = input.getText().toString().trim();
                if (s.isEmpty()) return;
                if (s.length() > 12) s = s.substring(0, 12);
                List<String> list = currentList(which);
                if (!list.contains(s)) {
                    list.add(s);
                    Store.saveProfile(MainActivity.this, profile);
                }
                input.setText("");
                updateLists();
            }
        });
        return listView;
    }

    private List<String> currentList(int which) {
        if (which == 0) return profile.customBlock;
        if (which == 1) return profile.customPass;
        return profile.blockApps;
    }

    private void updateLists() {
        blockListText.setText(listText(profile.customBlock));
        passListText.setText(listText(profile.customPass));
        appListText.setText(listText(profile.blockApps));
    }

    private String listText(List<String> list) {
        if (list == null || list.isEmpty()) return "（空）";
        StringBuilder sb = new StringBuilder("已添加：" );
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    // ===================================================================== 刷新
    private void refreshAll() {
        profile = Store.loadProfile(this);
        updating = true;
        if ("study".equals(profile.mode)) rbStudy.setChecked(true);
        else if ("strict".equals(profile.mode)) rbStrict.setChecked(true);
        else rbStandard.setChecked(true);
        thresholdBar.setProgress(Math.round((profile.threshold - 0.2f) * 100));
        thresholdLabel.setText(thresholdText(profile.threshold));
        modeDesc.setText(modeDesc(profile.mode));
        cbBlockFold.setChecked(profile.blockFold);
        cbBlockEnt.setChecked(profile.blockEnt);
        updateLists();
        updating = false;
        refreshLive();
    }

    private void refreshLive() {
        if (profile == null) profile = Store.loadProfile(this);
        boolean granted = isAccessGranted();
        String st;
        if (FilterService.lastError != null) {
            st = "引擎加载失败：" + FilterService.lastError + "（请把此信息反馈，我会修复）";
            statusText.setTextColor(C_RED);
        } else if (!granted) {
            st = "通知使用权：未开启 —— 请点下方按钮，在系统列表里允许「消息过滤器」";
            statusText.setTextColor(C_RED);
        } else if (FilterService.connected) {
            st = "通知使用权：已开启 · 服务已连接 · 正在保护通知栏";
            statusText.setTextColor(C_GREEN);
        } else {
            st = "通知使用权：已开启 · 等待系统绑定服务（收到通知时会自动工作）";
            statusText.setTextColor(C_PRIMARY);
        }
        statusText.setText(st);

        int[] s = Store.loadStats(this);
        statsText.setText("已处理 " + s[0] + " · 拦截 " + s[1] + " · 折叠 " + s[2] + " · 放行 " + s[3]);

        JSONArray arr = Store.loadRecords(this);
        if (arr.length() == 0) {
            recordsText.setText("暂无记录 —— 收到通知后，命中拦截/折叠的记录会显示在这里。");
            recordsText.setTextColor(C_GRAY);
            return;
        }
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
        int shown = 0;
        for (int i = arr.length() - 1; i >= 0 && shown < 25; i--, shown++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String action = o.optString("action", "");
            String app = o.optString("app", "");
            String sender = o.optString("sender", "");
            String text = o.optString("text", "");
            double p = o.optDouble("p", 0.0);
            long t = o.optLong("t", 0L);
            String time = fmt.format(new Date(t));
            if (sb.length() > 0) sb.append("\n");
            sb.append("[").append(time).append("] ").append(action).append(" · ").append(app);
            if (!sender.isEmpty() && !sender.equals(app)) sb.append(" · ").append(sender);
            sb.append(" · ").append(String.format(Locale.ROOT, "%.1f%%", p * 100));
            sb.append("\n").append(text);
        }
        recordsText.setText(sb.toString());
        recordsText.setTextColor(C_TEXT);
    }
}
