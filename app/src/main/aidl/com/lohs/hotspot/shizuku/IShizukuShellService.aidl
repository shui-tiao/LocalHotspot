package com.lohs.hotspot.shizuku;

interface IShizukuShellService {

    // Shizuku 保留的销毁 transaction code
    void destroy() = 16777114;

    // 以 shell 身份执行一条命令，返回 "exit:<code>\n输出"
    String runCommand(String command) = 1;

    int getUid() = 2;
}