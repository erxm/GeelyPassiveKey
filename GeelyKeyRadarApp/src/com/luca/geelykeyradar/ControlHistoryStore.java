package com.luca.geelykeyradar;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;
import java.util.TimeZone;

/** 将首页最近解闭锁时间与诊断日志隔离保存，清空日志不会丢失这段用户可见历史。 */
final class ControlHistoryStore {
    private static final String PREFS = "control_history";
    private static final String KEY_RECENT = "recent_controls_v1";

    private final SharedPreferences prefs;

    ControlHistoryStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 只在指令真正交付给官方端后调用，不把失败、取消或未知结果冒充成解闭锁。 */
    synchronized void record(PassiveKeyLogic.Action action, boolean manual) {
        RecentControlHistory.Action historyAction;
        if (action == PassiveKeyLogic.Action.UNLOCK) {
            historyAction = RecentControlHistory.Action.UNLOCK;
        } else if (action == PassiveKeyLogic.Action.LOCK) {
            historyAction = RecentControlHistory.Action.LOCK;
        } else {
            return;
        }
        RecentControlHistory history = load();
        history.record(historyAction,
                manual ? RecentControlHistory.Trigger.MANUAL : RecentControlHistory.Trigger.AUTO,
                System.currentTimeMillis());
        prefs.edit().putString(KEY_RECENT, history.encode()).apply();
    }

    /** 读取最多三条记录；偏好损坏时安全回退为空列表。 */
    synchronized List<RecentControlHistory.Entry> snapshot() {
        return load().snapshot();
    }

    /** 首页每次都读取同一份持久化记录，服务重启后仍可看到最近三次动作。 */
    String displayText() {
        return RecentControlHistory.formatForDisplay(snapshot(), System.currentTimeMillis(),
                TimeZone.getDefault());
    }

    private RecentControlHistory load() {
        return RecentControlHistory.decode(prefs.getString(KEY_RECENT, ""));
    }
}
