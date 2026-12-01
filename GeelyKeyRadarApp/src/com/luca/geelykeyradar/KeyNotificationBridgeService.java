package com.luca.geelykeyradar;

import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 吉利银河通知栏桥接。
 *
 * 极简版只保留两件事：
 * 1. 读取官方通知栏的“已连接/未连接”状态，用于判断蓝牙钥匙是否在线；
 * 2. 直接触发通知栏里官方的“解锁/上锁”按钮，等价于用户手动点击，不依赖车机被动 PE 开关。
 *
 * 旧版注释中关于 DK1.5 指令反转、RemoteViews.apply 兼容 Android 14-16 的逆向结论仍然有效。
 */
public class KeyNotificationBridgeService extends NotificationListenerService {

    /** 区分已交付、明确未发送和结果未知，未知时不得自动重试。 */
    enum ControlResult {
        SENT,
        NOT_SENT,
        UNKNOWN
    }

    /** 当前通知按钮与历史缓存 token 的年龄快照，供发送前门控和日志使用。 */
    static final class ControlTokenStatus {
        final boolean currentAvailable;
        final boolean fallbackAvailable;
        final long currentAgeMs;
        final long fallbackAgeMs;
        final long notificationAgeMs;

        ControlTokenStatus(boolean currentAvailable, boolean fallbackAvailable,
                           long currentAgeMs, long fallbackAgeMs, long notificationAgeMs) {
            this.currentAvailable = currentAvailable;
            this.fallbackAvailable = fallbackAvailable;
            this.currentAgeMs = currentAgeMs;
            this.fallbackAgeMs = fallbackAgeMs;
            this.notificationAgeMs = notificationAgeMs;
        }

        String diagnostic() {
            return "notification_current=" + currentAvailable
                    + " notification_current_age_ms=" + currentAgeMs
                    + " notification_fallback=" + fallbackAvailable
                    + " notification_fallback_age_ms=" + fallbackAgeMs
                    + " notification_snapshot_age_ms=" + notificationAgeMs;
        }
    }

    private static final String TAG = "KeyNotifBridge";
    public static final String GEELY_PKG = OfficialBrandPolicy.PKG_GALAXY;
    public static final int GEELY_DK_NOTIFY_ID = 5;

    // 默认兜底沿用银河 1.56.1 资源号；实际按来源包名动态解析，同时支持吉利汽车与银河双官方客户端。
    public static final int ID_NOTIF_LAYOUT_LOCK_UNLOCK = 0x7f0a10c6;
    public static final int ID_NOTIF_TV_LOCK            = 0x7f0a10c7;
    public static final int ID_NOTIF_TV_STATUS_CONN     = 0x7f0a10c8;
    public static final int ID_NOTIF_TV_STATUS_DISCONN  = 0x7f0a10c9;
    public static final int ID_NOTIF_TV_STATUS_NO       = 0x7f0a10ca;
    public static final int ID_NOTIF_TV_UNLOCK          = 0x7f0a10cb;

    private static final class OfficialNotifIds {
        final int layoutLockUnlock;
        final int tvLock;
        final int tvStatusConn;
        final int tvStatusDisconn;
        final int tvStatusNo;
        final int tvUnlock;
        final int btnUnlock;
        final int btnLock;
        final int tvKeyId;

        OfficialNotifIds(int layoutLockUnlock, int tvLock, int tvStatusConn,
                         int tvStatusDisconn, int tvStatusNo, int tvUnlock,
                         int btnUnlock, int btnLock, int tvKeyId) {
            this.layoutLockUnlock = layoutLockUnlock;
            this.tvLock = tvLock;
            this.tvStatusConn = tvStatusConn;
            this.tvStatusDisconn = tvStatusDisconn;
            this.tvStatusNo = tvStatusNo;
            this.tvUnlock = tvUnlock;
            this.btnUnlock = btnUnlock;
            this.btnLock = btnLock;
            this.tvKeyId = tvKeyId;
        }
    }

    private static final Map<String, OfficialNotifIds> NOTIF_IDS_BY_PKG = new HashMap<>();
    private static final Map<String, Boolean> PACKAGE_CONNECTED_MAP = new HashMap<>();
    private static volatile OfficialBrandPolicy.Brand activeFilterBrand = OfficialBrandPolicy.Brand.AUTO;
    private static volatile String activeOfficialPackage = "";

    private static volatile KeyNotificationBridgeService instance;
    private static volatile boolean geelyBleConnected = false;
    private static volatile boolean geelyNotificationPresent = false;
    private static volatile PendingIntent cachedLockPi = null;
    private static volatile PendingIntent cachedUnlockPi = null;
    private static volatile PendingIntent cachedContentPi = null;
    private static volatile View cachedLockView = null;
    private static volatile View cachedUnlockView = null;
    private static volatile PendingIntent lastKnownLockPi = null;
    private static volatile PendingIntent lastKnownUnlockPi = null;
    private static volatile View lastKnownLockView = null;
    private static volatile View lastKnownUnlockView = null;
    private static volatile long cachedLockCapturedAtMs = 0L;
    private static volatile long cachedUnlockCapturedAtMs = 0L;
    private static volatile long lastKnownLockCapturedAtMs = 0L;
    private static volatile long lastKnownUnlockCapturedAtMs = 0L;
    private static volatile boolean gattAuthReady = false;
    private static volatile Context controlContext = null;
    private static volatile long lastUpdateTimestamp = 0L;
    private static volatile String lastObservedParkStatus = "";
    private static volatile long lastObservedParkStatusAtMs = 0L;
    private static volatile String lastObservedLockHint = "";
    private static volatile long lastObservedLockHintAtMs = 0L;
    private static volatile String lastButtonCaptureDiag = "等待解析吉利银河通知栏...";
    private static volatile Boolean textConnectionHint = null;
    private static volatile String lastControlDiagnostic = "transport=NONE result=NONE";
    private static volatile String lastControlTransport = "NONE";
    private static volatile String lastParseDiagnostic = "NO_NOTIFICATION";
    private static final long MISSING_NOTIFICATION_RESCAN_MS = 1500L;
    private static final long FAST_RESCAN_INTERVAL_MS = 50L;
    public static final long FAST_RESCAN_WINDOW_MS = 15000L;
    private static final String CONTROL_CACHE_PREFS = "control_pendingintent_cache";
    private static final String KEY_UNLOCK_PI = "unlock_pi";
    private static final String KEY_LOCK_PI = "lock_pi";
    private static long listenerDownSinceMs = 0L;
    private static long lastRebindRequestAtMs = 0L;
    private static int listenerRebindAttempts = 0;
    private static long lastMissingRescanAtMs = 0L;
    private static volatile long pendingFastRescanDurationMs = 0L;
    private static volatile String lastRecoveryDiagnostic = "listener_recovery=waiting";

    // 官方通知从未连接切换到已连接时通知主服务；待发动作统一由主服务管理，避免两套队列重复点击。
    private static volatile Runnable stateListener;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final NotificationEpoch notificationEpoch = new NotificationEpoch();
    private final DiagnosticCounters diagnosticCounters = new DiagnosticCounters();
    private long lastPostedAtMs;
    private long lastSeenAtMs;
    private long lastParsedAtMs;
    private long lastNotificationLogAtMs;
    private long fastRescanUntilMs = 0L;
    private volatile boolean listenerConnected = false;
    private final Map<String, Context> pkgContextCache = new HashMap<>();

