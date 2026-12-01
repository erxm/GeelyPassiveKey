package com.luca.geelykeyradar;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 首次连接向导（4 步闭环）：
 * 1) 选择品牌与车型；2) 必要权限检查；3) 官方端首连学习蓝牙地址；4) 首连完成与可选试控。
 *
 * 所有状态均来自 PermissionAudit、VehicleIdentityStore 与 PassiveKeyService 实时快照，不做假打钩。
 */
public class FirstConnectGuideActivity extends Activity {
    private static final int COLOR_BG = Color.rgb(8, 13, 18);
    private static final int COLOR_CARD = Color.rgb(17, 24, 32);
    private static final int COLOR_CARD_SOFT = Color.rgb(24, 34, 45);
    private static final int COLOR_TEXT = Color.rgb(232, 238, 245);
    private static final int COLOR_MUTED = Color.rgb(156, 171, 186);
    private static final int COLOR_ACCENT = Color.rgb(102, 211, 250);
    private static final int COLOR_ACCENT_SOFT = Color.rgb(16, 59, 76);
    private static final int COLOR_GREEN = Color.rgb(101, 214, 163);
    private static final int COLOR_GREEN_SOFT = Color.rgb(20, 59, 43);
    private static final int COLOR_AMBER = Color.rgb(247, 198, 91);
    private static final int COLOR_AMBER_SOFT = Color.rgb(58, 47, 20);
    private static final int COLOR_RED = Color.rgb(255, 154, 168);
    private static final int COLOR_RED_SOFT = Color.rgb(68, 31, 38);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<View> progressSegments = new ArrayList<>();
    private LinearLayout content;
    private ScrollView scrollView;
    private TextView stepCounterView;

    private PassiveKeyService service;
    private boolean bound;
    private boolean binding;
    private boolean resumed;
    private String lastSignature = "";
    private boolean forceEditVehicle;

