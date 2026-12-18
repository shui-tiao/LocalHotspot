package com.lohs.hotspot;

import android.content.Context;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 负责真正调用 WifiManager.startLocalOnlyHotspot，并保存热点 Reservation。
 * 一旦 Reservation 被 close 或进程结束，系统会自动销毁该热点。
 */
public final class HotspotManager {

    public static final int PHASE_IDLE = 0;
    public static final int PHASE_STARTING = 1;
    public static final int PHASE_RUNNING = 2;
    public static final int PHASE_ERROR = 3;

    public static final class State {
        public final int phase;
        public final String ssid;
        public final String password;
        public final String security;
        public final String band;
        public final String note;
        public final String title;
        public final String message;
        public final String hint;

        private State(int phase, String ssid, String password, String security,
                      String band, String note,
                      String title, String message, String hint) {
            this.phase = phase;
            this.ssid = ssid;
            this.password = password;
            this.security = security;
            this.band = band;
            this.note = note;
            this.title = title;
            this.message = message;
            this.hint = hint;
        }

        static State idle() {
            return new State(PHASE_IDLE, null, null, null, null, null, null, null, null);
        }

        static State starting() {
            return new State(PHASE_STARTING, null, null, null, null, null, null, null, null);
        }

        static State running(String ssid, String password, String security,
                             String band, String note) {
            return new State(PHASE_RUNNING, ssid, password, security, band, note, null, null, null);
        }

        static State error(String title, String message, String hint) {
            return new State(PHASE_ERROR, null, null, null, null, null, title, message, hint);
        }
    }

    public interface Listener {
        void onHotspotStateChanged(State state);
    }

    private static volatile HotspotManager sInstance;

    private final WifiManager wifiManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private WifiManager.LocalOnlyHotspotReservation reservation;
    private State state = State.idle();
    private boolean requestInFlight;
    private boolean pendingStop;
    private boolean usedCustomConfig;
    private boolean usedCustomBand;
    private boolean bandFallbackTried;
    private String customSsid;
    private String customPassphrase;
    private String pendingNote;

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private HotspotManager(Context context) {
        wifiManager = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
    }

    public static HotspotManager get(Context context) {
        if (sInstance == null) {
            synchronized (HotspotManager.class) {
                if (sInstance == null) {
                    sInstance = new HotspotManager(context);
                }
            }
        }
        return sInstance;
    }

