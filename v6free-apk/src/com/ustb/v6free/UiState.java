package com.ustb.v6free;

import java.util.concurrent.CopyOnWriteArrayList;

/** 跨组件传递最近一次真实采集结果。 */
public final class UiState {
    public interface Listener {
        void onUiState(StatusModel state);
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS =
            new CopyOnWriteArrayList<>();

    public static volatile StatusModel last;
    public static volatile long updatedAt;
    public static volatile long lastErrorAt;
    public static volatile String lastError = "";

    private UiState() {}

    public static void publish(StatusModel state) {
        last = state;
        updatedAt = System.currentTimeMillis();
        for (Listener listener : LISTENERS) {
            try {
                listener.onUiState(state);
            } catch (Throwable t) {
                AppLog.w("ui listener failed: " + t.getMessage());
            }
        }
    }

    public static void addListener(Listener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(Listener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }
}
