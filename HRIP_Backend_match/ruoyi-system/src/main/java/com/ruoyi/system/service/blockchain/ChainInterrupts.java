package com.ruoyi.system.service.blockchain;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 消费 FISCO Java SDK 在失败路径上可能残留的线程中断标记。
 *
 * <p>背景：节点离线或证书缺失时，FISCO SDK 懒加载 {@code Client} 的通道启动
 * （{@code NetworkImp}/{@code ChannelImp}）会快速失败并抛出 NetworkException，
 * 但失败/关连路径可能在调用线程上残留 {@link Thread#interrupted()} 状态。
 * 这些链调用在本系统里是同步请求/响应，不是可中断等待；若让该标记泄漏到服务层之后，
 * Tomcat 在回写降级 JSON 时会在 {@code OutputBuffer.flush} 处抛
 * {@code ClientAbortException: The current thread was interrupted}，
 * 浏览器反而拿不到验真/存证/探活的降级结果，{@code @ExceptionHandler} 二次写也会失败。
 *
 * <p>在链边界的 finally/catch 里调用 {@link #clearIfLeaked(String)}：仅当标记确实被
 * SDK 置位时清除并记录一条 WARN；正常成功路径是廉价 no-op。这不会掩盖真实的客户端断连——
 * 连接真的已关闭时，响应写仍会在死套接字上抛正常的 IO/ClientAbort 异常。
 */
public final class ChainInterrupts {

    private static final Logger log = LoggerFactory.getLogger(ChainInterrupts.class);

    private ChainInterrupts() {
    }

    /**
     * 如果当前线程带着 SDK 泄漏的中断标记，清除它。
     *
     * @param operation 链调用名，仅用于日志定位（如 {@code queryEvidence}）
     * @return true 表示检测到并清除了一个残留中断标记
     */
    public static boolean clearIfLeaked(String operation) {
        // Thread.interrupted() 是静态调用：返回当前中断标记并顺带清除。
        if (Thread.interrupted()) {
            log.warn("FISCO 链调用 {} 后检测到 SDK 残留的线程中断标记，已在链边界清除，避免降级响应回写被误判为客户端中断",
                    operation);
            return true;
        }
        return false;
    }
}
