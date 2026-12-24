package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 历史锚定留痕（T02）：每次锚定/换锚对应的合约地址、群组、交易与状态快照，追加写不改旧行。
 */
@Data
public class MedicalRecordAnchorHistory implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUS_ANCHORED = "ANCHORED";

    private Long id;
    private Long recordId;
    private Integer versionNo;
    private Long evidenceId;
    private Long anchorContractId;
    private String contractAddress;
    private Integer groupId;
    private String txHash;
    private String blockNumber;
    private String anchorStatus;
    private Long operatorId;
    private String source;
    private Date createdAt;
}
