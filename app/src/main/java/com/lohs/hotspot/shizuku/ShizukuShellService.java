package com.lohs.hotspot.shizuku;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 运行在 Shizuku UserService 进程中的服务（UID 2000 / shell，或 root）。
 * 只负责以高权限执行 shell 命令，例如 pm grant、svc wifi enable。
 */
public class ShizukuShellService extends IShizukuShellService.Stub {

    private static final String TAG = "LohsShellService";

    public ShizukuShellService() {
    }

    @Override
    public String runCommand(String command) {
        if (command == null || command.trim().isEmpty()) {
            return "exit:2\nempty command";
        }

        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();

            final Process p = process;
            final StringBuilder output = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        output.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "lohs-cmd-reader");
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(12, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                reader.join(500);
                return "exit:124\n" + output + "\n[timeout]";
            }
            reader.join(800);
            return "exit:" + process.exitValue() + "\n" + output;
        } catch (Throwable t) {
            Log.w(TAG, "runCommand failed: " + command, t);
            return "exit:127\n" + t;
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public int getUid() {
        return android.os.Process.myUid();
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}