    private final Runnable fastRescanRunnable = new Runnable() {
        /** 唤醒窗口内高频补扫当前通知，发现即停，不建立第二套按钮或发送队列。 */
        @Override
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (instance != KeyNotificationBridgeService.this || !listenerConnected
                    || now > fastRescanUntilMs || fastRescanSatisfied()) {
                stopFastRescan(fastRescanSatisfied() ? "official_control_ready" : "window_expired");
                return;
            }
            scanExistingNotifications();
            mainHandler.postDelayed(this, FAST_RESCAN_INTERVAL_MS);
        }
    };

    public static KeyNotificationBridgeService getInstance() {
        return instance;
    }

    /** 区分实例仍存活与系统通知监听已真正绑定，支持失联后的周期性重绑。 */
    public static boolean isListenerConnected() {
        KeyNotificationBridgeService service = instance;
        return service != null && service.listenerConnected;
    }

    /** 已授权但系统尚未绑定监听时，返回本次掉绑已持续的单调时间；在线时为0。 */
    static long getListenerDownDurationMs() {
        if (isListenerConnected() || listenerDownSinceMs == 0L) return 0L;
        return Math.max(0L, SystemClock.elapsedRealtime() - listenerDownSinceMs);
    }

    /** GATT观察到官方DK1.5鉴权完成时设置临时就绪，避免等待锁屏通知刷新。 */
    public static void markGattAuthReady(boolean ready) {
        boolean changed = gattAuthReady != ready;
        gattAuthReady = ready;
        if (changed) DiagnosticLog.event("Notification", ready ? "GATT_AUTH_READY" : "GATT_AUTH_CLEARED", "");
    }

    /** 返回是否已从官方GATT鉴权帧确认本次连接完成。 */
    public static boolean isGattAuthReady() {
        return gattAuthReady;
    }

    /** 主服务发起官方连接后请求高频补扫，抢占NotificationListener回调延迟。 */
    public static void requestFastRescan(Context context, long durationMs) {
        if (context == null) return;
        DiagnosticLog.initialize(context);
        KeyNotificationBridgeService service = instance;
        if (service == null || !service.listenerConnected) {
            pendingFastRescanDurationMs = Math.max(pendingFastRescanDurationMs, durationMs);
            ensureRebound(context);
            return;
        }
        service.startFastRescan(Math.max(500L, durationMs));
    }

    public static String getLastObservedParkStatus() {
        return lastObservedParkStatus;
    }

    public static long getLastObservedParkStatusAtMs() {
        return lastObservedParkStatusAtMs;
    }

    public static String getLastObservedLockHint() {
        return lastObservedLockHint;
    }

    /** 锁态文字的最后观测时间，供 Widget 状态切换门控判断是否过期。 */
    public static long getLastObservedLockHintAtMs() {
        return lastObservedLockHintAtMs;
    }

    public static String getLastButtonCaptureDiag() {
        return lastButtonCaptureDiag;
    }

    /** 主服务在SEND_RESULT中加入实际发送通道和异常类别，与同一req_id对应。 */
    public static String getLastControlDiagnostic() {
        return lastControlDiagnostic;
    }

    /** 只有历史缓存 PI/View 才允许进入旧 token 上锁复核。 */
    static boolean lastControlUsedCachedToken() {
        String transport = lastControlTransport;
        return transport.startsWith("PI_CACHED") || transport.startsWith("VIEW_CACHED");
    }

    /** 返回监听恢复状态，便于界面与导出日志区分“未授权”和“系统掉绑”。 */
    public static String getLastRecoveryDiagnostic() {
        return lastRecoveryDiagnostic;
    }

    /** 分离通知到达、解析和就绪时间，listener活着不代表官方持续更新。 */
    public static String diagnosticSnapshot(long nowMs) {
        KeyNotificationBridgeService service = instance;
        return "listener_connected=" + isListenerConnected() + " official_pkg=" + (activeOfficialPackage.isEmpty() ? "none" : activeOfficialPackage) + " notification_present=" + geelyNotificationPresent
                + " official_connected=" + geelyBleConnected
                + " posted_callback_age_ms=" + (service == null || service.lastPostedAtMs == 0L ? -1L : nowMs - service.lastPostedAtMs)
                + " notification_seen_age_ms=" + (service == null || service.lastSeenAtMs == 0L ? -1L : nowMs - service.lastSeenAtMs)
                + " notification_parse_age_ms=" + (service == null || service.lastParsedAtMs == 0L ? -1L : nowMs - service.lastParsedAtMs)
                + " notification_parse=" + lastParseDiagnostic
                + " unlock_button=" + (cachedUnlockPi != null ? "PI" : cachedUnlockView != null ? "VIEW" : "NONE")
                + " lock_button=" + (cachedLockPi != null ? "PI" : cachedLockView != null ? "VIEW" : "NONE")
                + " unlock_view=" + viewAvailability(cachedUnlockView, lastKnownUnlockView)
                + " lock_view=" + viewAvailability(cachedLockView, lastKnownLockView)
                + " unlock_pi_kind=" + pendingIntentKind(cachedUnlockPi != null ? cachedUnlockPi : lastKnownUnlockPi)
                + " lock_pi_kind=" + pendingIntentKind(cachedLockPi != null ? cachedLockPi : lastKnownLockPi)
                + " cached_unlock=" + (lastKnownUnlockPi != null ? "PI" : lastKnownUnlockView != null ? "VIEW" : "NONE")
                + " cached_lock=" + (lastKnownLockPi != null ? "PI" : lastKnownLockView != null ? "VIEW" : "NONE")
                + " current_unlock_age_ms=" + tokenAge(nowMs, cachedUnlockCapturedAtMs)
                + " current_lock_age_ms=" + tokenAge(nowMs, cachedLockCapturedAtMs)
                + " fallback_unlock_age_ms=" + tokenAge(nowMs, lastKnownUnlockCapturedAtMs)
                + " fallback_lock_age_ms=" + tokenAge(nowMs, lastKnownLockCapturedAtMs)
                + " gatt_auth_ready=" + gattAuthReady
                + " park=" + lastObservedParkStatus
                + " park_age_ms=" + (lastObservedParkStatusAtMs == 0L ? -1L : nowMs - lastObservedParkStatusAtMs)
                + " lock_hint=" + (lastObservedLockHint.isEmpty() ? "UNKNOWN" : lastObservedLockHint)
                + " lock_hint_age_ms=" + (lastObservedLockHintAtMs == 0L ? -1L : nowMs - lastObservedLockHintAtMs)
                + " " + lastRecoveryDiagnostic
                + (service == null ? " epoch=unavailable" : " " + service.notificationEpoch.diagnosticSnapshot()
                + " " + service.diagnosticCounters.snapshot(false));
    }

    public static boolean isNotificationListenerEnabled(Context context) {
        if (context == null) return false;
        String flat = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        if (flat == null || flat.isEmpty()) return false;
        ComponentName cn = new ComponentName(context, KeyNotificationBridgeService.class);
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString());
    }

    /**
     * Ensures Android's NotificationManagerService actively binds KeyNotificationBridgeService
     * (recovering from any prior force-stop or package reinstall) and immediately scans Geely's notification.
     */
    public static void ensureRebound(Context context) {
        if (context == null) return;
        DiagnosticLog.initialize(context);
        try {
            KeyNotificationBridgeService cur = instance;
            if (cur != null && cur.listenerConnected) {
                listenerDownSinceMs = 0L;
                listenerRebindAttempts = 0;
                lastRecoveryDiagnostic = "listener_recovery=connected";
                cur.scanExistingNotifications();
                return;
            }
            if (!isNotificationListenerEnabled(context)) {
                listenerDownSinceMs = 0L;
                listenerRebindAttempts = 0;
                lastRecoveryDiagnostic = "listener_recovery=access_disabled";
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (listenerDownSinceMs == 0L) {
                listenerDownSinceMs = now;
                DiagnosticLog.event("Notification", "LISTENER_DOWN", "recovery_started=true source=ensure_rebound");
            }
            requestRecoveryIfDue(context, "ensure_rebound", now);
        } catch (Throwable t) {
            DiagnosticLog.bridgeError("Notification", "LISTENER_REBIND_ERROR", t);
            Log.w(TAG, "ensureRebound warning: " + t.getMessage());
        }
    }

    /**
     * 周期性自愈：按 0/2/5/10/30/60/300 秒退避请求系统重绑。
     * 十秒后明确标记需要用户重新开关通知使用权，但保留五分钟一次的廉价重试，避免永久放弃。
     */
    public static void recoverIfNeeded(Context context) {
        if (context == null) return;
        long now = SystemClock.elapsedRealtime();
        boolean accessEnabled = isNotificationListenerEnabled(context);
        boolean connected = isListenerConnected();
        if (!accessEnabled) {
            listenerDownSinceMs = 0L;
            listenerRebindAttempts = 0;
            lastRecoveryDiagnostic = NotificationRecoveryPolicy.recoveryStatus(false, false, 0L);
            return;
        }
        if (connected) {
            listenerDownSinceMs = 0L;
            listenerRebindAttempts = 0;
            lastRecoveryDiagnostic = NotificationRecoveryPolicy.recoveryStatus(true, true, 0L);
            rescanIfMissing(now);
            return;
        }
        if (listenerDownSinceMs == 0L) {
            listenerDownSinceMs = now;
            DiagnosticLog.event("Notification", "LISTENER_DOWN", "recovery_started=true");
        }
        long downMs = Math.max(0L, now - listenerDownSinceMs);
        lastRecoveryDiagnostic = NotificationRecoveryPolicy.recoveryStatus(true, false, downMs);
        requestRecoveryIfDue(context, "down_ms=" + downMs, now);
    }

    /** 交互恢复（切回前台/亮屏/解锁/手动发送前）保留冷却间隔，避免同秒连轰系统绑定队列。 */
    public static void requestImmediateRecovery(Context context) {
        requestImmediateRecoveryInternal(context, false, "interactive_recovery");
    }

    /** 用户在引导页显式点击“立即重试绑定”时使用较短防抖冷却。 */
    public static void requestUserTriggeredRecovery(Context context) {
        requestImmediateRecoveryInternal(context, true, "manual_request");
    }

    private static void requestImmediateRecoveryInternal(Context context, boolean userTriggered, String reason) {
        if (context == null || !isNotificationListenerEnabled(context) || isListenerConnected()) return;
        long now = SystemClock.elapsedRealtime();
        if (listenerDownSinceMs == 0L) listenerDownSinceMs = now;
        long sinceLastRequest = lastRebindRequestAtMs <= 0L
                ? -1L : Math.max(0L, now - lastRebindRequestAtMs);
        if (!NotificationRecoveryPolicy.shouldRequestImmediateRebind(
                true, false, sinceLastRequest, userTriggered)) {
            return;
        }
        requestRebindNow(new ComponentName(context, KeyNotificationBridgeService.class), reason);
    }

    private static void requestRecoveryIfDue(Context context, String reason, long now) {
        long downMs = listenerDownSinceMs <= 0L ? 0L : Math.max(0L, now - listenerDownSinceMs);
        long sinceLastRequest = lastRebindRequestAtMs <= 0L
                ? -1L : Math.max(0L, now - lastRebindRequestAtMs);
        if (!NotificationRecoveryPolicy.shouldRequestRebind(true, false, downMs,
                sinceLastRequest, listenerRebindAttempts)) {
            return;
        }
        requestRebindNow(new ComponentName(context, KeyNotificationBridgeService.class), reason);
    }

    /** 所有系统重绑请求只从这里发出，统一记录尝试次数和实际时间。 */
    private static void requestRebindNow(ComponentName componentName, String reason) {
        long now = SystemClock.elapsedRealtime();
        lastRebindRequestAtMs = now;
        listenerRebindAttempts++;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                DiagnosticLog.event("Notification", "LISTENER_REBIND_REQUEST",
                        "reason=" + reason + " attempt=" + listenerRebindAttempts);
                NotificationListenerService.requestRebind(componentName);
            }
        } catch (Throwable t) {
            DiagnosticLog.bridgeError("Notification", "LISTENER_REBIND_REQUEST_ERROR", t);
        }
    }

    /** 监听已连接但尚未读到银河通知时周期重扫，覆盖系统刚绑定时的空列表竞态。 */
    private static void rescanIfMissing(long nowMs) {
        KeyNotificationBridgeService service = instance;
        if (service == null || !service.listenerConnected || geelyNotificationPresent) return;
        if ((nowMs - lastMissingRescanAtMs) < MISSING_NOTIFICATION_RESCAN_MS) return;
        lastMissingRescanAtMs = nowMs;
        service.scanExistingNotifications();
    }

    static String getActiveOfficialPackage() {
        return activeOfficialPackage;
    }

    static OfficialBrandPolicy.Brand getActiveFilterBrand() {
        return activeFilterBrand;
    }

    static void setFilterBrand(Context context, OfficialBrandPolicy.Brand brand) {
        OfficialBrandPolicy.Brand next = brand == null ? OfficialBrandPolicy.Brand.AUTO : brand;
        boolean changed = activeFilterBrand != next;
        activeFilterBrand = next;
        if (changed) {
            DiagnosticLog.event("Notification", "FILTER_BRAND_SET", "brand=" + next);
            if (!activeOfficialPackage.isEmpty()
                    && !OfficialBrandPolicy.shouldAcceptNotification(next, activeOfficialPackage)) {
                KeyNotificationBridgeService svc = instance;
                if (svc != null) svc.clearOfficialNotification();
            }
            refreshActiveNotifications();
        }
    }

    private static OfficialNotifIds resolveOfficialViewIdsFor(Context context, String officialPkg) {
        if (officialPkg == null || officialPkg.isEmpty()) {
            return new OfficialNotifIds(ID_NOTIF_LAYOUT_LOCK_UNLOCK, ID_NOTIF_TV_LOCK,
                    ID_NOTIF_TV_STATUS_CONN, ID_NOTIF_TV_STATUS_DISCONN,
                    ID_NOTIF_TV_STATUS_NO, ID_NOTIF_TV_UNLOCK, 0, 0, 0);
        }
        synchronized (NOTIF_IDS_BY_PKG) {
            OfficialNotifIds cached = NOTIF_IDS_BY_PKG.get(officialPkg);
            if (cached != null) return cached;
        }
        int layout = ID_NOTIF_LAYOUT_LOCK_UNLOCK;
        int lock = ID_NOTIF_TV_LOCK;
        int conn = ID_NOTIF_TV_STATUS_CONN;
        int disconn = ID_NOTIF_TV_STATUS_DISCONN;
        int no = ID_NOTIF_TV_STATUS_NO;
        int unlock = ID_NOTIF_TV_UNLOCK;
        int btnUnlock = 0;
        int btnLock = 0;
        int tvKeyId = 0;
        if (context != null) {
            try {
                Context official = context.createPackageContext(officialPkg, Context.CONTEXT_IGNORE_SECURITY);
                Resources res = official.getResources();
                int v = res.getIdentifier("notif_layout_lock_unlock", "id", officialPkg);
                if (v != 0) layout = v;
                v = res.getIdentifier("notif_tv_lock", "id", officialPkg);
                if (v != 0) lock = v;
                v = res.getIdentifier("notif_tv_status_conn", "id", officialPkg);
                if (v != 0) conn = v;
                v = res.getIdentifier("notif_tv_status_disconn", "id", officialPkg);
                if (v != 0) disconn = v;
                v = res.getIdentifier("notif_tv_status_no", "id", officialPkg);
                if (v != 0) no = v;
                v = res.getIdentifier("notif_tv_unlock", "id", officialPkg);
                if (v != 0) unlock = v;
                btnUnlock = res.getIdentifier("btn_unlock", "id", officialPkg);
                btnLock = res.getIdentifier("btn_lock", "id", officialPkg);
                tvKeyId = res.getIdentifier("tv_keyid", "id", officialPkg);
                DiagnosticLog.event("Notification", "OFFICIAL_IDS",
                        "pkg=" + officialPkg + " unlock=" + unlock + " lock=" + lock
                                + " conn=" + conn + " disconn=" + disconn + " layout=" + layout
                                + " btn_unlock=" + btnUnlock + " btn_lock=" + btnLock);
            } catch (Throwable t) {
                DiagnosticLog.event("Notification", "OFFICIAL_IDS_FAILED",
                        "pkg=" + officialPkg + " err=" + t.getClass().getSimpleName());
            }
        }
        OfficialNotifIds resolved = new OfficialNotifIds(layout, lock, conn, disconn, no, unlock,
                btnUnlock, btnLock, tvKeyId);
        synchronized (NOTIF_IDS_BY_PKG) {
            NOTIF_IDS_BY_PKG.put(officialPkg, resolved);
        }
        return resolved;
    }

    static boolean isOfficialKeyNotification(StatusBarNotification sbn) {
        if (sbn == null) return false;
        String pkg = sbn.getPackageName();
        if (!OfficialBrandPolicy.shouldAcceptNotification(activeFilterBrand, pkg)) return false;
        if (sbn.getId() == GEELY_DK_NOTIFY_ID) return true;
        Notification n = sbn.getNotification();
        return n != null
                && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0
                && (n.contentView != null || n.bigContentView != null);
    }

    public static boolean isGeelyBleConnected() {
        return geelyBleConnected;
    }

    public static boolean isGeelyNotificationPresent() {
        return geelyNotificationPresent;
    }

    public static boolean hasControlPendingIntents() {
        return (cachedUnlockPi != null || cachedUnlockView != null)
                && (cachedLockPi != null || cachedLockView != null);
    }

    /** 只要求当前动作对应的按钮可用，另一个按钮不可用不阻塞本次请求。 */
    static boolean hasControlIntent(PassiveKeyLogic.Action action) {
        if (!gattAuthReady && (!geelyBleConnected || !geelyNotificationPresent)) return false;
        if (action == PassiveKeyLogic.Action.UNLOCK) {
            return cachedUnlockPi != null || cachedUnlockView != null
                    || lastKnownUnlockPi != null || lastKnownUnlockView != null;
        }
        if (action == PassiveKeyLogic.Action.LOCK) {
            return cachedLockPi != null || cachedLockView != null
                    || lastKnownLockPi != null || lastKnownLockView != null;
        }
        return false;
    }

    /** 当前可见通知是否仍提供该动作按钮；历史缓存不能冒充当前按钮。 */
    static boolean hasCurrentControlIntent(PassiveKeyLogic.Action action) {
        if (action == PassiveKeyLogic.Action.UNLOCK) {
            return cachedUnlockCapturedAtMs > 0L
                    && (cachedUnlockPi != null || cachedUnlockView != null);
        }
        if (action == PassiveKeyLogic.Action.LOCK) {
            return cachedLockCapturedAtMs > 0L
                    && (cachedLockPi != null || cachedLockView != null);
        }
        return false;
    }

    /** 返回当前按钮和历史备用 token 的年龄，不修改任何车控状态。 */
    static ControlTokenStatus controlTokenStatus(PassiveKeyLogic.Action action,
                                                  long nowMonoMs, long nowWallMs) {
        boolean current = hasCurrentControlIntent(action);
        boolean fallback = action == PassiveKeyLogic.Action.UNLOCK
                ? lastKnownUnlockPi != null || lastKnownUnlockView != null
                : lastKnownLockPi != null || lastKnownLockView != null;
        long currentAt = action == PassiveKeyLogic.Action.UNLOCK
                ? cachedUnlockCapturedAtMs : cachedLockCapturedAtMs;
        long fallbackAt = action == PassiveKeyLogic.Action.UNLOCK
                ? lastKnownUnlockCapturedAtMs : lastKnownLockCapturedAtMs;
        long notificationPost = instance == null ? -1L : instance.notificationEpoch.getLatestPostTime();
        long notificationAge = notificationPost <= 0L || nowWallMs <= 0L
                ? -1L : Math.max(0L, nowWallMs - notificationPost);
        return new ControlTokenStatus(current, fallback,
                tokenAge(nowMonoMs, currentAt), tokenAge(nowMonoMs, fallbackAt), notificationAge);
    }

    /** 发送前同步重读当前活动通知，尽可能取得当前按钮而不是长期复用历史 token。 */
    static boolean refreshActiveNotifications() {
        KeyNotificationBridgeService svc = instance;
        if (svc == null || !svc.listenerConnected) return false;
        svc.scanExistingNotifications();
        return true;
    }

    /** 无NotificationListener实例时保留应用上下文用于禁控检查，不用于伪造按钮。 */
    public static void setControlContext(Context context) {
        if (context != null) {
            controlContext = context.getApplicationContext();
            if (lastKnownUnlockPi == null) {
                lastKnownUnlockPi = restorePendingIntent(KEY_UNLOCK_PI);
                lastKnownUnlockCapturedAtMs = 0L;
            }
            if (lastKnownLockPi == null) {
                lastKnownLockPi = restorePendingIntent(KEY_LOCK_PI);
                lastKnownLockCapturedAtMs = 0L;
            }
        }
    }

    public static long getLastUpdateTimestamp() {
        return lastUpdateTimestamp;
    }

    /** 注册官方状态就绪回调；回调只负责唤醒主服务的唯一待发队列。 */
    public static void setStateListener(Runnable listener) {
        stateListener = listener;
        KeyNotificationBridgeService service = instance;
        if (service != null) service.notifyStateListener();
    }

    /** 服务销毁时解除自己的回调，不影响随后创建的新服务。 */
    public static void clearStateListener(Runnable listener) {
        if (stateListener != listener) return;
        stateListener = null;
        KeyNotificationBridgeService service = instance;
        if (service != null) service.mainHandler.removeCallbacks(listener);
    }

    /** 将状态通知合并到主线程，避免通知解析过程中递归发送。 */
    private void notifyStateListener() {
        Runnable listener = stateListener;
        if (listener == null) return;
        mainHandler.removeCallbacks(listener);
        mainHandler.post(listener);
    }

    /**
     * 检查总开关、插线与行驶保护；手动测试只跳过对应自动动作分开关。
     */
    private static boolean isControlBlocked(boolean unlock, boolean manual) {
        KeyNotificationBridgeService svc = instance;
        Context context = svc != null ? svc : controlContext;
        if (context == null || Looper.myLooper() != Looper.getMainLooper()) return true;
        boolean notificationReady = svc != null && svc.listenerConnected
                && geelyBleConnected && geelyNotificationPresent;
        if (!notificationReady && !gattAuthReady) return true;
        try {
            VehicleIdentityStore store = new VehicleIdentityStore(context);
            if (!store.isServiceEnabled()
                    || (!manual && (unlock ? !store.isAutoUnlockEnabled() : !store.isAutoLockEnabled()))) {
                return true;
            }
            if ("行驶中".equals(lastObservedParkStatus)
                    && SystemClock.elapsedRealtime() - lastObservedParkStatusAtMs < 90000L) return true;
            if (!store.isBlockWhenChargingEnabled()) {
                return false;
            }
            Intent sticky = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky == null) return true;
            int plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            return (plugged & (BatteryManager.BATTERY_PLUGGED_AC | BatteryManager.BATTERY_PLUGGED_USB)) != 0;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * 点击银河通知的“解锁”按钮（id=5, notif_tv_unlock=0x7f0a10cb）。
     * 旧版在这里挂起并在连接后自动发送；现在只返回本次发送结果，等待与取消由主服务统一处理。
     */
    public static ControlResult triggerUnlockViaNotification() {
        if (isControlBlocked(true, false)) return controlResult(ControlResult.NOT_SENT, "NONE", "BLOCKED", null);
        return triggerNotificationButton(true, "解锁");
    }

    /**
     * 点击银河通知的“上锁”按钮（id=5, notif_tv_lock=0x7f0a10c7），不创建第二套待发队列。
     */
    public static ControlResult triggerLockViaNotification() {
        if (isControlBlocked(false, false)) return controlResult(ControlResult.NOT_SENT, "NONE", "BLOCKED", null);
        return triggerNotificationButton(false, "上锁");
    }

    /** 手动测试复用同一个通知按钮发送通道，保留禁控检查且不创建延迟或重发任务。 */
    static ControlResult triggerManualControlViaNotification(PassiveKeyLogic.Action action) {
        if (action != PassiveKeyLogic.Action.UNLOCK && action != PassiveKeyLogic.Action.LOCK) {
            return controlResult(ControlResult.NOT_SENT, "NONE", "INVALID_MANUAL_ACTION", null);
        }
        boolean unlock = action == PassiveKeyLogic.Action.UNLOCK;
        if (isControlBlocked(unlock, true)) {
            return controlResult(ControlResult.NOT_SENT, "NONE", "MANUAL_BLOCKED", null);
        }
        return triggerNotificationButton(unlock, unlock ? "手动解锁" : "手动上锁");
    }

    /**
     * 官方 1.59/Android 16 上优先点击当前 RemoteViews 按钮。
     * PendingIntent 仍可解析，但直接 send 可能只返回投递成功而官方不执行；View 点击保留官方原有响应链。
     */
    private static ControlResult triggerNotificationButton(boolean unlock, String actionLabel) {
        boolean currentReady = (unlock ? cachedUnlockCapturedAtMs : cachedLockCapturedAtMs) > 0L;
        View currentView = currentReady ? (unlock ? cachedUnlockView : cachedLockView) : null;
        PendingIntent currentPi = currentReady ? (unlock ? cachedUnlockPi : cachedLockPi) : null;
        View cachedView = unlock ? lastKnownUnlockView : lastKnownLockView;
        PendingIntent cachedPi = unlock ? lastKnownUnlockPi : lastKnownLockPi;
        NotificationTransportPolicy.Transport transport = NotificationTransportPolicy.select(
                currentView != null, currentPi != null, cachedPi != null, cachedView != null);
        ControlResult result = fireNotificationTransport(transport, currentView, currentPi,
                cachedView, cachedPi, actionLabel);
        if (transport == NotificationTransportPolicy.Transport.CURRENT_VIEW
                && result == ControlResult.NOT_SENT) {
            NotificationTransportPolicy.Transport fallback =
                    NotificationTransportPolicy.pendingIntentAfterViewMiss(
                            currentPi != null, cachedPi != null);
            return fireNotificationTransport(fallback, currentView, currentPi,
                    cachedView, cachedPi, actionLabel);
        }
        return result;
    }

    /** 当前 View -> 当前 PI -> 历史 PI -> 历史 View，一次尝试只执行一个通道。 */
    private static ControlResult fireNotificationTransport(
            NotificationTransportPolicy.Transport transport,
            View currentView, PendingIntent currentPi,
            View cachedView, PendingIntent cachedPi, String actionLabel) {
        if (transport == NotificationTransportPolicy.Transport.CURRENT_VIEW) {
            return fireNotificationView(currentView, "VIEW_CURRENT", actionLabel);
        }
        if (transport == NotificationTransportPolicy.Transport.CURRENT_PENDING_INTENT) {
            return fireNotificationPendingIntent(currentPi, "PI_CURRENT", actionLabel);
        }
        if (transport == NotificationTransportPolicy.Transport.CACHED_PENDING_INTENT) {
            return fireNotificationPendingIntent(cachedPi, "PI_CACHED", actionLabel);
        }
        if (transport == NotificationTransportPolicy.Transport.CACHED_VIEW) {
            return fireNotificationView(cachedView, "VIEW_CACHED", actionLabel);
        }
        return controlResult(ControlResult.NOT_SENT, "NONE", actionLabel, null);
    }

    /** 可点击 View 是官方 RemoteViews 原响应链，失败才允许回到 PendingIntent。 */
    private static ControlResult fireNotificationView(View buttonView, String transport,
                                                      String actionLabel) {
        if (buttonView == null || Looper.myLooper() != Looper.getMainLooper()) {
            return controlResult(ControlResult.NOT_SENT, transport, actionLabel, null);
        }
        try {
            boolean clicked = buttonView.performClick();
            Log.i(TAG, "✓ 通知栏按钮 View.performClick() " + actionLabel + " -> " + clicked);
            return controlResult(clicked ? ControlResult.SENT : ControlResult.NOT_SENT,
                    transport, actionLabel, null);
        } catch (Throwable uncertain) {
            Log.w(TAG, "通知按钮执行结果未知，停止自动重试", uncertain);
            return controlResult(ControlResult.UNKNOWN, transport, actionLabel, uncertain);
        }
    }

    /** Activity 类型才附加后台启动许可；广播/服务使用普通 send，避免 OEM 静默丢弃。 */
    private static ControlResult fireNotificationPendingIntent(PendingIntent pi, String transport,
                                                               String actionLabel) {
        if (pi == null) return controlResult(ControlResult.NOT_SENT, transport, actionLabel, null);
        try {
            if (Build.VERSION.SDK_INT >= 34 && pi.isActivity()) {
                ActivityOptions opts = ActivityOptions.makeBasic();
                opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                pi.send(null, 0, null, null, null, null, opts.toBundle());
            } else {
                pi.send();
            }
            Log.i(TAG, "✓ 已通过通知栏 PendingIntent.send() 触发银河[" + actionLabel + "] "
                    + pendingIntentKind(pi));
            return controlResult(ControlResult.SENT, transport + "/" + pendingIntentKind(pi),
                    actionLabel, null);
        } catch (PendingIntent.CanceledException cancelled) {
            Log.w(TAG, "通知 PendingIntent 已失效，等待新按钮: " + actionLabel);
            return controlResult(ControlResult.NOT_SENT, transport, actionLabel, cancelled);
        } catch (Throwable uncertain) {
            Log.w(TAG, "通知发送结果未知，停止自动重试: " + actionLabel, uncertain);
            return controlResult(ControlResult.UNKNOWN, transport, actionLabel, uncertain);
        }
    }

    /** 只记录 token 类型和是否由官方创建，不读取或输出 Intent 正文。 */
    private static String pendingIntentKind(PendingIntent pi) {
        if (pi == null) return "none";
        try {
            String kind = pi.isActivity() ? "activity" : pi.isBroadcast() ? "broadcast"
                    : pi.isService() ? "service" : "unknown";
            String creator = OfficialBrandPolicy.isOfficialPackage(pi.getCreatorPackage()) ? "official" : "other";
            return kind + "-" + creator;
        } catch (Throwable ignored) {
            return "unknown";
        }
    }

    private static String viewAvailability(View current, View cached) {
        if (current != null) return "CURRENT";
        if (cached != null) return "CACHED";
        return "NONE";
    }

    /** 记录本次实际返回结果，不额外发指令、不把异常正文写入文件。 */
    private static ControlResult controlResult(ControlResult result, String transport, String action, Throwable error) {
        lastControlTransport = transport == null ? "NONE" : transport;
        lastControlDiagnostic = "transport=" + transport + " bridge_result=" + result + " bridge_action=" + action
                + (error == null ? "" : " " + DiagnosticText.errorSummary(error));
        DiagnosticLog.detail("Notification", "BUTTON_RESULT", lastControlDiagnostic);
        return result;
    }

    private static volatile boolean piDiskCacheBlocked = false;

    /** 将官方PendingIntent token序列化到应用私有缓存，供进程重启后仍能复用。 */
    private static void persistPendingIntent(String key, PendingIntent pendingIntent) {
        Context context = controlContext != null ? controlContext : instance;
        if (context == null || pendingIntent == null) return;
        // Android 14+ 及部分厂商系统禁止把跨应用 PendingIntent 直接 marshall 到磁盘；保留内存 token。
        if (Build.VERSION.SDK_INT >= 34 || piDiskCacheBlocked) return;
        Parcel parcel = Parcel.obtain();
        try {
            pendingIntent.writeToParcel(parcel, 0);
            String encoded = Base64.encodeToString(parcel.marshall(), Base64.NO_WRAP);
            context.getSharedPreferences(CONTROL_CACHE_PREFS, Context.MODE_PRIVATE)
                    .edit().putString(key, encoded).apply();
            DiagnosticLog.event("Notification", "PI_CACHE_WRITTEN", "key=" + key);
        } catch (Throwable error) {
            piDiskCacheBlocked = true;
            DiagnosticLog.detail("Notification", "PI_CACHE_UNSUPPORTED", DiagnosticText.errorSummary(error));
        } finally {
            parcel.recycle();
        }
    }

    /** 恢复私有PendingIntent；格式损坏或系统拒绝时删除缓存并退回实时通知。 */
    private static PendingIntent restorePendingIntent(String key) {
        Context context = controlContext;
        if (context == null) return null;
        String encoded = context.getSharedPreferences(CONTROL_CACHE_PREFS, Context.MODE_PRIVATE)
                .getString(key, "");
        if (encoded == null || encoded.isEmpty()) return null;
        Parcel parcel = Parcel.obtain();
        try {
            byte[] data = Base64.decode(encoded, Base64.NO_WRAP);
            parcel.unmarshall(data, 0, data.length);
            parcel.setDataPosition(0);
            PendingIntent pendingIntent = PendingIntent.CREATOR.createFromParcel(parcel);
            DiagnosticLog.event("Notification", "PI_CACHE_RESTORED", "key=" + key);
            return pendingIntent;
        } catch (Throwable error) {
            context.getSharedPreferences(CONTROL_CACHE_PREFS, Context.MODE_PRIVATE).edit().remove(key).apply();
            DiagnosticLog.bridgeError("Notification", "PI_CACHE_RESTORE_ERROR", error);
            return null;
        } finally {
            parcel.recycle();
        }
    }

    public static boolean triggerContentIntentWakeup() {
        PendingIntent pi = cachedContentPi;
        if (pi != null) {
            try {
                pi.send();
                return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** 新实例先清除上个监听实例的按钮，待系统正式绑定后重新捕获。 */
    @Override
    public void onCreate() {
        super.onCreate();
        DiagnosticLog.initialize(this);
        instance = this;
        clearOfficialNotification();
        Log.i(TAG, "KeyNotificationBridgeService onCreate");
        DiagnosticLog.event("Notification", "LISTENER_CREATE", "");
    }

    /** 通知监听实例销毁后不保留上次连接的可点击按钮。 */
    @Override
    public void onDestroy() {
        DiagnosticLog.event("Notification", "LISTENER_DESTROY", "current_instance=" + (instance == this));
        stopFastRescan("listener_destroy");
        notificationEpoch.invalidate();
        listenerConnected = false;
        if (instance == this) {
            clearOfficialNotification();
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return super.onBind(intent);
    }

    /** 只允许当前监听实例接受通知，重绑不复用旧实例排队的解析。 */
    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        if (instance != this) return;
        listenerConnected = true;
        listenerDownSinceMs = 0L;
        listenerRebindAttempts = 0;
        lastRebindRequestAtMs = 0L;
        lastRecoveryDiagnostic = "listener_recovery=connected";
        DiagnosticLog.event("Notification", "LISTENER_CONNECTED", diagnosticSnapshot(SystemClock.elapsedRealtime()));
        notificationEpoch.invalidate();
        Log.i(TAG, "KeyNotificationBridgeService onListenerConnected -> scanning active notifications");
        ensureRadarServiceRunning();
        scanExistingNotifications();
        mainHandler.postDelayed(this::scanExistingNotifications, 800L);
        if (pendingFastRescanDurationMs > 0L) {
            long duration = pendingFastRescanDurationMs;
            pendingFastRescanDurationMs = 0L;
            startFastRescan(duration);
        }
        if (fastRescanUntilMs > SystemClock.elapsedRealtime()) {
            startFastRescan(fastRescanUntilMs - SystemClock.elapsedRealtime());
        }
    }

    /** 监听失联时立即清理就绪状态，并请求系统重新绑定。 */
    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        if (instance != this) return;
        listenerConnected = false;
        listenerDownSinceMs = SystemClock.elapsedRealtime();
        lastRecoveryDiagnostic = "listener_recovery=disconnected";
        DiagnosticLog.event("Notification", "LISTENER_DISCONNECTED", diagnosticSnapshot(SystemClock.elapsedRealtime()));
        notificationEpoch.invalidate();
        Log.w(TAG, "KeyNotificationBridgeService onListenerDisconnected -> requesting rebind");
        clearOfficialNotification();
        requestRebindNow(new ComponentName(this, KeyNotificationBridgeService.class),
                "listener_disconnected");
    }

    /** 只解析官方钥匙通知，普通业务通知不触发车控或重新拉起主服务。 */
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (instance != this || !listenerConnected) return;
        if (isOfficialKeyNotification(sbn)) {
            diagnosticCounters.increment("notification_posted");
            lastPostedAtMs = SystemClock.elapsedRealtime();
            lastSeenAtMs = lastPostedAtMs;
            ensureRadarServiceRunning();
            parseGeelyNotification(sbn);
        }
    }

    private void ensureRadarServiceRunning() {
        if (!new VehicleIdentityStore(this).isServiceEnabled()) {
            return;
        }
        if (!PassiveKeyService.isRunning()) {
            try {
                Intent svc = new Intent(this, PassiveKeyService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc);
                } else {
                    startService(svc);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 只有官方已连接且当前按钮已捕获才停止；单纯出现“未连接”通知不能结束补扫。 */
    private boolean fastRescanSatisfied() {
        return geelyNotificationPresent && geelyBleConnected
                && (cachedUnlockPi != null || cachedLockPi != null
                || cachedUnlockView != null || cachedLockView != null);
    }

    /** 启动或续期高频补扫窗口；同一时间只保留一个Runnable。 */
    private void startFastRescan(long durationMs) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> startFastRescan(durationMs));
            return;
        }
        long until = SystemClock.elapsedRealtime() + Math.max(500L, durationMs);
        boolean extending = fastRescanUntilMs > 0L;
        fastRescanUntilMs = Math.max(fastRescanUntilMs, until);
        mainHandler.removeCallbacks(fastRescanRunnable);
        mainHandler.post(fastRescanRunnable);
        DiagnosticLog.event("Notification", extending ? "FAST_RESCAN_EXTEND" : "FAST_RESCAN_START",
                "duration_ms=" + durationMs + " interval_ms=" + FAST_RESCAN_INTERVAL_MS);
    }

    /** 结束补扫窗口，不影响正式通知监听、按钮状态或主服务等待。 */
    private void stopFastRescan(String reason) {
        if (fastRescanUntilMs == 0L) return;
        fastRescanUntilMs = 0L;
        mainHandler.removeCallbacks(fastRescanRunnable);
        DiagnosticLog.event("Notification", "FAST_RESCAN_STOP", "reason=" + reason);
    }

    /** 聚合通知移除不代表钥匙断连，只处理真正的钥匙通知。 */
    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (instance != this || !listenerConnected) return;
        if (isOfficialKeyNotification(sbn)) {
            String removedPkg = sbn.getPackageName();
            synchronized (PACKAGE_CONNECTED_MAP) {
                PACKAGE_CONNECTED_MAP.remove(removedPkg);
            }
            if (geelyBleConnected && !activeOfficialPackage.isEmpty()
                    && !activeOfficialPackage.equals(removedPkg)) {
                return;
            }
            diagnosticCounters.increment("notification_removed");
            long token = notificationEpoch.remove(sbn.getKey(), sbn.getPostTime());
            if (token < 0L) {
                diagnosticCounters.increment("notification_old_remove_ignored");
                return;
            }
            DiagnosticLog.event("Notification", "REMOVED", "post_ms=" + sbn.getPostTime()
                    + " " + notificationEpoch.diagnosticSnapshot());
            Runnable clear = () -> {
                if (instance != this || !notificationEpoch.isCurrent(token)) return;
                clearOfficialNotification();
                scanExistingNotifications();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) clear.run();
            else mainHandler.post(clear);
        }
    }

    /** 重新绑定后读取当前钥匙通知，通知不存在时清空旧状态。 */
    public void scanExistingNotifications() {
        if (instance != this || !listenerConnected) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(this::scanExistingNotifications);
            return;
        }
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return;
            List<StatusBarNotification> matched = new ArrayList<>();
            StatusBarNotification preferred = null;
            for (StatusBarNotification sbn : active) {
                if (!isOfficialKeyNotification(sbn)) continue;
                if (!activeOfficialPackage.isEmpty()
                        && activeOfficialPackage.equals(sbn.getPackageName())) {
                    preferred = sbn;
                } else {
                    matched.add(sbn);
                }
            }
            if (preferred != null) matched.add(preferred);
            boolean found = !matched.isEmpty();
            for (StatusBarNotification sbn : matched) {
                lastSeenAtMs = SystemClock.elapsedRealtime();
                parseGeelyNotification(sbn);
            }
            if (!found) {
                notificationEpoch.removeCurrent();
                clearOfficialNotification();
            }
            diagnosticCounters.increment(found ? "notification_rescan_found" : "notification_rescan_empty");
        } catch (Throwable t) {
            DiagnosticLog.bridgeError("Notification", "RESCAN_ERROR", t);
            Log.w(TAG, "scanExistingNotifications error: " + t.getMessage());
        }
    }

    /** 清除失效的官方状态，通知主服务停止等待旧按钮。 */
    private void clearOfficialNotification() {
        if (instance != this) return;
        notificationEpoch.cancelPending();
        boolean changed = geelyNotificationPresent || geelyBleConnected || hasControlPendingIntents();
        geelyNotificationPresent = false;
        geelyBleConnected = false;
        activeOfficialPackage = "";
        synchronized (PACKAGE_CONNECTED_MAP) {
            PACKAGE_CONNECTED_MAP.clear();
        }
        textConnectionHint = null;
        lastObservedLockHint = "";
        lastObservedLockHintAtMs = 0L;
        cachedUnlockPi = null;
        cachedLockPi = null;
        cachedUnlockView = null;
        cachedLockView = null;
        cachedUnlockCapturedAtMs = 0L;
        cachedLockCapturedAtMs = 0L;
        cachedContentPi = null;
        lastButtonCaptureDiag = lastKnownUnlockPi != null || lastKnownUnlockView != null
                ? "当前通知未就绪（缓存官方按钮可用）" : "官方钥匙通知未就绪";
        lastParseDiagnostic = "CLEARED";
        if (changed) DiagnosticLog.event("Notification", "STATE_CLEARED", diagnosticSnapshot(SystemClock.elapsedRealtime()));
        if (changed) notifyStateListener();
    }

    /** 标记通知版本并将整份快照串行提交，旧的后台解析不能复活已移除按钮。 */
    private void parseGeelyNotification(final StatusBarNotification sbn) {
        if (instance != this || !listenerConnected) return;
        long token = notificationEpoch.begin(sbn.getKey(), sbn.getPostTime());
        if (token < 0L) {
            diagnosticCounters.increment("notification_old_post_ignored");
            return;
        }
        Runnable parse = () -> {
            if (instance != this || !listenerConnected || !notificationEpoch.isCurrent(token)) {
                diagnosticCounters.increment("notification_old_parse_ignored");
                return;
            }
            applyGeelyNotification(sbn);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) parse.run();
        else mainHandler.post(parse);
    }

    /** 在主线程内一次性解析官方通知，发布状态前不暴露半更新的全局字段。 */
    @SuppressWarnings("deprecation")
    private void applyGeelyNotification(final StatusBarNotification sbn) {
        final Notification notif = sbn.getNotification();
        if (notif == null) return;

        // Ignore empty group summary notifications (e.g. id=0 with FLAG_GROUP_SUMMARY and no RemoteViews)
        boolean isGroupSummary = (notif.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        if (isGroupSummary && notif.contentView == null && notif.bigContentView == null) {
            return;
        }
        if (notif.contentView == null && notif.bigContentView == null) {
            return;
        }

        geelyNotificationPresent = true;
        lastParseDiagnostic = "PARSING";
        lastUpdateTimestamp = SystemClock.elapsedRealtime();
        textConnectionHint = null;
        if (notif.contentIntent != null) {
            cachedContentPi = notif.contentIntent;
        }

        // Inspect standard notification extras for vehicle state keywords ("已驻车", "行驶中", "充电中", etc.)
        if (notif.extras != null) {
            for (String key : new String[]{
                    Notification.EXTRA_TITLE,
                    Notification.EXTRA_TEXT,
                    Notification.EXTRA_SUB_TEXT,
                    Notification.EXTRA_BIG_TEXT}) {
                CharSequence cs = notif.extras.getCharSequence(key);
                if (cs != null) {
                    inspectTextForVehicleStatus(cs.toString());
                }
            }
        }

        final RemoteViews rv = notif.bigContentView != null ? notif.bigContentView : notif.contentView;
        if (rv == null) {
            diagnosticCounters.increment("notification_no_remoteviews");
            DiagnosticLog.event("Notification", "NO_REMOTEVIEWS", "post_ms=" + sbn.getPostTime());
            clearOfficialNotification();
            return;
        }

        // 整份通知已在主线程串行校验，RemoteViews.apply 与按钮点击不会交叉更新。
        inflateAndExtractFromRemoteViews(rv, sbn.getPackageName());
    }

    private Context getOrCreateOfficialContext(String officialPkg) {
        String pkg = officialPkg == null || officialPkg.isEmpty()
                ? OfficialBrandPolicy.PKG_CONSUMER : officialPkg;
        synchronized (pkgContextCache) {
            Context cached = pkgContextCache.get(pkg);
            if (cached != null) return cached;
            try {
                Context created = createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
                pkgContextCache.put(pkg, created);
                return created;
            } catch (Throwable ignored) {
                return this;
            }
        }
    }

    /**
     * Inflates Geely Galaxy's RemoteViews (_aaa_ge_dk_notification_view = 0x7f0d0003) via public
     * RemoteViews.apply(context, parent) and extracts:
     * 1. Connection status (notif_tv_status_conn 0x7f0a10c8 / notif_layout_lock_unlock 0x7f0a10c6 vs notif_tv_status_disconn 0x7f0a10c9)
     * 2. The inflated '解锁' (0x7f0a10cb) and '上锁' (0x7f0a10c7) button Views + their attached PendingIntents
     * 仅采用本轮可见状态，状态改变时通知主服务，不在这里自动执行车控。
     */
    private void inflateAndExtractFromRemoteViews(RemoteViews rv, String officialPkg) {
        String pkg = officialPkg == null ? "" : officialPkg;
        OfficialNotifIds ids = resolveOfficialViewIdsFor(this, pkg);
        String previousDiag = lastButtonCaptureDiag;
        long parseStarted = SystemClock.elapsedRealtime();
        String parsePath = "PUBLIC";
        Boolean connVisible = null;
        PendingIntent parsedUnlockPi = null;
        PendingIntent parsedLockPi = null;
        View parsedUnlockView = null;
        View parsedLockView = null;

        // Path 1: Official public RemoteViews.apply() inflation (Works on Android 14/15/16 without hidden API restrictions!)
        try {
            Context inflateCtx = getOrCreateOfficialContext(pkg);
            FrameLayout container = new FrameLayout(inflateCtx);
            View root = null;
            try {
                root = rv.apply(inflateCtx, container);
            } catch (Throwable t1) {
                root = rv.apply(this, new FrameLayout(this));
            }

            if (root != null) {
                View connView = root.findViewById(ids.tvStatusConn);
                View lockUnlockLayout = root.findViewById(ids.layoutLockUnlock);
                View disconnView = root.findViewById(ids.tvStatusDisconn);

                if (isVisibleInTree(connView)) {
                    connVisible = true;
                } else if (isVisibleInTree(lockUnlockLayout)) {
                    connVisible = true;
                } else if (isVisibleInTree(disconnView)) {
                    connVisible = false;
                }

                View unlockView = root.findViewById(ids.tvUnlock);
                if (unlockView == null && ids.btnUnlock != 0) unlockView = root.findViewById(ids.btnUnlock);
                View lockView = root.findViewById(ids.tvLock);
                if (lockView == null && ids.btnLock != 0) lockView = root.findViewById(ids.btnLock);

                View[] discoveredByText = new View[2]; // [0]=unlock, [1]=lock
                Boolean[] connByText = new Boolean[1];
                traverseInflatedTree(root, discoveredByText, connByText);

                if (unlockView == null) unlockView = discoveredByText[0];
                if (lockView == null) lockView = discoveredByText[1];
                if (connVisible == null && connByText[0] != null) {
                    connVisible = connByText[0];
                }

                if (unlockView != null) {
                    PendingIntent pi = extractPendingIntentFromInflatedView(unlockView);
                    if (pi != null) parsedUnlockPi = pi;
                    if (unlockView.hasOnClickListeners() || pi != null) parsedUnlockView = unlockView;
                }

                if (lockView != null) {
                    PendingIntent pi = extractPendingIntentFromInflatedView(lockView);
                    if (pi != null) parsedLockPi = pi;
                    if (lockView.hasOnClickListeners() || pi != null) parsedLockView = lockView;
                }
            }
        } catch (Throwable t) {
            parsePath = "PUBLIC_FAILED_" + t.getClass().getSimpleName();
            diagnosticCounters.increment("notification_public_parse_error");
            DiagnosticLog.bridgeError("Notification", "REMOTEVIEWS_PARSE_ERROR", t);
            Log.w(TAG, "RemoteViews.apply inflation warning: " + t.getMessage());
        }

        // Path 2: Also attempt mActions reflection as supplementary fallback for older Android versions
        try {
            Field actionsField = RemoteViews.class.getDeclaredField("mActions");
            actionsField.setAccessible(true);
            ArrayList<?> actions = (ArrayList<?>) actionsField.get(rv);
            if (actions != null) {
                for (Object action : actions) {
                    if (action == null) continue;
                    String className = action.getClass().getName();
                    int viewId = extractViewId(action);

                    if (viewId == ids.tvStatusConn || viewId == ids.layoutLockUnlock) {
                        Integer vis = extractVisibilityValue(action);
                        if (vis != null && connVisible == null) {
                            connVisible = (vis == View.VISIBLE);
                        }
                    } else if (viewId == ids.tvStatusDisconn) {
                        Integer vis = extractVisibilityValue(action);
                        if (vis != null && vis == View.VISIBLE && connVisible == null) {
                            connVisible = false;
                        }
                    }

                    boolean isLockId = viewId == ids.tvLock || (ids.btnLock != 0 && viewId == ids.btnLock);
                    boolean isUnlockId = viewId == ids.tvUnlock || (ids.btnUnlock != 0 && viewId == ids.btnUnlock);
                    if (isLockId || isUnlockId
                            || className.contains("SetOnClickResponse") || className.contains("SetOnClickPendingIntent")) {
                        PendingIntent pi = extractPendingIntentFromAction(action);
                        if (pi != null) {
                            if (isLockId && parsedLockPi == null) parsedLockPi = pi;
                            else if (isUnlockId && parsedUnlockPi == null) parsedUnlockPi = pi;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            diagnosticCounters.increment("notification_reflection_unavailable");
        }

        if (connVisible == null && textConnectionHint != null) {
            connVisible = textConnectionHint;
        }
        // 旧代 DigtalKeyService（吉利几何）仅在已连接态使用 layout_notification_bar 展示 btn_unlock/btn_lock，
        // 标题栏 tv_keyid 为静态 "[ Digtal Key ]" 时，以实际按钮就绪作为已连接态依据。
        if (connVisible == null && OfficialBrandPolicy.PKG_GEOMETRY.equals(pkg)
                && (parsedUnlockPi != null || parsedLockPi != null
                || (parsedUnlockView != null && parsedLockView != null))) {
            connVisible = Boolean.TRUE;
        }
        boolean thisConnected = Boolean.TRUE.equals(connVisible);
        synchronized (PACKAGE_CONNECTED_MAP) {
            PACKAGE_CONNECTED_MAP.put(pkg, thisConnected);
        }
        if (geelyBleConnected && !thisConnected && !activeOfficialPackage.isEmpty()
                && !activeOfficialPackage.equals(pkg)) {
            // 双官方客户端并存时，另一家后台常驻的“未连接”通知不得覆盖当前已连接车主的通知状态。
            return;
        }

        if (thisConnected || activeOfficialPackage.isEmpty() || activeOfficialPackage.equals(pkg)) {
            activeOfficialPackage = pkg;
        }

        boolean foundUnlockBtn = parsedUnlockPi != null || parsedUnlockView != null;
        boolean foundLockBtn = parsedLockPi != null || parsedLockView != null;
        if (parsedUnlockPi != null) {
            cachedUnlockPi = parsedUnlockPi;
            lastKnownUnlockPi = parsedUnlockPi;
            persistPendingIntent(KEY_UNLOCK_PI, parsedUnlockPi);
        }
        if (parsedUnlockView != null) {
            cachedUnlockView = parsedUnlockView;
            lastKnownUnlockView = parsedUnlockView;
        }
        if (parsedLockPi != null) {
            cachedLockPi = parsedLockPi;
            lastKnownLockPi = parsedLockPi;
            persistPendingIntent(KEY_LOCK_PI, parsedLockPi);
        }
        if (parsedLockView != null) {
            cachedLockView = parsedLockView;
            lastKnownLockView = parsedLockView;
        }

        if (foundUnlockBtn) {
            cachedUnlockCapturedAtMs = parseStarted;
            lastKnownUnlockCapturedAtMs = parseStarted;
        } else {
            cachedUnlockCapturedAtMs = 0L;
        }
        if (foundLockBtn) {
            cachedLockCapturedAtMs = parseStarted;
            lastKnownLockCapturedAtMs = parseStarted;
        } else {
            cachedLockCapturedAtMs = 0L;
        }

        boolean prevConnected = geelyBleConnected;
        geelyBleConnected = thisConnected;
        // 未连接时银河通知里的按钮不可点；清掉上一轮连接留下的 PendingIntent，
        // 让 triggerUnlock/triggerLock 走“先排队、连接后立刻点击”的路径，
        // 避免把解锁指令提前发给尚未完成 V2 鉴权的车机。
        if (!geelyBleConnected) {
            cachedUnlockPi = null;
            cachedLockPi = null;
            cachedUnlockView = null;
            cachedLockView = null;
            cachedUnlockCapturedAtMs = 0L;
            cachedLockCapturedAtMs = 0L;
        } else if (foundUnlockBtn || foundLockBtn) {
            stopFastRescan("notification_control_ready");
        }

        lastButtonCaptureDiag = String.format(
                "通知栏状态=%s | 解锁按钮=%s | 上锁按钮=%s",
                geelyBleConnected ? "已连接" : "未连接",
                (cachedUnlockPi != null ? "PI已捕获" : (cachedUnlockView != null ? "View已就绪"
                        : (lastKnownUnlockPi != null || lastKnownUnlockView != null ? "缓存可用" : "待连接捕获"))),
                (cachedLockPi != null ? "PI已捕获" : (cachedLockView != null ? "View已就绪"
                        : (lastKnownLockPi != null || lastKnownLockView != null ? "缓存可用" : "待连接捕获")))
        );
        lastParsedAtMs = SystemClock.elapsedRealtime();
        lastParseDiagnostic = parsePath + "_" + (connVisible == null ? "CONNECTION_UNKNOWN" : "OK");
        diagnosticCounters.increment("notification_parsed");
        if (!lastButtonCaptureDiag.equals(previousDiag) || lastParsedAtMs - lastNotificationLogAtMs >= 30000L) {
            lastNotificationLogAtMs = lastParsedAtMs;
            DiagnosticLog.detail("Notification", "PARSED", "parse_ms=" + (lastParsedAtMs - parseStarted)
                    + " " + diagnosticSnapshot(lastParsedAtMs));
        }
        if (!lastButtonCaptureDiag.equals(previousDiag) || prevConnected != geelyBleConnected) {
            Log.i(TAG, "已解析银河通知栏: " + lastButtonCaptureDiag
                    + " (本次捕获: unlock=" + foundUnlockBtn + ", lock=" + foundLockBtn + ")");
            // 通知就绪立即唤醒唯一队列，不在通知服务中自行点击。
            notifyStateListener();
        }
    }

    /** 判断 View 及所有祖先是否可见；离屏 RemoteViews 不能使用要求挂窗的 isShown。 */
    private static boolean isVisibleInTree(View view) {
        if (view == null) return false;
        View current = view;
        while (current != null) {
            if (current.getVisibility() != View.VISIBLE) return false;
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return true;
    }

    /** 遍历可见通知文案，隐藏布局不会覆盖连接或行车状态。 */
    private void traverseInflatedTree(View view, View[] discoveredButtons, Boolean[] connByText) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView) {
            CharSequence cs = ((TextView) view).getText();
            String text = (cs != null) ? cs.toString().trim() : "";
            if (!text.isEmpty()) {
                inspectTextForVehicleStatus(text);
                NotificationTextParser.ButtonRole role = NotificationTextParser.classifyButtonText(text);
                if (role == NotificationTextParser.ButtonRole.UNLOCK) {
                    discoveredButtons[0] = view;
                } else if (role == NotificationTextParser.ButtonRole.LOCK) {
                    discoveredButtons[1] = view;
                } else if (view.getVisibility() == View.VISIBLE) {
                    Boolean parsedConn = NotificationTextParser.parseConnectionHint(text);
                    if (Boolean.TRUE.equals(parsedConn)) {
                        connByText[0] = true;
                    } else if (Boolean.FALSE.equals(parsedConn) && connByText[0] == null) {
                        connByText[0] = false;
                    }
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                traverseInflatedTree(vg.getChildAt(i), discoveredButtons, connByText);
            }
        }
    }

    /**
     * Extracts the PendingIntent stored by RemoteViews.SetOnClickResponse on an inflated View:
     * 1. Checks View.getTag(com.android.internal.R.id.pending_intent_tag)
     * 2. Inspects View's mKeyedTags SparseArray for any PendingIntent or RemoteResponse
     * 3. Inspects View's ListenerInfo.mOnClickListener fields for any PendingIntent or RemoteResponse
     */
    private PendingIntent extractPendingIntentFromInflatedView(View view) {
        if (view == null) return null;

        // 1. Check standard Android system tag "pending_intent_tag"
        try {
            int tagId = Resources.getSystem().getIdentifier("pending_intent_tag", "id", "android");
            if (tagId != 0) {
                Object tagVal = view.getTag(tagId);
                PendingIntent pi = unwrapPendingIntent(tagVal);
                if (pi != null) return pi;
            }
        } catch (Throwable ignored) {
        }

        // 2. Check View.mKeyedTags SparseArray if accessible
        try {
            Field keyedTagsField = View.class.getDeclaredField("mKeyedTags");
            keyedTagsField.setAccessible(true);
            Object sparseObj = keyedTagsField.get(view);
            if (sparseObj instanceof android.util.SparseArray) {
                android.util.SparseArray<?> sa = (android.util.SparseArray<?>) sparseObj;
                for (int i = 0; i < sa.size(); i++) {
                    PendingIntent pi = unwrapPendingIntent(sa.valueAt(i));
                    if (pi != null) return pi;
                }
            }
        } catch (Throwable ignored) {
        }

        // 3. Check View's OnClickListener inside ListenerInfo
        try {
            Method getListenerInfo = View.class.getDeclaredMethod("getListenerInfo");
            getListenerInfo.setAccessible(true);
            Object listenerInfo = getListenerInfo.invoke(view);
            if (listenerInfo != null) {
                Field onClickField = listenerInfo.getClass().getDeclaredField("mOnClickListener");
                onClickField.setAccessible(true);
                Object clickListener = onClickField.get(listenerInfo);
                if (clickListener != null) {
                    PendingIntent pi = unwrapPendingIntent(clickListener);
                    if (pi != null) return pi;
                    for (Field f : clickListener.getClass().getDeclaredFields()) {
                        try {
                            f.setAccessible(true);
                            PendingIntent innerPi = unwrapPendingIntent(f.get(clickListener));
                            if (innerPi != null) return innerPi;
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        return null;
    }

    private PendingIntent unwrapPendingIntent(Object obj) {
        if (obj == null) return null;
        if (obj instanceof PendingIntent) {
            return (PendingIntent) obj;
        }
        try {
            Class<?> cls = obj.getClass();
            while (cls != null && cls != Object.class) {
                for (Field f : cls.getDeclaredFields()) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(obj);
                        if (v instanceof PendingIntent) {
                            return (PendingIntent) v;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                cls = cls.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private int extractViewId(Object action) {
        Class<?> cls = action.getClass();
        while (cls != null && cls != Object.class) {
            for (String fieldName : new String[]{"viewId", "mViewId"}) {
                try {
                    Field f = cls.getDeclaredField(fieldName);
                    f.setAccessible(true);
                    return f.getInt(action);
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return -1;
    }

    private Integer extractVisibilityValue(Object action) {
        Class<?> cls = action.getClass();
        while (cls != null && cls != Object.class) {
            for (Field f : cls.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    String name = f.getName().toLowerCase();
                    if (name.contains("visib") && (f.getType() == int.class || f.getType() == Integer.class)) {
                        return (Integer) f.get(action);
                    }
                    if (name.equals("value") && (f.getType() == Object.class || f.getType() == Integer.class)) {
                        Object v = f.get(action);
                        if (v instanceof Integer) {
                            return (Integer) v;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private PendingIntent extractPendingIntentFromAction(Object action) {
        Class<?> cls = action.getClass();
        while (cls != null && cls != Object.class) {
            for (Field f : cls.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object val = f.get(action);
                    PendingIntent pi = unwrapPendingIntent(val);
                    if (pi != null) return pi;
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private void extractAndInspectTextFromAction(Object action) {
        Class<?> cls = action.getClass();
        while (cls != null && cls != Object.class) {
            for (Field f : cls.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object val = f.get(action);
                    if (val instanceof CharSequence) {
                        inspectTextForVehicleStatus(val.toString());
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
    }

    /** 更新当前可见车辆状态，相同的行驶文案也刷新观测时间。 */
    private void inspectTextForVehicleStatus(String text) {
        if (text == null || text.isEmpty()) return;
        String newPark = NotificationTextParser.parseParkStatus(text);
        if (newPark != null) {
            lastObservedParkStatus = newPark;
            lastObservedParkStatusAtMs = SystemClock.elapsedRealtime();
        }
        String newLockHint = NotificationTextParser.parseLockHint(text);
        if (newLockHint != null) {
            lastObservedLockHint = newLockHint;
            lastObservedLockHintAtMs = SystemClock.elapsedRealtime();
        }
        Boolean connHint = NotificationTextParser.parseConnectionHint(text);
        if (Boolean.FALSE.equals(connHint)) {
            textConnectionHint = false;
        } else if (Boolean.TRUE.equals(connHint)) {
            textConnectionHint = true;
        }
    }

    /** 未观测时间输出 -1，避免把恢复出来的未知年龄当成刚刚捕获。 */
    private static long tokenAge(long nowMs, long capturedAtMs) {
        return capturedAtMs <= 0L ? -1L : Math.max(0L, nowMs - capturedAtMs);
    }

}
