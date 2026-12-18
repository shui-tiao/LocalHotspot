package com.lohs.hotspot;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.lohs.hotspot.shizuku.ShizukuGateway;
import com.lohs.hotspot.ui.PowerOrbView;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final String TAG = "LohsMain";
    private static final int REQ_SHIZUKU_PERMISSION = 2001;
    private static final int REQ_SYSTEM_PERMISSIONS = 2002;
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private View root;
    private LinearLayout content;
    private PowerOrbView orb;
    private TextView tvStatusTitle;
    private TextView tvStatusSub;
    private TextView tvShizukuPill;
    private TextView tvShizukuStatus;
    private TextView btnShizuku;
    private TextView btnPrimary;
    private TextView tvErrorTitle;
    private TextView tvErrorBody;
    private TextView tvErrorHint;
    private TextView tvErrorAction;
    private LinearLayout errorCard;
    private LinearLayout credentialsCard;
    private TextView tvSsid;
    private TextView tvPassword;
    private TextView tvBadgeSecurity;
    private TextView btnCopySsid;
    private TextView btnCopyPass;
    private ImageView ivQr;
    private LinearLayout bandCard;
    private TextView tvBandAuto;
    private TextView tvBand5G;
    private TextView tvBandHint;
    private TextView tvBadgeBand;
    private TextView tvBandNote;
    private LinearLayout customCard;
    private EditText etSsid;
    private EditText etPassword;
    private TextView btnTogglePass;
    private TextView tvCustomHint;

    private boolean band5Supported;
    private boolean prefer5Ghz;
    private boolean policyCommandIncluded;

    private HotspotManager manager;
    private ShizukuGateway shizuku;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean prepareInProgress;
    private String prepareText = "";
    private boolean pendingStartAfterShizuku;
    private boolean pendingStartAfterRuntimePermissions;

    private String localErrorTitle;
    private String localErrorBody;
    private String localErrorHint;
    private boolean localErrorCanUseSystemMode;

    private String lastQrKey;

    private final HotspotManager.Listener hotspotListener = state -> {
        clearLocalError();
        render();
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        render();
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        shizuku.onBinderDead();
        render();
    };

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> {
                if (requestCode != REQ_SHIZUKU_PERMISSION) return;
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    showToast("Shizuku 授权成功");
                    render();
                    if (pendingStartAfterShizuku) {
                        pendingStartAfterShizuku = false;
                        prepareViaShizukuAndStart();
                    }
                } else {
                    pendingStartAfterShizuku = false;
                    render();
                    showShizukuDeniedDialog();
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        manager = HotspotManager.get(this);
        shizuku = ShizukuGateway.get(this);
        band5Supported = BandSupport.is5GhzSupported(this);
        prefer5Ghz = getSharedPreferences("settings", MODE_PRIVATE)
                .getBoolean("prefer_5ghz", false) && BandSupport.canSpecifyBand();

        bindViews();
        loadCustomCredentials();
        setupCustomFields();
        setupEdgeToEdge();
        setupInsets();
        setupClickListeners();

        manager.addListener(hotspotListener);
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionResultListener);

        render();
    }

    private void bindViews() {
        root = findViewById(R.id.root);
        content = findViewById(R.id.content);
        orb = findViewById(R.id.orb);
        tvStatusTitle = findViewById(R.id.tvStatusTitle);
        tvStatusSub = findViewById(R.id.tvStatusSub);
        tvShizukuPill = findViewById(R.id.tvShizukuPill);
        tvShizukuStatus = findViewById(R.id.tvShizukuStatus);
        btnShizuku = findViewById(R.id.btnShizuku);
        btnPrimary = findViewById(R.id.btnPrimary);
        tvErrorTitle = findViewById(R.id.tvErrorTitle);
        tvErrorBody = findViewById(R.id.tvErrorBody);
        tvErrorHint = findViewById(R.id.tvErrorHint);
        tvErrorAction = findViewById(R.id.tvErrorAction);
        errorCard = findViewById(R.id.errorCard);
        credentialsCard = findViewById(R.id.credentialsCard);
        tvSsid = findViewById(R.id.tvSsid);
        tvPassword = findViewById(R.id.tvPassword);
        tvBadgeSecurity = findViewById(R.id.tvBadgeSecurity);
        btnCopySsid = findViewById(R.id.btnCopySsid);
        btnCopyPass = findViewById(R.id.btnCopyPass);
        ivQr = findViewById(R.id.ivQr);
        bandCard = findViewById(R.id.bandCard);
        tvBandAuto = findViewById(R.id.tvBandAuto);
        tvBand5G = findViewById(R.id.tvBand5G);
        tvBandHint = findViewById(R.id.tvBandHint);
        tvBadgeBand = findViewById(R.id.tvBadgeBand);
        tvBandNote = findViewById(R.id.tvBandNote);
        customCard = findViewById(R.id.customCard);
        etSsid = findViewById(R.id.etSsid);
        etPassword = findViewById(R.id.etPassword);
        btnTogglePass = findViewById(R.id.btnTogglePass);
        tvCustomHint = findViewById(R.id.tvCustomHint);
    }

    private void setupEdgeToEdge() {
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void setupInsets() {
        final int baseLeft = content.getPaddingLeft();
        final int baseTop = content.getPaddingTop();
        final int baseRight = content.getPaddingRight();
        final int baseBottom = content.getPaddingBottom();

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int left = 0, top = 0, right = 0, bottom = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            content.setPadding(baseLeft + left, baseTop + top, baseRight + right, baseBottom + bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void setupClickListeners() {
        orb.setOnClickListener(v -> onMainAction());
        btnPrimary.setOnClickListener(v -> onMainAction());
        btnShizuku.setOnClickListener(v -> onShizukuAction());
        tvErrorAction.setOnClickListener(v -> {
            if (localErrorCanUseSystemMode) {
                startWithSystemPermissions();
            }
        });
        btnCopySsid.setOnClickListener(v -> {
            HotspotManager.State s = manager.getState();
            if (s.phase == HotspotManager.PHASE_RUNNING) {
                copyToClipboard(btnCopySsid, "网络名称", s.ssid);
            }
        });
        btnCopyPass.setOnClickListener(v -> {
            HotspotManager.State s = manager.getState();
            if (s.phase == HotspotManager.PHASE_RUNNING) {
                copyToClipboard(btnCopyPass, "密码", s.password);
            }
        });
        btnTogglePass.setOnClickListener(v -> {
            boolean masked = etPassword.getTransformationMethod()
                    instanceof PasswordTransformationMethod;
            etPassword.setTransformationMethod(
                    masked ? null : new PasswordTransformationMethod());
            btnTogglePass.setText(masked ? R.string.custom_hide : R.string.custom_show);
            if (!masked) {
                etPassword.setSelection(etPassword.getText().length());
            }
        });
        tvBandAuto.setOnClickListener(v -> setPrefer5Ghz(false));
        tvBand5G.setOnClickListener(v -> {
            if (!BandSupport.canSpecifyBand()) {
                showToast(getString(R.string.band_hint_old_system));
                return;
            }
            setPrefer5Ghz(true);
        });
    }

    private void loadCustomCredentials() {
        SharedPreferences sp = getSharedPreferences("settings", MODE_PRIVATE);
        etSsid.setText(sp.getString("custom_ssid", ""));
        etPassword.setText(sp.getString("custom_password", ""));
        btnTogglePass.setText(R.string.custom_show);
    }

    private void setupCustomFields() {
        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                getSharedPreferences("settings", MODE_PRIVATE).edit()
                        .putString("custom_ssid", etSsid.getText().toString().trim())
                        .putString("custom_password", etPassword.getText().toString())
                        .apply();
                updateCustomHint();
            }
        };
        etSsid.addTextChangedListener(watcher);
        etPassword.addTextChangedListener(watcher);
        updateCustomHint();
    }

    private boolean hasCustomCredentials() {
        return !etSsid.getText().toString().trim().isEmpty()
                || !etPassword.getText().toString().isEmpty();
    }

    /** 返回第一条校验错误；全部合法时返回 null。 */
    private String validateCredentials() {
        String ssid = etSsid.getText().toString().trim();
        String pass = etPassword.getText().toString();
        if (!ssid.isEmpty()) {
            int bytes = ssid.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (bytes > 32) {
                return "网络名称最多 32 字节（中文约 10 个字），请缩短";
            }
            for (int i = 0; i < ssid.length(); i++) {
                char c = ssid.charAt(i);
                if (c < 0x20 || c == 0x7F) {
                    return "网络名称不能包含控制字符";
                }
            }
        }
        if (!pass.isEmpty()) {
            if (pass.length() < 8 || pass.length() > 63) {
                return "密码长度需为 8–63 位";
            }
            for (int i = 0; i < pass.length(); i++) {
                char c = pass.charAt(i);
                if (c < 0x20 || c > 0x7E) {
                    return "密码只能使用英文字母、数字和常见符号";
                }
            }
        }
        return null;
    }

    private void updateCustomHint() {
        String hint = null;
        if (!BandSupport.canSpecifyBand()) {
            hint = getString(R.string.custom_hint_old_system);
        } else if (hasCustomCredentials() && BandSupport.needsHiddenApiUnlock()) {
            hint = getString(R.string.custom_hint_unlock);
        }
        tvCustomHint.setVisibility(hint == null ? View.GONE : View.VISIBLE);
        if (hint != null) {
            tvCustomHint.setText(hint);
        }
    }

    private void setPrefer5Ghz(boolean prefer) {
        prefer5Ghz = prefer;
        getSharedPreferences("settings", MODE_PRIVATE).edit()
                .putBoolean("prefer_5ghz", prefer).apply();
        render();
    }

    // ---------------------------------------------------------------------------------------------
    // 主操作
    // ---------------------------------------------------------------------------------------------

    private void onMainAction() {
        if (prepareInProgress) return;
        HotspotManager.State s = manager.getState();
        if (s.phase == HotspotManager.PHASE_STARTING) return;

        if (s.phase != HotspotManager.PHASE_RUNNING) {
            String credentialError = validateCredentials();
            if (credentialError != null) {
                showToast(credentialError);
                return;
            }
            if (hasCustomCredentials() && !BandSupport.canSpecifyBand()) {
                showToast(getString(R.string.custom_hint_old_system));
                return;
            }
        }

        if (s.phase == HotspotManager.PHASE_RUNNING) {
            stopHotspot();
            return;
        }

        clearLocalError();
        if (shizuku.isBinderAlive() && !shizuku.isPreV11()) {
            if (!shizuku.hasPermission()) {
                if (shizuku.shouldShowRequestPermissionRationale()) {
                    showShizukuDeniedDialog();
                } else {
                    pendingStartAfterShizuku = true;
                    showToast("请先允许 Shizuku 授权");
                    shizuku.requestPermission(REQ_SHIZUKU_PERMISSION);
                }
                return;
            }
            prepareViaShizukuAndStart();
        } else {
            showShizukuDialog();
        }
    }

    private void prepareViaShizukuAndStart() {
        if (prepareInProgress) return;
        prepareInProgress = true;
        prepareText = "正在通过 Shizuku 执行授权…";
        clearLocalError();
        render();

        shizuku.runCommands(buildPrepareCommands(), (connected, report) -> {
            if (!prepareInProgress) return;
            Log.d(TAG, "Shizuku commands connected=" + connected + "\n" + report);
            if (!connected) {
                failPrepare("无法通过 Shizuku 配置",
                        "Shizuku 后台服务未连接或执行命令失败。",
                        shortenReport(report, 320), true);
                return;
            }
            prepareText = "正在校验系统授权…";
            render();
            mainHandler.postDelayed(() -> verifyAfterShizuku(report, 0), 220);
        });
    }

    private List<String> buildPrepareCommands() {
        List<String> cmds = new ArrayList<>();
        String pkg = getPackageName();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cmds.add("/system/bin/pm grant " + pkg + " android.permission.NEARBY_WIFI_DEVICES");
            cmds.add("/system/bin/pm grant " + pkg + " android.permission.POST_NOTIFICATIONS");
            cmds.add("/system/bin/appops set " + pkg + " android:nearby_wifi_devices allow");
            cmds.add("/system/bin/appops set " + pkg + " android:change_wifi_state allow");
        } else {
            cmds.add("/system/bin/pm grant " + pkg + " android.permission.ACCESS_COARSE_LOCATION");
            cmds.add("/system/bin/pm grant " + pkg + " android.permission.ACCESS_FINE_LOCATION");
            cmds.add("/system/bin/appops set " + pkg + " android:fine_location allow");
            cmds.add("/system/bin/appops set " + pkg + " android:change_wifi_state allow");
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !isLocationModeOn()) {
                cmds.add("/system/bin/settings put secure location_mode 3");
            }
        }

        if (!isWifiEnabled()) {
            cmds.add("/system/bin/svc wifi enable");
        }

        policyCommandIncluded = false;
        if ((prefer5Ghz || hasCustomCredentials()) && BandSupport.needsHiddenApiUnlock()) {
            // Android 13–15 指定频段或自定义名称/密码需要调用隐藏的带配置 LOHS 重载；
            // 先放开隐藏 API 限制（重启应用后生效）
            cmds.add("/system/bin/settings put global hidden_api_policy 1");
            policyCommandIncluded = true;
        }
        return cmds;
    }

    private void verifyAfterShizuku(String report, int wifiAttempt) {
        if (!prepareInProgress) return;

        if (!hasRequiredWifiPermission()) {
            failPrepare("Shizuku 授权未生效",
                    "已执行授权命令，但系统仍认为本应用缺少 Wi-Fi 热点所需权限。",
                    "可改用系统权限模式手动授权。\n" + shortenReport(report, 360), true);
            return;
        }

        if (!isWifiEnabled()) {
            prepareText = "正在等待 Wi-Fi 打开…";
            render();
            if (wifiAttempt >= 12) {
                failPrepare("Wi-Fi 仍未打开",
                        "Shizuku 已执行开启 Wi-Fi 的命令，但系统 Wi-Fi 仍处于关闭状态。",
                        "请检查设备是否处于飞行模式或 Wi-Fi 被系统策略禁用，然后重试。", false);
                return;
            }
            mainHandler.postDelayed(() -> verifyAfterShizuku(report, wifiAttempt + 1), 350);
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !isLocationModeOn()) {
            failPrepare("定位开关未打开",
                    "Android 12 及以下系统调用本热点 API 要求系统定位开关处于开启状态。",
                    "请手动打开系统定位后重试，或再次点击开启让 Shizuku 重试。", false);
            return;
        }

        if (policyCommandIncluded) {
            policyCommandIncluded = false;
            prepareInProgress = false;
            prepareText = "";
            if (policyCommandSucceeded(report)) {
                render();
                showRestartForBandDialog();
            } else {
                failPrepare("一次性配置失败",
                        "未能通过 Shizuku 写入系统 hidden_api_policy 设置。",
                        "部分系统（如 MIUI）需在开发者选项中打开“USB 调试（安全设置）”后重试；也可以清空名称与密码、切回“自动”频段后使用系统默认配置。",
                        false);
            }
            return;
        }

        prepareInProgress = false;
        prepareText = "";
        render();
        startHotspotService();
    }

    private boolean policyCommandSucceeded(String report) {
        if (report == null) return false;
        for (String section : report.split("\\$ ")) {
            if (section.contains("hidden_api_policy 1")) {
                return section.contains("exit:0");
            }
        }
        return false;
    }

    private void showRestartForBandDialog() {
        boolean custom = hasCustomCredentials();
        String message = "已通过 Shizuku 放开系统的隐藏 API 限制（hidden_api_policy=1）。"
                + "指定频段或自定义名称/密码时，必须写入一份完整的热点配置，"
                + "而 Android 13–16.0 只提供了隐藏的配置方法，"
                + "因此这是当前系统上必需的一次性配置，重启应用后生效。\n\n"
                + "该设置属于开发者级调整，对本机所有应用生效；如需恢复默认，可执行：\n"
                + "adb shell settings delete global hidden_api_policy\n\n"
                + (custom ? "重启后即可以你设置的名称为密码规则开启热点。"
                          : "重启后即可使用 5GHz 频段。");
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("需要重启应用一次")
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("立即重启", (d, w) -> restartApp());
        if (custom) {
            builder.setNegativeButton("稍后再说", (d, w) -> render());
        } else {
            builder.setNegativeButton("暂不使用 5GHz", (d, w) -> {
                setPrefer5Ghz(false);
                showToast("已切回自动频段");
            });
        }
        builder.show();
    }

    private void restartApp() {
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                    PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) {
                am.set(AlarmManager.RTC, System.currentTimeMillis() + 400, pi);
            }
        } catch (Throwable ignored) {
        }
        finishAffinity();
        System.exit(0);
    }

    private void failPrepare(String title, String body, String hint, boolean canUseSystemMode) {
        prepareInProgress = false;
        prepareText = "";
        localErrorTitle = title;
        localErrorBody = body;
        localErrorHint = hint;
        localErrorCanUseSystemMode = canUseSystemMode;
        render();
    }

    private void startWithSystemPermissions() {
        if (prepareInProgress) return;
        HotspotManager.State s = manager.getState();
        if (s.phase == HotspotManager.PHASE_RUNNING || s.phase == HotspotManager.PHASE_STARTING) {
            return;
        }
        clearLocalError();
        render();

        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.NEARBY_WIFI_DEVICES);
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    missing.add(Manifest.permission.POST_NOTIFICATIONS);
                }
            }
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
                if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                        != PackageManager.PERMISSION_GRANTED) {
                    missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
                }
            }
        }

        if (!missing.isEmpty()) {
            pendingStartAfterRuntimePermissions = true;
            requestPermissions(missing.toArray(new String[0]), REQ_SYSTEM_PERMISSIONS);
            return;
        }
        continueSystemStart();
    }

    private void continueSystemStart() {
        if (!hasRequiredWifiPermission()) {
            localErrorTitle = "缺少必要权限";
            localErrorBody = "没有“附近设备”权限（Android 12 及以下为“定位”权限），系统会拒绝创建热点。";
            localErrorHint = "请重新点击开启并在系统弹窗中允许权限，或先启动 Shizuku 使用自动授权。";
            localErrorCanUseSystemMode = false;
            render();
            return;
        }
        if (!isWifiEnabled()) {
            showWifiOffDialog();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !isLocationModeOn()) {
            showLocationOffDialog();
            return;
        }
        startHotspotService();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_SYSTEM_PERMISSIONS) return;
        if (!pendingStartAfterRuntimePermissions) return;
        pendingStartAfterRuntimePermissions = false;
        if (hasRequiredWifiPermission()) {
            continueSystemStart();
        } else {
            localErrorTitle = "缺少必要权限";
            localErrorBody = "未获得创建本地热点所需的权限（Android 13+ 为“附近设备”，旧系统为“定位”）。";
            localErrorHint = "请再次点击开启并允许权限；或在 Shizuku 运行状态下使用自动授权。";
            localErrorCanUseSystemMode = false;
            render();
        }
    }

    private void startHotspotService() {
        try {
            Intent intent = new Intent(this, HotspotService.class)
                    .setAction(HotspotService.ACTION_START)
                    .putExtra(HotspotService.EXTRA_PREFER_5GHZ,
                            prefer5Ghz && BandSupport.canSpecifyBand())
                    .putExtra(HotspotService.EXTRA_SSID, etSsid.getText().toString().trim())
                    .putExtra(HotspotService.EXTRA_PASSWORD, etPassword.getText().toString());
            startForegroundService(intent);
        } catch (Throwable t) {
            localErrorTitle = "无法启动后台服务";
            localErrorBody = "系统拒绝启动前台服务：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            localErrorHint = "请保持本应用在前台后重试。";
            localErrorCanUseSystemMode = false;
            render();
        }
    }

    private void stopHotspot() {
        try {
            Intent intent = new Intent(this, HotspotService.class)
                    .setAction(HotspotService.ACTION_STOP);
            startService(intent);
        } catch (Throwable t) {
            manager.stop();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Shizuku 交互
    // ---------------------------------------------------------------------------------------------

    private void onShizukuAction() {
        if (!shizuku.isBinderAlive()) {
            showShizukuDialog();
            return;
        }
        if (shizuku.isPreV11()) {
            showToast("需要 Shizuku v11 及以上版本");
            openShizukuApp();
            return;
        }
        if (!shizuku.hasPermission()) {
            if (shizuku.shouldShowRequestPermissionRationale()) {
                showShizukuDeniedDialog();
            } else {
                showToast("请在 Shizuku 弹窗中允许本应用");
                shizuku.requestPermission(REQ_SHIZUKU_PERMISSION);
            }
            return;
        }
        render();
        showToast("Shizuku 已就绪，可直接点击开启热点");
    }

    private boolean isShizukuInstalled() {
        try {
            getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void showShizukuDialog() {
        boolean installed = isShizukuInstalled();
        String message = "本应用会通过 Shizuku 以 ADB（shell）权限完成准备：\n\n"
                + "1. 自动授予本应用“附近设备 / 定位”和通知权限\n"
                + "2. 在 Wi-Fi 关闭时自动打开 Wi-Fi\n"
                + "3. 旧系统上按需打开定位开关\n\n"
                + "热点本身由系统 LocalOnlyHotspot API 创建，不提供互联网出口。\n\n"
                + (installed
                ? "检测到已安装 Shizuku，请先启动它的服务，再回来授权。"
                : "未检测到 Shizuku。可先安装并启动 Shizuku；也可以改用普通模式手动授权。");

        new AlertDialog.Builder(this)
                .setTitle("通过 Shizuku 提权")
                .setMessage(message)
                .setPositiveButton(installed ? "打开 Shizuku" : "下载 Shizuku",
                        (d, w) -> openShizukuApp())
                .setNeutralButton("普通模式继续",
                        (d, w) -> startWithSystemPermissions())
                .setNegativeButton("取消", null)
                .show();
    }

    private void showShizukuDeniedDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Shizuku 未授权")
                .setMessage("请在 Shizuku 应用内为「局域网热点」打开授权开关，然后回到本应用重试。\n\n也可以改用普通模式，由系统弹窗手动授予权限。")
                .setPositiveButton("打开 Shizuku", (d, w) -> openShizukuApp())
                .setNeutralButton("普通模式继续", (d, w) -> startWithSystemPermissions())
                .setNegativeButton("取消", null)
                .show();
    }

    private void openShizukuApp() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent web = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://shizuku.rikka.app/download/"));
            startActivity(web);
        } catch (Throwable t) {
            showToast("请手动搜索并安装 Shizuku");
        }
    }

    private void showWifiOffDialog() {
        boolean canUseShizuku = shizuku.isBinderAlive() && shizuku.hasPermission() && !shizuku.isPreV11();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Wi-Fi 未开启")
                .setMessage("LocalOnlyHotspot 需要先打开 Wi-Fi。")
                .setNegativeButton("取消", null);
        if (canUseShizuku) {
            b.setPositiveButton("用 Shizuku 打开并继续", (d, w) -> prepareViaShizukuAndStart());
            b.setNeutralButton("打开系统设置", (d, w) -> openWifiSettings());
        } else {
            b.setPositiveButton("打开 Wi-Fi 设置", (d, w) -> openWifiSettings());
        }
        b.show();
    }

    private void showLocationOffDialog() {
        boolean canUseShizuku = shizuku.isBinderAlive() && shizuku.hasPermission() && !shizuku.isPreV11();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("需要打开定位开关")
                .setMessage("Android 12 及以下系统调用 LocalOnlyHotspot API 时，要求系统定位开关处于开启状态。")
                .setNegativeButton("取消", null);
        if (canUseShizuku) {
            b.setPositiveButton("用 Shizuku 打开并继续", (d, w) -> prepareViaShizukuAndStart());
            b.setNeutralButton("打开系统设置", (d, w) -> openLocationSettings());
        } else {
            b.setPositiveButton("打开定位设置", (d, w) -> openLocationSettings());
        }
        b.show();
    }

    private void openWifiSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        } catch (Throwable t) {
            showToast("无法打开 Wi-Fi 设置");
        }
    }

    private void openLocationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        } catch (Throwable t) {
            showToast("无法打开定位设置");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 状态渲染
    // ---------------------------------------------------------------------------------------------

    private void render() {
        renderShizukuStatus();
        HotspotManager.State state = manager.getState();
        renderBandSelector(state);
        renderCustomCard(state);

        if (prepareInProgress) {
            orb.setMode(PowerOrbView.MODE_STARTING);
            orb.setEnabled(false);
            orb.setContentDescription("正在准备热点");
            tvStatusTitle.setText(prepareText);
            tvStatusSub.setText("通过 Shizuku 配置系统授权与网络");
            stylePrimary(false, false, getString(R.string.action_starting));
            errorCard.setVisibility(View.GONE);
            credentialsCard.setVisibility(View.GONE);
            return;
        }

        orb.setEnabled(true);

        switch (state.phase) {
            case HotspotManager.PHASE_STARTING:
                orb.setMode(PowerOrbView.MODE_STARTING);
                orb.setContentDescription("正在创建热点");
                tvStatusTitle.setText(R.string.status_starting_title);
                tvStatusSub.setText(R.string.status_starting_sub);
                stylePrimary(false, false, getString(R.string.action_starting));
                errorCard.setVisibility(View.GONE);
                credentialsCard.setVisibility(View.GONE);
                break;

            case HotspotManager.PHASE_RUNNING:
                orb.setMode(PowerOrbView.MODE_RUNNING);
                orb.setContentDescription("关闭热点");
                tvStatusTitle.setText(R.string.status_running_title);
                tvStatusSub.setText(R.string.status_running_sub);
                stylePrimary(true, true, getString(R.string.action_stop));
                errorCard.setVisibility(View.GONE);
                credentialsCard.setVisibility(View.VISIBLE);
                bindCredentials(state);
                break;

            case HotspotManager.PHASE_ERROR:
                orb.setMode(PowerOrbView.MODE_ERROR);
                orb.setContentDescription("重新开启热点");
                tvStatusTitle.setText("热点开启失败");
                tvStatusSub.setText(state.title == null ? "请查看提示" : state.title);
                stylePrimary(true, false, getString(R.string.action_retry));
                showErrorCard(state.title, state.message, state.hint, false);
                credentialsCard.setVisibility(View.GONE);
                break;

            case HotspotManager.PHASE_IDLE:
            default:
                if (localErrorTitle != null) {
                    orb.setMode(PowerOrbView.MODE_ERROR);
                    orb.setContentDescription("重新开启热点");
                    tvStatusTitle.setText("操作未完成");
                    tvStatusSub.setText(localErrorTitle);
                    stylePrimary(true, false, getString(R.string.action_retry));
                    showErrorCard(localErrorTitle, localErrorBody, localErrorHint,
                            localErrorCanUseSystemMode);
                } else {
                    orb.setMode(PowerOrbView.MODE_IDLE);
                    orb.setContentDescription("开启局域网热点");
                    tvStatusTitle.setText(R.string.status_idle_title);
                    tvStatusSub.setText(R.string.status_idle_sub);
                    stylePrimary(true, false, getString(R.string.action_start));
                    errorCard.setVisibility(View.GONE);
                }
                credentialsCard.setVisibility(View.GONE);
                break;
        }
    }

    private void renderCustomCard(HotspotManager.State state) {
        boolean visible = BandSupport.canSpecifyBand() && !prepareInProgress
                && (state.phase == HotspotManager.PHASE_IDLE
                || state.phase == HotspotManager.PHASE_ERROR);
        customCard.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            updateCustomHint();
        }
    }

    private void renderBandSelector(HotspotManager.State state) {
        boolean visible = band5Supported && !prepareInProgress
                && (state.phase == HotspotManager.PHASE_IDLE
                || state.phase == HotspotManager.PHASE_ERROR);
        bandCard.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) {
            tvBandHint.setVisibility(View.GONE);
            return;
        }

        boolean canSpecify = BandSupport.canSpecifyBand();
        styleBandChip(tvBandAuto, !prefer5Ghz, true);
        styleBandChip(tvBand5G, prefer5Ghz, canSpecify);

        int hintRes = 0;
        if (!canSpecify) {
            hintRes = R.string.band_hint_old_system;
        } else if (prefer5Ghz) {
            hintRes = BandSupport.needsHiddenApiUnlock()
                    ? R.string.band_hint_unlock : R.string.band_hint_5g;
        }
        if (hintRes != 0) {
            tvBandHint.setVisibility(View.VISIBLE);
            tvBandHint.setText(hintRes);
        } else {
            tvBandHint.setVisibility(View.GONE);
        }
    }

    private void styleBandChip(TextView chip, boolean selected, boolean enabled) {
        chip.setBackgroundResource(selected ? R.drawable.bg_chip_solid : R.drawable.bg_chip);
        chip.setTextColor(selected ? 0xFF052E2B : getColor(R.color.text_secondary));
        chip.setAlpha(enabled ? 1f : 0.45f);
    }

    private void showErrorCard(String title, String body, String hint, boolean showSystemFallback) {
        errorCard.setVisibility(View.VISIBLE);
        tvErrorTitle.setText(title == null ? "出现错误" : title);
        tvErrorBody.setText(body == null ? "" : body);
        if (hint == null || hint.isEmpty()) {
            tvErrorHint.setVisibility(View.GONE);
        } else {
            tvErrorHint.setVisibility(View.VISIBLE);
            tvErrorHint.setText(hint);
        }
        tvErrorAction.setVisibility(showSystemFallback ? View.VISIBLE : View.GONE);
    }

    private void stylePrimary(boolean enabled, boolean danger, String text) {
        btnPrimary.setEnabled(enabled);
        btnPrimary.setClickable(enabled);
        btnPrimary.setText(text);
        if (danger) {
            btnPrimary.setBackgroundResource(R.drawable.bg_btn_danger);
            btnPrimary.setTextColor(0xFFFCA5A5);
        } else {
            btnPrimary.setBackgroundResource(R.drawable.bg_btn_primary);
            btnPrimary.setTextColor(getColorStateList(R.color.btn_primary_text));
        }
    }

    private void bindCredentials(HotspotManager.State state) {
        tvSsid.setText(state.ssid);
        tvPassword.setText(state.password == null || state.password.isEmpty() ? "（无密码）" : state.password);
        tvBadgeSecurity.setText(state.security);
        if (state.band != null && !state.band.isEmpty()) {
            tvBadgeBand.setVisibility(View.VISIBLE);
            tvBadgeBand.setText(state.band);
        } else {
            tvBadgeBand.setVisibility(View.GONE);
        }
        if (state.note != null && !state.note.isEmpty()) {
            tvBandNote.setVisibility(View.VISIBLE);
            tvBandNote.setText(state.note);
        } else {
            tvBandNote.setVisibility(View.GONE);
        }

        String key = state.ssid + "\n" + state.password + "\n" + state.security;
        if (key.equals(lastQrKey)) return;
        lastQrKey = key;

        String payload = QrCodeUtil.wifiQrPayload(state.ssid, state.password, state.security);
        Bitmap qr = QrCodeUtil.createQr(payload, 480);
        if (qr != null) {
            ivQr.setImageBitmap(qr);
            ivQr.setVisibility(View.VISIBLE);
        } else {
            ivQr.setVisibility(View.INVISIBLE);
        }
    }

    private void renderShizukuStatus() {
        boolean alive = shizuku.isBinderAlive();
        if (alive && shizuku.isPreV11()) {
            setPill(tvShizukuPill, "Shizuku 版本过低", 0x33FBBF24, 0xFFFCD34D);
            tvShizukuStatus.setText("需要 Shizuku v11 及以上版本");
            styleShizukuAction("升级", true);
            return;
        }
        if (alive && shizuku.hasPermission()) {
            int uid = shizuku.getUid();
            int version = shizuku.getVersion();
            String role = uid == 0 ? "root" : "ADB shell";
            setPill(tvShizukuPill, "Shizuku 已连接", 0x2634D399, 0xFF86EFAC);
            tvShizukuStatus.setText("已授权 · " + role + " UID " + uid
                    + (version > 0 ? " · v" + version : ""));
            styleShizukuAction(getString(R.string.shizuku_ready_short), false);
            return;
        }
        if (alive) {
            setPill(tvShizukuPill, "Shizuku 待授权", 0x33FBBF24, 0xFFFCD34D);
            tvShizukuStatus.setText("已连接服务，点击右侧按钮授权本应用");
            styleShizukuAction(getString(R.string.shizuku_grant), true);
            return;
        }
        boolean installed = isShizukuInstalled();
        setPill(tvShizukuPill, "Shizuku 未连接", 0x1FFFFFFF, 0xFF94A3B8);
        tvShizukuStatus.setText(installed
                ? "请先启动 Shizuku 服务，再回来授权"
                : "未检测到 Shizuku，点击查看安装与启动方法");
        styleShizukuAction(installed ? "打开" : "了解", true);
    }

    private void styleShizukuAction(String text, boolean active) {
        btnShizuku.setText(text);
        if (active) {
            btnShizuku.setBackgroundResource(R.drawable.bg_chip_solid);
            btnShizuku.setTextColor(0xFF04211C);
        } else {
            btnShizuku.setBackgroundResource(R.drawable.bg_chip);
            btnShizuku.setTextColor(0xFF5EEAD4);
        }
    }

    private void setPill(TextView view, String text, int backgroundColor, int textColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(100));
        bg.setColor(backgroundColor);
        view.setBackground(bg);
        view.setText(text);
        view.setTextColor(textColor);
    }

    // ---------------------------------------------------------------------------------------------
    // 小工具
    // ---------------------------------------------------------------------------------------------

    private boolean hasRequiredWifiPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isWifiEnabled() {
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                getApplicationContext().getSystemService(WIFI_SERVICE);
        return wm != null && wm.isWifiEnabled();
    }

    private boolean isLocationModeOn() {
        try {
            int mode = Settings.Secure.getInt(getContentResolver(),
                    Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF);
            return mode != Settings.Secure.LOCATION_MODE_OFF;
        } catch (Throwable t) {
            return true;
        }
    }

    private void copyToClipboard(TextView button, String label, String value) {
        if (value == null) return;
        try {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, value));
            }
            showToast("已复制" + label);
            final String original = "复制";
            button.setText("已复制");
            mainHandler.postDelayed(() -> {
                if (button.isAttachedToWindow()) {
                    button.setText(original);
                }
            }, 1200);
        } catch (Throwable t) {
            showToast("复制失败");
        }
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void clearLocalError() {
        localErrorTitle = null;
        localErrorBody = null;
        localErrorHint = null;
        localErrorCanUseSystemMode = false;
    }

    private static String shortenReport(String report, int max) {
        if (report == null) return "";
        String text = report.trim();
        if (text.length() <= max) return text;
        return text.substring(0, max) + "…";
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDestroy() {
        prepareInProgress = false;
        mainHandler.removeCallbacksAndMessages(null);
        manager.removeListener(hotspotListener);
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        super.onDestroy();
    }
}