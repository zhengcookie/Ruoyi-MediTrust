package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 病历版本快照（T2）：每次创建/修改/完成/作废都留一份规范化快照。
 *
 * <p>T3 会在这个快照上计算 SHA-256 并由医生私钥签名；本表只负责「每次写都有迹可循」。
 */
@Data
public class MedicalRecordVersion implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String CHANGE_CREATE = "CREATE";
    public static final String CHANGE_UPDATE = "UPDATE";
    public static final String CHANGE_COMPLETE = "COMPLETE";
    public static final String CHANGE_VOID = "VOID";

    private Long id;
    private Long recordId;
    private Integer versionNo;
    private String changeType;
    private String snapshot;
    private String contentHash;
    private String doctorSignature;
    private Long createdBy;
    private Date createdAt;
}
