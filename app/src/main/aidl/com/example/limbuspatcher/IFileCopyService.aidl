// IFileCopyService.aidl
package com.example.limbuspatcher;

import com.example.limbuspatcher.IAutoPatchCallback;

interface IFileCopyService {

    /** 检查目标游戏目录是否已生成（验证玩家是否至少启动过一次游戏） */
    boolean checkDirectoryExists(String path);

    /** 增量合并覆盖：成功返回 OK:<覆盖文件总数>，失败返回 ERR:<异常信息> */
    String overwriteDirectory(String sourceDir, String targetDir);

    /**
     * 监听游戏资源校验并在静默窗口自动注入。
     * @param sourceDir 补丁源目录
     * @param targetDir 游戏数据目录
     * @param timeoutMs 整体超时（毫秒）
     * @param callback  状态/结果回调
     */
    void startAutoPatchWatch(String sourceDir, String targetDir, long timeoutMs, IAutoPatchCallback callback);

    /** 停止监听（可随时调用，手动兜底前必须先调用） */
    void stopAutoPatchWatch();

    /** 安全销毁服务端 shell 进程 */
    void destroy();
}