    public State getState() {
        return state;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void updateState(State newState) {
        state = newState;
        for (Listener l : listeners) {
            try {
                l.onHotspotStateChanged(newState);
            } catch (Throwable ignored) {
            }
        }
    }

    public void start() {
        start(false, null, null);
    }

    public void start(boolean prefer5Ghz) {
        start(prefer5Ghz, null, null);
    }

    /**
     * @param prefer5Ghz 是否尽量使用 5GHz 频段
     * @param ssid        自定义网络名称，为空表示自动生成
     * @param passphrase  自定义密码，为空表示自动生成；两者任一非空即走「带配置」路径
     */
    public void start(boolean prefer5Ghz, String ssid, String passphrase) {
        bandFallbackTried = false;
        pendingNote = null;
        customSsid = ssid == null ? null : ssid.trim();
        customPassphrase = passphrase == null ? "" : passphrase;
        startInternal(prefer5Ghz);
    }

    private void startInternal(boolean prefer5Ghz) {
        if (requestInFlight || state.phase == PHASE_STARTING || state.phase == PHASE_RUNNING) {
            return;
        }
        if (wifiManager == null) {
            updateState(State.error("系统服务不可用",
                    "无法获取 WifiManager，设备可能不支持 Wi-Fi。",
                    "请确认设备具备 Wi-Fi 功能后重试。"));
            return;
        }

        requestInFlight = true;
        pendingStop = false;
        usedCustomConfig = false;
        updateState(State.starting());

        WifiManager.LocalOnlyHotspotCallback callback = new WifiManager.LocalOnlyHotspotCallback() {
            @Override
            public void onStarted(WifiManager.LocalOnlyHotspotReservation r) {
                requestInFlight = false;
                if (pendingStop) {
                    pendingStop = false;
                    closeQuietly(r);
                    updateState(State.idle());
                    return;
                }
                reservation = r;
                String[] credentials = extractCredentials(r);
                String band = extractBand(r);
                if (band == null && usedCustomConfig && usedCustomBand) {
                    band = "5GHz 已请求";
                }
                String note = pendingNote;
                pendingNote = null;
                updateState(State.running(credentials[0], credentials[1], credentials[2], band, note));
            }

            @Override
            public void onStopped() {
                requestInFlight = false;
                pendingStop = false;
                reservation = null;
                if (state.phase != PHASE_IDLE) {
                    updateState(State.idle());
                }
            }

            @Override
            public void onFailed(int reason) {
                requestInFlight = false;
                if (pendingStop) {
                    pendingStop = false;
                    updateState(State.idle());
                    return;
                }
                reservation = null;
                // 自定义 5GHz 配置被系统拒绝时，自动回退到系统默认频段重试一次
                if (usedCustomConfig && usedCustomBand && !bandFallbackTried
                        && reason == WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC) {
                    bandFallbackTried = true;
                    usedCustomConfig = false;
                    usedCustomBand = false;
                    pendingNote = "系统拒绝了 5GHz 指定配置，已改用系统默认频段开启。";
                    requestInFlight = true;
                    try {
                        dispatchStart(this, false);
                    } catch (Throwable t) {
                        requestInFlight = false;
                        updateState(errorFor(reason));
                    }
                    return;
                }
                updateState(errorFor(reason));
            }
        };

        try {
            dispatchStart(callback, prefer5Ghz);
        } catch (SecurityException e) {
            requestInFlight = false;
            updateState(State.error("缺少必要权限",
                    "系统拒绝了热点请求：" + safeMessage(e),
                    "请通过 Shizuku 完成授权，或改用“系统权限模式”手动授予“附近设备/定位”权限。"));
        } catch (Throwable t) {
            requestInFlight = false;
            updateState(State.error("无法请求热点",
                    "调用系统 LocalOnlyHotspot API 失败：" + safeMessage(t),
                    "请确认系统为 Android 8.0 及以上，并已允许应用使用 Wi-Fi 与附近设备。"));
        }
    }

    // 权限已在 MainActivity 启动服务前校验（Shizuku 授权或系统弹窗），此处统一捕获 SecurityException
    @android.annotation.SuppressLint("MissingPermission")
    private void dispatchStart(WifiManager.LocalOnlyHotspotCallback callback, boolean prefer5Ghz) {
        boolean customSsidGiven = customSsid != null && !customSsid.isEmpty();
        boolean customPassGiven = customPassphrase != null && !customPassphrase.isEmpty();
        boolean wantCustom = prefer5Ghz || customSsidGiven || customPassGiven;
        boolean started = false;

        if (wantCustom && BandSupport.canSpecifyBand()) {
            // 自定义配置必须同时带上 SSID 与密码：平台的默认配置生成逻辑只会补 SSID，
            // 若只设频段，得到的会是开放网络。
            String ssid = customSsidGiven ? customSsid : generateSsid();
            String passphrase = customPassGiven ? customPassphrase : generatePassphrase();
            int band = prefer5Ghz ? SoftApConfiguration.BAND_5GHZ : 0;

            // 路径 1：隐藏 API 已放开 → 构造完整配置并调用隐藏重载
            if (BandSupport.hiddenConfigApiAccessible()) {
                try {
                    Object config = BandSupport.buildConfig(ssid, passphrase, band);
                    BandSupport.startWithConfigReflective(
                            wifiManager, config, mainHandler::post, callback);
                    usedCustomConfig = true;
                    usedCustomBand = prefer5Ghz;
                    started = true;
                } catch (Throwable t) {
                    pendingNote = "未能应用自定义配置（" + safeMessage(rootCause(t))
                            + "），已按系统默认设置开启。";
                }
            }

            // 路径 2：Android 16.1+ 的公开方法（setWifiSsid / setPassphrase / setChannels）
            if (!started && BandSupport.publicConfigApiAvailable()) {
                try {
                    Object config = BandSupport.buildConfigPublic(ssid, passphrase, band);
                    BandSupport.startWithConfigPublic(
                            wifiManager, config, mainHandler::post, callback);
                    usedCustomConfig = true;
                    usedCustomBand = prefer5Ghz;
                    started = true;
                    pendingNote = null;
                } catch (Throwable t) {
                    pendingNote = "未能应用自定义配置（" + safeMessage(rootCause(t))
                            + "），已按系统默认设置开启。";
                }
            }

            if (!started && pendingNote == null) {
                pendingNote = wantCustom && (customSsidGiven || customPassGiven)
                        ? "系统版本不支持自定义名称与密码，已使用系统默认热点。"
                        : null;
            }
        }
        if (!started) {
            wifiManager.startLocalOnlyHotspot(callback, mainHandler);
        }
    }

    private static Throwable rootCause(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur;
    }

    /** 生成易识别的热点名，例如 LocalHotspot_4821。 */
    private static String generateSsid() {
        return "LocalHotspot_" + (1000 + RANDOM.nextInt(9000));
    }

    /** 生成随机密码，字符集与系统 LOHS 默认密码一致（排除易混淆字符）。 */
    private static String generatePassphrase() {
        final String allowed = "23456789abcdefghijkmnpqrstuvwxyz";
        StringBuilder sb = new StringBuilder(15);
        for (int i = 0; i < 15; i++) {
            sb.append(allowed.charAt(RANDOM.nextInt(allowed.length())));
        }
        return sb.toString();
    }

    /** 前台服务启动失败时调用，避免界面停留在“准备中”。 */
    public void notifyForegroundStartFailed() {
        if (state.phase == PHASE_IDLE || state.phase == PHASE_STARTING) {
            requestInFlight = false;
            pendingStop = false;
            reservation = null;
            updateState(State.error("无法启动前台服务",
                    "系统拒绝将热点服务设为前台运行，因此热点没有创建。",
                    "请保持本应用在前台后重试，并确认系统没有限制应用的后台启动权限。"));
        }
    }

    public void stop() {
        if (state.phase == PHASE_IDLE && reservation == null && !requestInFlight) {
            return;
        }
        if (reservation != null) {
            WifiManager.LocalOnlyHotspotReservation r = reservation;
            reservation = null;
            closeQuietly(r);
            updateState(State.idle());
        } else if (requestInFlight || state.phase == PHASE_STARTING) {
            pendingStop = true;
            updateState(State.idle());
        } else {
            updateState(State.idle());
        }
    }

    private static void closeQuietly(WifiManager.LocalOnlyHotspotReservation r) {
        if (r == null) return;
        try {
            r.close();
        } catch (Throwable ignored) {
        }
    }

    private static String safeMessage(Throwable t) {
        String m = t.getMessage();
        return (m == null || m.isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private static State errorFor(int reason) {
        switch (reason) {
            case WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL:
                return State.error("没有可用信道",
                        "系统找不到可用的 Wi-Fi 信道来创建热点。",
                        "请尝试关闭再打开 Wi-Fi，或稍后重试。");
            case WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE:
                return State.error("当前模式不兼容",
                        "系统拒绝创建热点：可能已开启系统“个人热点”，或当前 ROM 限制了第三方创建热点。",
                        "请先关闭系统个人热点/网络共享，保持本应用在前台后重试。");
            case WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED:
                return State.error("网络共享被禁止",
                        "系统策略或设备管理员禁止开启任何网络共享。",
                        "请检查是否处于工作资料、家长控制或设备管理限制下。");
            case WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC:
            default:
                return State.error("系统未能创建热点",
                        "系统返回了一般性错误，常见原因是权限未生效、Wi-Fi 未开启或当前 ROM 限制。",
                        "请确认“附近设备”权限已授予、Wi-Fi 已开启，并关闭系统个人热点后重试。");
        }
    }

    private static String extractBand(WifiManager.LocalOnlyHotspotReservation r) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        try {
            return BandSupport.bandLabel(r.getSoftApConfiguration());
        } catch (Throwable t) {
            return null;
        }
    }

    private static String[] extractCredentials(WifiManager.LocalOnlyHotspotReservation r) {
        String ssid = null;
        String password = "";
        String security = "WPA2-PSK";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                SoftApConfiguration config = r.getSoftApConfiguration();
                if (config != null) {
                    ssid = config.getSsid();
                    String pass = config.getPassphrase();
                    password = pass == null ? "" : pass;
                    security = securityName(config.getSecurityType());
                }
            } catch (Throwable ignored) {
            }
        }

        if (ssid == null || ssid.isEmpty() || ("WPA2-PSK".equals(security) && password.isEmpty())) {
            try {
                @SuppressWarnings("deprecation")
                WifiConfiguration legacy = r.getWifiConfiguration();
                if (legacy != null) {
                    String legacySsid = stripQuotes(legacy.SSID);
                    String legacyPass = legacy.preSharedKey == null
                            ? "" : stripQuotes(legacy.preSharedKey);
                    if (ssid == null || ssid.isEmpty()) {
                        ssid = legacySsid;
                    }
                    if (password.isEmpty() && legacyPass != null) {
                        password = legacyPass;
                    }
                    if (ssid != null && !ssid.isEmpty()) {
                        security = (password == null || password.isEmpty()) ? "开放网络" : "WPA2-PSK";
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (ssid == null || ssid.isEmpty()) {
            ssid = "LocalOnlyHotspot";
        }
        return new String[]{ssid, password, security};
    }

    private static String stripQuotes(String s) {
        if (s == null) return null;
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String securityName(int type) {
        switch (type) {
            case SoftApConfiguration.SECURITY_TYPE_OPEN:
                return "开放网络";
            case SoftApConfiguration.SECURITY_TYPE_WPA3_SAE:
                return "WPA3-SAE";
            case SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION:
                return "WPA2/WPA3";
            case SoftApConfiguration.SECURITY_TYPE_WPA3_OWE:
                return "WPA3-OWE";
            case SoftApConfiguration.SECURITY_TYPE_WPA3_OWE_TRANSITION:
                return "WPA3-OWE";
            case SoftApConfiguration.SECURITY_TYPE_WPA2_PSK:
            default:
                return "WPA2-PSK";
        }
    }
}