package com.ruoyi.system.service.blockchain;

/**
 * #126：网关在真正广播交易之前就无法完成预签名（如节点版本/区块上限不可得、mock 客户端不完整）。
 * 抛出本异常表示<b>没有任何交易被广播</b>，上层可安全回退旧存证路径或仅保持 PENDING 而不计入重试次数。
 */
public class PreBroadcastEvidenceException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    public PreBroadcastEvidenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
