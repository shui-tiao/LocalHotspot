package com.lohs.hotspot.shizuku;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.lohs.hotspot.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/**
 * 对 Shizuku 的薄封装：
 *  - 检查 Shizuku 服务与授权状态
 *  - 绑定 shell 身份的 UserService
 *  - 在 UserService 中执行高权限命令
 */
public final class ShizukuGateway {

    public interface ServiceCallback {
        void onReady(IShizukuShellService service);
        void onError(String message);
    }

    public interface CommandCallback {
        void onFinished(boolean connected, String report);
    }

    private static volatile ShizukuGateway sInstance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Shizuku.UserServiceArgs userServiceArgs;

    private IShizukuShellService shellService;
    private boolean binding;
    private ServiceCallback pendingCallback;
    private Runnable bindTimeout;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            binding = false;
            cancelBindTimeout();
            shellService = IShizukuShellService.Stub.asInterface(binder);
            ServiceCallback cb = pendingCallback;
            pendingCallback = null;
            if (cb != null) {
                cb.onReady(shellService);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binding = false;
            shellService = null;
        }
    };

    private ShizukuGateway(Context context) {
        appContext = context.getApplicationContext();
        userServiceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(appContext.getPackageName(), ShizukuShellService.class.getName()))
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);
    }

    public static ShizukuGateway get(Context context) {
        if (sInstance == null) {
            synchronized (ShizukuGateway.class) {
                if (sInstance == null) {
                    sInstance = new ShizukuGateway(context);
                }
            }
        }
        return sInstance;
    }

    public boolean isBinderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean isPreV11() {
        try {
            return Shizuku.isPreV11();
        } catch (Throwable t) {
            return true;
        }
    }

    public boolean hasPermission() {
        if (!isBinderAlive()) return false;
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean shouldShowRequestPermissionRationale() {
        try {
            return Shizuku.shouldShowRequestPermissionRationale();
        } catch (Throwable t) {
            return false;
        }
    }

    public int getUid() {
        try {
            return Shizuku.getUid();
        } catch (Throwable t) {
            return -1;
        }
    }

    public int getVersion() {
        try {
            return Shizuku.getVersion();
        } catch (Throwable t) {
            return -1;
        }
    }

    public void requestPermission(int requestCode) {
        try {
            Shizuku.requestPermission(requestCode);
        } catch (Throwable ignored) {
        }
    }

    public void onBinderDead() {
        shellService = null;
        binding = false;
        cancelBindTimeout();
        ServiceCallback cb = pendingCallback;
        pendingCallback = null;
        if (cb != null) {
            cb.onError("Shizuku 服务已断开，请重新启动 Shizuku。");
        }
    }

    /**
     * 绑定 Shizuku UserService（必须在主线程调用）。
     */
    public void ensureShellService(ServiceCallback callback) {
        mainHandler.post(() -> ensureShellServiceOnMain(callback));
    }

    private void ensureShellServiceOnMain(ServiceCallback callback) {
        if (!isBinderAlive()) {
            callback.onError("Shizuku 服务未运行。");
            return;
        }
        if (isPreV11()) {
            callback.onError("当前 Shizuku 版本过低（需要 v11 及以上）。");
            return;
        }
        if (!hasPermission()) {
            callback.onError("应用尚未获得 Shizuku 授权。");
            return;
        }

        if (shellService != null) {
            try {
                if (shellService.asBinder().pingBinder()) {
                    callback.onReady(shellService);
                    return;
                }
            } catch (Throwable ignored) {
            }
            shellService = null;
        }

        if (binding) {
            pendingCallback = callback;
            return;
        }

        pendingCallback = callback;
        binding = true;
        try {
            Shizuku.bindUserService(userServiceArgs, serviceConnection);
        } catch (Throwable t) {
            binding = false;
            pendingCallback = null;
            callback.onError("无法启动 Shizuku 后台服务：" + t.getMessage());
            return;
        }

        scheduleBindTimeout();
    }

    private void scheduleBindTimeout() {
        cancelBindTimeout();
        bindTimeout = () -> {
            if (binding) {
                binding = false;
                ServiceCallback cb = pendingCallback;
                pendingCallback = null;
                try {
                    Shizuku.unbindUserService(userServiceArgs, serviceConnection, true);
                } catch (Throwable ignored) {
                }
                if (cb != null) {
                    cb.onError("连接 Shizuku 服务超时，请确认 Shizuku 正在运行。");
                }
            }
        };
        mainHandler.postDelayed(bindTimeout, 9000);
    }

    private void cancelBindTimeout() {
        if (bindTimeout != null) {
            mainHandler.removeCallbacks(bindTimeout);
            bindTimeout = null;
        }
    }

    /**
     * 在 shell 身份下依次执行命令。所有回调都回到主线程。
     *
     * 优先使用 Shizuku 的远程进程通道（直接通过已建立的 Shizuku binder 启动 shell 命令，耗时短、
     * 不依赖 Shizuku App 的 UserService 启动流程）；若该通道不可用，再回退到官方推荐的
     * UserService。
     */
    public void runCommands(List<String> commands, CommandCallback callback) {
        Thread worker = new Thread(() -> {
            RemoteResult remote = runViaRemoteProcess(commands);
            if (remote.connected) {
                mainHandler.post(() -> callback.onFinished(true, remote.report));
                return;
            }

            // 远程进程通道失败时，回退到 Shizuku UserService
            ensureShellService(new ServiceCallback() {
                @Override
                public void onReady(IShizukuShellService service) {
                    Thread worker = new Thread(() -> {
                        StringBuilder report = new StringBuilder();
                        boolean connected = true;
                        for (String cmd : commands) {
                            String result;
                            try {
                                result = service.runCommand(cmd);
                            } catch (Throwable t) {
                                connected = false;
                                result = "exit:126\n" + describe(t);
                            }
                            report.append("$ ").append(cmd).append('\n')
                                    .append(result == null ? "" : result).append('\n');
                        }
                        boolean finalConnected = connected;
                        String finalReport = report.toString().trim();
                        mainHandler.post(() -> callback.onFinished(finalConnected, finalReport));
                    }, "lohs-shizuku-commands");
                    worker.start();
                }

                @Override
                public void onError(String message) {
                    callback.onFinished(false,
                            remote.report + "\nUserService 通道：" + message);
                }
            });
        }, "lohs-shizuku-remote");
        worker.start();
    }

    private static final class RemoteResult {
        final boolean connected;
        final String report;

        RemoteResult(boolean connected, String report) {
            this.connected = connected;
            this.report = report;
        }
    }

    private RemoteResult runViaRemoteProcess(List<String> commands) {
        Method newProcess;
        try {
            // API 13.1.5 中该方法为 private（仅供内部迁移使用），但仍是 Shizuku 官方实现的一部分。
            // 本工程未开启代码混淆，反射可以正常访问；未来升级 Shizuku API 时若方法被移除，
            // 会自动回退到 UserService 通道。
            newProcess = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
        } catch (Throwable t) {
            return new RemoteResult(false, "远程命令通道不可用：" + describe(t));
        }

        StringBuilder report = new StringBuilder();
        for (String cmd : commands) {
            report.append("$ ").append(cmd).append('\n');
            Process process = null;
            try {
                Object obj = newProcess.invoke(null,
                        (Object) new String[]{"/system/bin/sh", "-c", cmd}, null, null);
                if (!(obj instanceof Process)) {
                    throw new IllegalStateException("远程进程创建失败");
                }
                process = (Process) obj;
                report.append(collectRemoteProcess(process, 12000)).append('\n');
            } catch (Throwable t) {
                Throwable cause = t instanceof InvocationTargetException && t.getCause() != null
                        ? t.getCause() : t;
                report.append("exit:126\n").append(describe(cause)).append('\n');
                return new RemoteResult(false, report.toString().trim());
            } finally {
                if (process != null) {
                    try {
                        process.destroy();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return new RemoteResult(!commands.isEmpty(), report.toString().trim());
    }

    private static String collectRemoteProcess(final Process process, long timeoutMs) {
        final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        Thread outReader = new Thread(() -> copyStream(process.getInputStream(), stdout));
        Thread errReader = new Thread(() -> copyStream(process.getErrorStream(), stderr));
        outReader.setDaemon(true);
        errReader.setDaemon(true);
        outReader.start();
        errReader.start();

        try {
            boolean finished;
            if (process instanceof ShizukuRemoteProcess) {
                finished = ((ShizukuRemoteProcess) process).waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS);
            } else {
                finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            }
            if (!finished) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
                outReader.join(500);
                errReader.join(500);
                return "exit:124\n" + combinedOutput(stdout, stderr) + "\n[timeout]";
            }
            outReader.join(800);
            errReader.join(800);
            return "exit:" + process.exitValue() + "\n" + combinedOutput(stdout, stderr);
        } catch (Throwable t) {
            return "exit:126\n" + describe(t);
        }
    }

    private static void copyStream(InputStream in, ByteArrayOutputStream out) {
        if (in == null) return;
        try {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String combinedOutput(ByteArrayOutputStream stdout, ByteArrayOutputStream stderr) {
        String out = stdout.toString().trim();
        String err = stderr.toString().trim();
        if (out.isEmpty()) return err;
        if (err.isEmpty()) return out;
        return out + "\n" + err;
    }

    private static String describe(Throwable t) {
        String msg = t.getMessage();
        return (msg == null || msg.isEmpty()) ? t.getClass().getSimpleName() : msg;
    }
}