    private OfficialBrandPolicy.Brand draftBrand = OfficialBrandPolicy.Brand.AUTO;
    private String draftModelHint = "";
    private String draftAlias = "";
    private String draftVin = "";
    private boolean draftInitialized;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder instanceof PassiveKeyService.LocalBinder) {
                service = ((PassiveKeyService.LocalBinder) binder).getService();
            }
            bound = true;
            binding = false;
            lastSignature = "";
            refreshUi();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            bound = false;
            binding = false;
            lastSignature = "";
            refreshUi();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            refreshUi();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(COLOR_BG);
        window.setNavigationBarColor(COLOR_BG);
        if (Build.VERSION.SDK_INT >= 26) {
            window.getDecorView().setSystemUiVisibility(0);
        }
        initDraftBrand();
        buildShell();
        refreshUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        startAndBindService();
        if (KeyNotificationBridgeService.isNotificationListenerEnabled(this)
                && !KeyNotificationBridgeService.isListenerConnected()) {
            KeyNotificationBridgeService.ensureRebound(this);
            KeyNotificationBridgeService.requestImmediateRecovery(this);
        }
        lastSignature = "";
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(ticker);
        if (bound || binding) {
            try {
                unbindService(connection);
            } catch (Throwable ignored) {
            }
            bound = false;
            binding = false;
            service = null;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void initDraftBrand() {
        if (draftInitialized) return;
        draftInitialized = true;
        VehicleIdentityStore store = new VehicleIdentityStore(this);
        VehicleGarage garage = store.loadGarage();
        if (!garage.profiles.isEmpty()) {
            VehicleProfile first = garage.findById(garage.learningProfileId);
            if (first == null) first = garage.profiles.get(0);
            draftBrand = first.brand;
            draftModelHint = first.modelHint;
            draftAlias = first.alias;
            if (first.identity != null) {
                draftVin = !first.identity.vinTail3.isEmpty()
                        ? first.identity.vinTail3 : first.identity.vinTail2;
            }
            return;
        }
        draftBrand = FirstConnectFlow.defaultBrandSuggestion(
                OfficialTarget.isConsumerInstalled(this),
                OfficialTarget.isGalaxyInstalled(this),
                OfficialTarget.isLynkcoInstalled(this),
                OfficialTarget.isGeometryInstalled(this));
    }

    private void startAndBindService() {
        VehicleIdentityStore store = new VehicleIdentityStore(this);
        if (store.isServiceEnabled()) {
            try {
                Intent svc = new Intent(this, PassiveKeyService.class);
                svc.setAction(PassiveKeyService.ACTION_START);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc);
                } else {
                    startService(svc);
                }
            } catch (Throwable ignored) {
            }
        }
        if (!bound && !binding) {
            try {
                Intent bind = new Intent(this, PassiveKeyService.class);
                binding = bindService(bind, connection, Context.BIND_AUTO_CREATE);
            } catch (Throwable ignored) {
                binding = false;
            }
        }
    }

    private void buildShell() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(COLOR_BG);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(10), dp(16), dp(8));
        TextView back = text("‹", 34, COLOR_TEXT, Typeface.NORMAL);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("返回");
        back.setOnClickListener(v -> dismissAndClose());
        top.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.HORIZONTAL);
        center.setGravity(Gravity.CENTER);
        progressSegments.clear();
        for (int i = 0; i < FirstConnectFlow.Step.values().length; i++) {
            View seg = new View(this);
            LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(0, dp(3), 1f);
            if (i > 0) segLp.leftMargin = dp(6);
            seg.setBackground(rounded(Color.rgb(48, 64, 83), 2));
            center.addView(seg, segLp);
            progressSegments.add(seg);
        }
        LinearLayout.LayoutParams centerLp = new LinearLayout.LayoutParams(0, dp(20), 1f);
        centerLp.leftMargin = dp(10);
        centerLp.rightMargin = dp(10);
        top.addView(center, centerLp);

        stepCounterView = text("1/4", 13, COLOR_MUTED, Typeface.BOLD);
        stepCounterView.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        top.addView(stepCounterView, new LinearLayout.LayoutParams(dp(40), dp(48)));

        TextView skip = text("跳过", 13, COLOR_ACCENT, Typeface.BOLD);
        skip.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        skip.setPadding(dp(8), 0, dp(4), 0);
        skip.setClickable(true);
        skip.setFocusable(true);
        skip.setOnClickListener(v -> dismissAndClose());
        top.addView(skip, new LinearLayout.LayoutParams(dp(50), dp(48)));
        screen.addView(top);

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22), dp(10), dp(22), dp(30));
        scrollView.addView(content, new ScrollView.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));
        screen.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(screen);
    }

    private void refreshUi() {
        if (!resumed) return;
        VehicleIdentityStore store = new VehicleIdentityStore(this);
        VehicleGarage garage = store.loadGarage();
        PassiveKeyService.Status status = service != null ? service.getStatus() : null;
        PermissionAudit.Result audit = PermissionAudit.evaluate(PermissionStatus.read(this, status));

        boolean anyLearned = false;
        for (VehicleProfile profile : garage.profiles) {
            if (profile.hasLearnedAddress()) {
                anyLearned = true;
                break;
            }
        }
        VehicleProfile focus = garage.findById(garage.learningProfileId);
        if (focus == null) focus = garage.findById(garage.pinnedProfileId);
        if (focus == null && !garage.profiles.isEmpty()) focus = garage.profiles.get(0);
        OfficialBrandPolicy.Brand targetBrand = focus != null
                ? focus.brand : draftBrand;
        boolean officialInstalled = GeelyBridge.isTargetInstalled(this, garage.brandMode, targetBrand);

        boolean signalFresh = status != null && status.rssi > -127 && status.rssi < 0
                && status.lastSampleAgeMs >= 0L && status.lastSampleAgeMs <= 4000L;

        FirstConnectFlow.Input input = new FirstConnectFlow.Input();
        input.hasGarageProfile = !forceEditVehicle && !garage.profiles.isEmpty();
        input.hasLearnedAddress = focus != null && focus.hasLearnedAddress();
        input.anyGarageLearnedAddress = !forceEditVehicle && anyLearned;
        input.permissionsReady = audit.essentialReady();
        input.officialAppInstalled = officialInstalled;
        input.signalFresh = signalFresh;
        input.officialConnected = status != null && status.geelyConnected;
        input.systemCarConnectedNoNotification = status != null && status.systemCarConnectedNoNotification;
        input.onboardingCompleted = store.isOnboardingCompleted();
        input.onboardingDismissed = store.isOnboardingDismissed();

        FirstConnectFlow.State state = FirstConnectFlow.evaluate(input);
        String signature = state.step.name() + "|" + state.blocker.name() + "|" + forceEditVehicle
                + "|" + draftBrand.name() + "|" + draftModelHint
                + "|" + (focus != null ? focus.id + ":" + focus.brand + ":" + focus.displayTitle() : "none")
                + "|" + audit.requiredReady + "/" + audit.requiredTotal
                + "|" + (audit.nextRequired != null ? audit.nextRequired.item.name() : "none")
                + "|" + officialInstalled
                + "|" + signalFresh + ":" + (status != null ? status.rssi : -127)
                + "|" + (status != null && status.geelyConnected)
                + "|" + (status != null && status.manualControlEnabled)
                + "|" + (status != null ? status.activeOfficialPkg : "");
        if (signature.equals(lastSignature)) return;
        lastSignature = signature;

        updateProgressBar(state.step);
        content.removeAllViews();
        switch (state.step) {
            case SELECT_VEHICLE:
                renderStep1SelectVehicle(focus);
                break;
            case PERMISSIONS:
                renderStep2Permissions(audit);
                break;
            case CONNECT_LEARN:
                renderStep3ConnectLearn(state, focus, status);
                break;
            case COMPLETED:
                renderStep4Completed(state, focus, status);
                break;
        }
    }

    private void updateProgressBar(FirstConnectFlow.Step step) {
        stepCounterView.setText(step.number + "/4");
        for (int i = 0; i < progressSegments.size(); i++) {
            boolean done = (i + 1) < step.number || step == FirstConnectFlow.Step.COMPLETED;
            boolean current = (i + 1) == step.number;
            int color = done ? COLOR_GREEN : (current ? COLOR_ACCENT : Color.rgb(48, 64, 83));
            progressSegments.get(i).setBackground(rounded(color, 2));
        }
    }

    private void renderStep1SelectVehicle(VehicleProfile existing) {
        content.addView(badge("第 1 步 · 选择车型与品牌", COLOR_ACCENT, COLOR_ACCENT_SOFT));
        TextView title = text("你平时用哪款官方 App 控车？", 24, COLOR_TEXT, Typeface.BOLD);
        LinearLayout.LayoutParams tLp = lpTop(14);
        content.addView(title, tLp);
        content.addView(text("先选定你的品牌与车型，后续向导会自动检测对应官方端并引导首次连接。",
                14, COLOR_MUTED, Typeface.NORMAL), lpTop(8));

        LinearLayout installedCard = infoCard("本机已检测到的官方客户端",
                OfficialTarget.installedSummary(this), COLOR_CARD, COLOR_MUTED);
        content.addView(installedCard, lpTop(16));

        LinearLayout formCard = card();
        formCard.addView(text("1. 选择官方品牌", 14, COLOR_TEXT, Typeface.BOLD));

        final OfficialBrandPolicy.Brand[] choices = new OfficialBrandPolicy.Brand[]{
                OfficialBrandPolicy.Brand.CONSUMER,
                OfficialBrandPolicy.Brand.GALAXY,
                OfficialBrandPolicy.Brand.LYNKCO,
                OfficialBrandPolicy.Brand.GEOMETRY,
                OfficialBrandPolicy.Brand.AUTO
        };
        final String[] labels = new String[]{"吉利汽车", "吉利银河", "领克", "吉利几何", "自动识别"};
        final TextView[] pills = new TextView[choices.length];

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < choices.length; i++) {
            final OfficialBrandPolicy.Brand brand = choices[i];
            TextView pill = text(labels[i], 12, COLOR_TEXT, Typeface.BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setClickable(true);
            pill.setFocusable(true);
            pills[i] = pill;
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i < 3) {
                if (i < 2) pLp.rightMargin = dp(6);
                row1.addView(pill, pLp);
            } else {
                if (i == 3) pLp.rightMargin = dp(6);
                row2.addView(pill, pLp);
            }
        }
        formCard.addView(row1, lpTop(10));
        formCard.addView(row2, lpTop(6));

        formCard.addView(text("2. 快捷选择车型", 14, COLOR_TEXT, Typeface.BOLD), lpTop(16));
        EditText aliasInput = new EditText(this);
        aliasInput.setHint("车辆名称/别名（如：银河E5 / 领克08）");
        aliasInput.setSingleLine(true);
        aliasInput.setTextColor(COLOR_TEXT);
        aliasInput.setHintTextColor(COLOR_MUTED);
        aliasInput.setText(draftAlias);

        final Runnable updatePills = () -> {
            for (int i = 0; i < choices.length; i++) {
                boolean active = draftBrand == choices[i];
                pills[i].setTextColor(active ? COLOR_ACCENT : COLOR_MUTED);
                pills[i].setBackground(rounded(active ? COLOR_ACCENT_SOFT : COLOR_CARD_SOFT, 10));
            }
        };
        updatePills.run();
        for (int i = 0; i < choices.length; i++) {
            final OfficialBrandPolicy.Brand b = choices[i];
            pills[i].setOnClickListener(v -> {
                draftBrand = b;
                updatePills.run();
            });
        }

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (OfficialBrandPolicy.ModelPreset preset : OfficialBrandPolicy.PRESETS) {
            TextView chip = text(preset.modelName, 12, COLOR_ACCENT, Typeface.BOLD);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(rounded(COLOR_CARD_SOFT, 999));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                draftBrand = preset.brand;
                draftModelHint = preset.modelName;
                draftAlias = preset.modelName;
                aliasInput.setText(preset.modelName);
                updatePills.run();
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = dp(8);
            chipRow.addView(chip, cLp);
        }
        chipScroll.addView(chipRow);
        formCard.addView(chipScroll, lpTop(8));

        formCard.addView(text("3. 车辆名称 / 别名（可选）", 14, COLOR_TEXT, Typeface.BOLD), lpTop(14));
        formCard.addView(aliasInput, lpTop(4));

        EditText vinInput = new EditText(this);
        vinInput.setHint("车架号后 2~3 位（星愿等无尾号车型留空即可）");
        vinInput.setSingleLine(true);
        vinInput.setTextColor(COLOR_TEXT);
        vinInput.setHintTextColor(COLOR_MUTED);
        vinInput.setText(draftVin);
        formCard.addView(text("4. VIN 尾号（可选，可跳过）", 14, COLOR_TEXT, Typeface.BOLD), lpTop(12));
        formCard.addView(vinInput, lpTop(4));

        content.addView(formCard, lpTop(14));

        Button nextBtn = primaryButton("保存车型并继续", () -> {
            draftAlias = aliasInput.getText() == null ? "" : aliasInput.getText().toString().trim();
            String rawVin = vinInput.getText() == null ? "" : vinInput.getText().toString().trim();
            draftVin = rawVin.replaceAll("[^0-9A-Za-z]", "").toUpperCase(Locale.ROOT);
            if (draftVin.length() > 3) draftVin = draftVin.substring(draftVin.length() - 3);
            VehicleIdentityStore store = new VehicleIdentityStore(this);
            VehicleIdentity nextId = existing != null ? existing.identity : null;
            String nextSource = existing != null ? existing.learningSource : VehicleLearningState.UNKNOWN;
            if (draftVin.length() >= 2) {
                String tail3 = draftVin.length() == 3 ? draftVin : "";
                String tail2 = draftVin.substring(draftVin.length() - 2);
                String name = !tail3.isEmpty() ? ("GeelyVehicle" + tail3) : "";
                nextId = new VehicleIdentity("", name, tail2, tail3, "", -1, System.currentTimeMillis());
                nextSource = VehicleLearningState.MANUAL;
            } else if (existing == null) {
                nextId = null;
            }
            String id = existing != null ? existing.id : store.nextProfileId();
            VehicleProfile saved = new VehicleProfile(id, draftAlias, draftBrand,
                    draftModelHint, nextId, nextSource, existing == null || existing.enabled);
            store.upsertProfile(saved, false, true);
            forceEditVehicle = false;
            if (service != null) {
                service.startLearningProfile(id);
            }
            lastSignature = "";
            refreshUi();
        });
        content.addView(nextBtn, lpTop(18));
    }

    private void renderStep2Permissions(PermissionAudit.Result audit) {
        content.addView(badge("第 2 步 · 必要权限全检", COLOR_ACCENT, COLOR_ACCENT_SOFT));
        content.addView(text("还差 " + audit.pendingRequired() + " 项必要条件",
                24, COLOR_TEXT, Typeface.BOLD), lpTop(14));
        content.addView(text("以下 6 项必要条件就绪后，才能自动发现车辆广播并读取官方钥匙通知。",
                14, COLOR_MUTED, Typeface.NORMAL), lpTop(8));

        LinearLayout listCard = card();
        for (PermissionAudit.Row row : audit.rows) {
            if (!row.item.isRequired()) continue;
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(7), 0, dp(7));
            int dotColor = row.isReady() ? COLOR_GREEN
                    : (row.isWaiting() ? COLOR_AMBER : COLOR_RED);
            TextView icon = text(row.isReady() ? "✓" : "•", 15, dotColor, Typeface.BOLD);
            r.addView(icon, new LinearLayout.LayoutParams(dp(22), LinearLayout.LayoutParams.WRAP_CONTENT));
            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.addView(text(row.item.title, 14, COLOR_TEXT, Typeface.BOLD));
            mid.addView(text(row.item.description, 12, COLOR_MUTED, Typeface.NORMAL));
            r.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView st = text(row.statusLabel(), 12, dotColor, Typeface.BOLD);
            r.addView(st);
            listCard.addView(r);
        }
        content.addView(listCard, lpTop(16));

        PermissionAudit.Row next = audit.nextRequired;
        if (next != null) {
            if (next.item == PermissionAudit.Item.BLUETOOTH_ON) {
                content.addView(primaryButton("开启手机蓝牙", () -> {
                    try {
                        startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                    } catch (Throwable ignored) {
                        startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                    }
                }), lpTop(16));
            } else if (next.item == PermissionAudit.Item.SERVICE) {
                content.addView(primaryButton("立即开启无感进出服务", () -> {
                    if (service != null) service.setServiceEnabled(true);
                    else new VehicleIdentityStore(this).setServiceEnabled(true);
                    startAndBindService();
                    lastSignature = "";
                    refreshUi();
                }), lpTop(16));
            } else if (next.item == PermissionAudit.Item.LISTENER && next.isWaiting()) {
                content.addView(infoCard("正在自动恢复通知桥接",
                        "通知使用权仍在；如超过 10 秒仍未就绪，请点下方打开授权全检页关闭再开一次开关。",
                        COLOR_AMBER_SOFT, COLOR_AMBER), lpTop(14));
                content.addView(primaryButton("打开授权与运行全检", () ->
                        startActivity(new Intent(this, PermissionGuideActivity.class))), lpTop(12));
            } else {
                content.addView(primaryButton("去处理：" + next.item.title, () ->
                        startActivity(new Intent(this, PermissionGuideActivity.class))), lpTop(16));
            }
        }
        content.addView(secondaryButton("重选车型 / 品牌", () -> {
            forceEditVehicle = true;
            lastSignature = "";
            refreshUi();
        }), lpTop(10));
    }

    private void renderStep3ConnectLearn(FirstConnectFlow.State state, VehicleProfile focus,
                                         PassiveKeyService.Status status) {
        OfficialBrandPolicy.Brand brand = focus != null ? focus.brand : OfficialBrandPolicy.Brand.AUTO;
        VehicleGarage garage = new VehicleIdentityStore(this).loadGarage();
        String targetPkg = OfficialTarget.resolvePackage(this, garage.brandMode, brand);
        String officialName = OfficialTarget.displayName(this, garage.brandMode, brand);
        String carName = focus != null ? focus.displayTitle() : "爱车";

        content.addView(badge("第 3 步 · 首次连车学身份", COLOR_ACCENT, COLOR_ACCENT_SOFT));
        content.addView(text("走近「" + carName + "」连接一次", 24, COLOR_TEXT, Typeface.BOLD), lpTop(14));
        content.addView(text("保持本应用在后台运行，靠近车辆并用 " + officialName
                        + " 连接一次蓝牙钥匙，系统会自动记住你的车辆身份。",
                14, COLOR_MUTED, Typeface.NORMAL), lpTop(8));

        LinearLayout progressCard = card();
        progressCard.addView(checkpointRow(
                "1. 发现车辆蓝牙广播",
                state.step3SignalSeen
                        ? (status != null && status.rssi > -127
                        ? String.format(Locale.ROOT, "已看到信号 (%d dBm)", status.rssi)
                        : "已发现车辆信号")
                        : "未检测到信号 · 请带手机走近车辆",
                state.step3SignalSeen));
        progressCard.addView(checkpointRow(
                "2. " + officialName + " 已连上车机",
                state.step3OfficialConnected
                        ? "已捕获官方钥匙在线通知"
                        : "等待官方钥匙建立连接",
                state.step3OfficialConnected));
        progressCard.addView(checkpointRow(
                "3. 绑定本车蓝牙身份",
                state.step3AddressLearned ? "已完成身份绑定" : "等待官方连接完成自动学习",
                state.step3AddressLearned));
        content.addView(progressCard, lpTop(16));

        switch (state.blocker) {
            case NO_OFFICIAL_APP:
                content.addView(infoCard("未检测到官方客户端",
                        "请先在本机（若为鸿蒙请在同容器内）安装 " + officialName + " 并登录绑车。",
                        COLOR_RED_SOFT, COLOR_RED), lpTop(14));
                break;
            case OFFICIAL_NO_NOTIFICATION:
                content.addView(infoCard("蓝牙已连到车，但缺少官方常驻通知",
                        "系统检测到手机蓝牙已经连上车辆，但尚未收到 " + officialName
                                + " 的钥匙常驻通知。请开启该应用的「通知权限」与「后台保活」。",
                        COLOR_AMBER_SOFT, COLOR_AMBER), lpTop(14));
                content.addView(primaryButton("打开 " + officialName + " 应用详情",
                        () -> openAppDetails(targetPkg)), lpTop(12));
                break;
            case CONNECTED_UNIDENTIFIED:
                content.addView(infoCard("已连接但需重连一次完成绑定",
                        "进入引导前官方钥匙已处于连接状态，系统未能读取连接瞬间的新增设备。\n"
                                + "请在 " + officialName + " 内先手动断开蓝牙钥匙再重新连接一次。",
                        COLOR_AMBER_SOFT, COLOR_AMBER), lpTop(14));
                content.addView(primaryButton("打开 " + officialName,
                        () -> launchOfficialApp(targetPkg)), lpTop(12));
                break;
            case WAITING_OFFICIAL_CONNECT:
                content.addView(infoCard("已发现车辆信号，等待官方连车",
                        "可先点下方打开 " + officialName + " 连一次车；以后无需手动打开官方 App。",
                        COLOR_ACCENT_SOFT, COLOR_ACCENT), lpTop(14));
                content.addView(primaryButton("打开 " + officialName + " 连接一次",
                        () -> launchOfficialApp(targetPkg)), lpTop(12));
                break;
            case SIGNAL_MISSING:
            default:
                content.addView(infoCard("当前不在车辆旁？没关系",
                        "现在可以先暂回主页；下次你走近车辆时只要本应用在后台，会自动完成这一步。",
                        COLOR_CARD_SOFT, COLOR_MUTED), lpTop(14));
                content.addView(primaryButton("打开 " + officialName + " 检查钥匙",
                        () -> launchOfficialApp(targetPkg)), lpTop(12));
                break;
        }

        content.addView(secondaryButton("重选车型 / 品牌", () -> {
            forceEditVehicle = true;
            lastSignature = "";
            refreshUi();
        }), lpTop(10));
        content.addView(secondaryButton("暂回主页，稍后靠近车辆再完成", this::dismissAndClose), lpTop(8));
    }

    private void renderStep4Completed(FirstConnectFlow.State state, VehicleProfile focus,
                                      PassiveKeyService.Status status) {
        String carName = focus != null ? focus.displayTitle() : "你的爱车";
        String brandName = focus != null ? OfficialBrandPolicy.shortLabel(focus.brand) : "官方客户端";
        String addr = status != null && !status.vehicleAddress.isEmpty()
                ? status.vehicleAddress
                : (focus != null && focus.identity != null ? focus.identity.address : "");

        content.addView(badge("第 4 步 · 首连完成", COLOR_GREEN, COLOR_GREEN_SOFT));
        content.addView(text("「" + carName + "」已就绪", 24, COLOR_TEXT, Typeface.BOLD), lpTop(14));
        content.addView(text("后续走近自动解锁、离开自动上锁将自动运行，无需再手动打开官方 App。",
                14, COLOR_MUTED, Typeface.NORMAL), lpTop(8));

        LinearLayout summaryCard = card();
        summaryCard.addView(text("绑定档案：" + carName + " · " + brandName,
                15, COLOR_TEXT, Typeface.BOLD));
        if (!addr.isEmpty()) {
            summaryCard.addView(text("蓝牙地址：" + addr, 13, COLOR_GREEN, Typeface.NORMAL), lpTop(6));
        }
        if (status != null && status.rssi > -127) {
            summaryCard.addView(text("当前信号：" + status.rssi + " dBm", 13, COLOR_ACCENT, Typeface.NORMAL), lpTop(4));
        }
        content.addView(summaryCard, lpTop(16));

        content.addView(infoCard("防冲突小贴士",
                "建议在官方车企 App 内关闭自带的「靠近解锁 / 离开上锁」，避免与本应用重复抢控车锁；"
                        + "本应用四项触发阈值保持项目默认（连接 ≥-95 / 解锁 ≥-75 / 上锁 ≤-85 / 2.0s）。",
                COLOR_CARD_SOFT, COLOR_MUTED), lpTop(12));

        if (state.canTestControl && status != null && status.manualControlEnabled) {
            LinearLayout testRow = new LinearLayout(this);
            testRow.setOrientation(LinearLayout.HORIZONTAL);
            Button testUnlock = secondaryButton("试发解锁", () -> {
                if (service != null) {
                    Toast.makeText(this, service.requestManualControl(PassiveKeyLogic.Action.UNLOCK),
                            Toast.LENGTH_LONG).show();
                }
            });
            Button testLock = secondaryButton("试发上锁", () -> {
                if (service != null) {
                    Toast.makeText(this, service.requestManualControl(PassiveKeyLogic.Action.LOCK),
                            Toast.LENGTH_LONG).show();
                }
            });
            LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(46), 1f);
            b1.rightMargin = dp(8);
            LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
            testRow.addView(testUnlock, b1);
            testRow.addView(testLock, b2);
            content.addView(testRow, lpTop(14));
        }

        content.addView(primaryButton("开始无感用车", () -> {
            VehicleIdentityStore store = new VehicleIdentityStore(this);
            store.setOnboardingCompleted(true);
            store.setOnboardingDismissed(false);
            finish();
        }), lpTop(18));
    }

    private LinearLayout checkpointRow(String title, String detail, boolean ok) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        TextView dot = text(ok ? "✓" : "○", 16, ok ? COLOR_GREEN : COLOR_MUTED, Typeface.BOLD);
        row.addView(dot, new LinearLayout.LayoutParams(dp(24), LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(text(title, 14, COLOR_TEXT, Typeface.BOLD));
        mid.addView(text(detail, 12, ok ? COLOR_GREEN : COLOR_MUTED, Typeface.NORMAL));
        row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void launchOfficialApp(String pkg) {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return;
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "无法打开官方 App，请确认已安装", Toast.LENGTH_SHORT).show();
    }

    private void openAppDetails(String pkg) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + pkg));
            startActivity(intent);
        } catch (Throwable ignored) {
            Toast.makeText(this, "无法打开应用详情页", Toast.LENGTH_SHORT).show();
        }
    }

    private void dismissAndClose() {
        new VehicleIdentityStore(this).setOnboardingDismissed(true);
        finish();
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        l.setBackground(rounded(COLOR_CARD, 16));
        return l;
    }

    private LinearLayout infoCard(String title, String body, int bg, int fg) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        l.setBackground(rounded(bg, 14));
        l.addView(text(title, 13, fg, Typeface.BOLD));
        l.addView(text(body, 12, COLOR_TEXT, Typeface.NORMAL), lpTop(4));
        return l;
    }

    private TextView badge(String label, int fg, int bg) {
        TextView t = text(label, 12, fg, Typeface.BOLD);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        t.setBackground(rounded(bg, 999));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        t.setLayoutParams(lp);
        return t;
    }

    private Button primaryButton(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.rgb(8, 22, 30));
        b.setBackground(rounded(COLOR_ACCENT, 14));
        b.setMinimumHeight(dp(48));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button secondaryButton(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(COLOR_TEXT);
        b.setBackground(rounded(COLOR_CARD_SOFT, 14));
        b.setMinimumHeight(dp(44));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private TextView text(String s, int sp, int color, int style) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(null, style);
        return t;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private LinearLayout.LayoutParams lpTop(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
