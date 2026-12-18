package com.lohs.hotspot;

import android.content.Context;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.util.SparseIntArray;

import java.lang.reflect.Method;
import java.util.concurrent.Executor;

/**
 * 5GHz 频段支持检测与配置构造。
 *
 * 事实依据（AOSP）：
 *  - Android 16（API 36）起公开 {@code startLocalOnlyHotspotWithConfiguration}，
 *    可用 {@code SoftApConfiguration.Builder#setChannels} 指定频段（信道 0 = 自动选择）。
 *  - Android 13–15 上存在等价的 @SystemApi 隐藏重载
 *    {@code startLocalOnlyHotspot(SoftApConfiguration, Executor, LocalOnlyHotspotCallback)}，
 *    服务端只要求 NEARBY_WIFI_DEVICES + 调用方前台；但应用进程默认被隐藏 API 限制拦截，
 *    需要通过 Shizuku 执行 `settings put global hidden_api_policy 1` 并重启应用后才可反射调用。
 *  - Android 12 及以下服务端要求 Settings/SUW 身份才能自定义配置，第三方应用无法指定频段。
 */
final class BandSupport {

    private BandSupport() {
    }

    static boolean is5GhzSupported(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.is5GHzBandSupported();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 系统版本是否允许第三方应用指定 LocalOnlyHotspot 频段（Android 13+）。 */
    static boolean canSpecifyBand() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    /** 当前进程是否已能访问构造自定义热点配置所需的隐藏成员（隐藏 API 限制已放开）。 */
    static boolean hiddenConfigApiAccessible() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        try {
            Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
            builderClass.getMethod("setSsid", String.class);
            builderClass.getMethod("setPassphrase", String.class, int.class);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 指定频段需要一个自定义 SoftApConfiguration，而平台的默认配置生成逻辑
     * （WifiApConfigStore#generateLocalOnlyHotspotConfig）只在 customConfig 的 SSID 为 null 时
     * 补 SSID，不会补密码 —— 只设频段就会得到开放网络。因此必须自己写入 SSID/密码/加密方式，
     * 这需要隐藏 API 访问权限。
     */
    static boolean needsHiddenApiUnlock() {
        if (!canSpecifyBand()) return false;
        if (publicConfigApiAvailable()) return false;
        return !hiddenConfigApiAccessible();
    }

    /** Android 16.1+ 的公开带配置 API 是否可用（含设置 SSID 与密码的公开方法）。 */
    static boolean publicConfigApiAvailable() {
        if (Build.VERSION.SDK_INT < 36) return false;
        try {
            Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
            builderClass.getMethod("setWifiSsid", Class.forName("android.net.wifi.WifiSsid"));
            builderClass.getMethod("setPassphrase", String.class, int.class);
            WifiManager.class.getMethod("startLocalOnlyHotspotWithConfiguration",
                    SoftApConfiguration.class, Executor.class,
                    WifiManager.LocalOnlyHotspotCallback.class);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 反射构造完整热点配置：可选频段 + 自定义 SSID/密码（WPA2-PSK）。band <= 0 表示不限定频段。 */
    static Object buildConfig(String ssid, String passphrase, int band) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw new IllegalStateException("SoftApConfiguration requires API 30");
        }
        Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        Object builder = builderClass.getConstructor().newInstance();

        builderClass.getMethod("setSsid", String.class).invoke(builder, ssid);
        try {
            builderClass.getMethod("setPassphrase", String.class, int.class)
                    .invoke(builder, passphrase, SoftApConfiguration.SECURITY_TYPE_WPA2_PSK);
        } catch (NoSuchMethodException e) {
            builderClass.getMethod("setSecurityType", int.class)
                    .invoke(builder, SoftApConfiguration.SECURITY_TYPE_WPA2_PSK);
            builderClass.getMethod("setPassphrase", String.class).invoke(builder, passphrase);
        }

        if (band > 0) {
            // band <= 0 表示不限定频段，由系统自动选择
            SparseIntArray channels = new SparseIntArray();
            channels.put(band, 0);
            builderClass.getMethod("setChannels", SparseIntArray.class).invoke(builder, channels);
        }

        try {
            // 与系统默认 LOHS 行为一致：没有设备连接时不自动关闭热点
            builderClass.getMethod("setAutoShutdownEnabled", boolean.class)
                    .invoke(builder, false);
        } catch (Throwable ignored) {
        }
        return builderClass.getMethod("build").invoke(builder);
    }

    /** 从 SoftApConfiguration 提取实际频段标签；无法确定时返回 null。 */
    static String bandLabel(Object softApConfig) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        if (!(softApConfig instanceof SoftApConfiguration)) return null;
        SparseIntArray channels = null;
        try {
            if (Build.VERSION.SDK_INT >= 36) {
                channels = ((SoftApConfiguration) softApConfig).getChannels();
            } else {
                Object result = SoftApConfiguration.class.getMethod("getChannels")
                        .invoke(softApConfig);
                if (result instanceof SparseIntArray) {
                    channels = (SparseIntArray) result;
                }
            }
        } catch (Throwable ignored) {
        }
        if (channels == null || channels.size() == 0) return null;

        boolean b2 = channels.indexOfKey(SoftApConfiguration.BAND_2GHZ) >= 0;
        boolean b5 = channels.indexOfKey(SoftApConfiguration.BAND_5GHZ) >= 0;
        boolean b6 = channels.indexOfKey(SoftApConfiguration.BAND_6GHZ) >= 0;
        if (b2 && b5) return "2.4G + 5G";
        if (b5) return "5GHz";
        if (b2) return "2.4GHz";
        if (b6) return "6GHz";
        return null;
    }

    /** 用 Android 16.1+ 的公开方法构造配置（不需要隐藏 API 豁免）。 */
    static Object buildConfigPublic(String ssid, String passphrase, int band) throws Exception {
        Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        Class<?> wifiSsidClass = Class.forName("android.net.wifi.WifiSsid");
        Object builder = builderClass.getConstructor().newInstance();

        Object wifiSsid = wifiSsidClass.getMethod("fromBytes", byte[].class)
                .invoke(null, (Object) ssid.getBytes("UTF-8"));
        builderClass.getMethod("setWifiSsid", wifiSsidClass).invoke(builder, wifiSsid);
        builderClass.getMethod("setPassphrase", String.class, int.class)
                .invoke(builder, passphrase, SoftApConfiguration.SECURITY_TYPE_WPA2_PSK);

        if (band > 0) {
            // band <= 0 表示不限定频段，由系统自动选择
            SparseIntArray channels = new SparseIntArray();
            channels.put(band, 0);
            builderClass.getMethod("setChannels", SparseIntArray.class).invoke(builder, channels);
        }

        try {
            // 隐藏方法：没有客户端连接时不自动关闭热点；未放开隐藏 API 时会被拦截，忽略即可
            builderClass.getMethod("setAutoShutdownEnabled", boolean.class)
                    .invoke(builder, false);
        } catch (Throwable ignored) {
        }
        return builderClass.getMethod("build").invoke(builder);
    }

    /** 调用 Android 16+ 的公开带配置 API。 */
    static void startWithConfigPublic(WifiManager wifiManager, Object config,
                                      Executor executor,
                                      WifiManager.LocalOnlyHotspotCallback callback)
            throws Exception {
        if (Build.VERSION.SDK_INT < 36) {
            throw new IllegalStateException("Public configurable LOHS requires API 36");
        }
        Method method = WifiManager.class.getMethod("startLocalOnlyHotspotWithConfiguration",
                SoftApConfiguration.class, Executor.class,
                WifiManager.LocalOnlyHotspotCallback.class);
        method.invoke(wifiManager, config, executor, callback);
    }

    /** 反射调用隐藏的带配置 LOHS 重载（API 30+，需隐藏 API 豁免已生效）。 */
    static void startWithConfigReflective(WifiManager wifiManager, Object config,
                                          Executor executor,
                                          WifiManager.LocalOnlyHotspotCallback callback)
            throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw new IllegalStateException("Configurable LOHS requires API 30");
        }
        Method method = WifiManager.class.getMethod("startLocalOnlyHotspot",
                SoftApConfiguration.class, Executor.class,
                WifiManager.LocalOnlyHotspotCallback.class);
        method.invoke(wifiManager, config, executor, callback);
    }
}