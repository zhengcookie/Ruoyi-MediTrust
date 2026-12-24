package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 病历版本快照（T2）：每次创建/修改/完成/作废都留一份规范化快照。
 *
 * <p>T3 会在这个快照上计算 SHA-256 并由医生私钥签名；本表只负责「每次写都有迹可循」。
 * <p>#85：canonicalVersion 标记该版本快照/哈希口径（1=冻结旧口径，2=含结构化诊断）。
 */
@Data
public class MedicalRecordVersion implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String CHANGE_CREATE = "CREATE";
    public static final String CHANGE_UPDATE = "UPDATE";
    public static final String CHANGE_COMPLETE = "COMPLETE";
    public static final String CHANGE_VOID = "VOID";

    public static final int CANONICAL_V1 = 1;
    public static final int CANONICAL_V2 = 2;

    private Long id;
    private Long recordId;
    private Integer versionNo;
    private String changeType;
    private String snapshot;
    private String contentHash;
    private String doctorSignature;
    /** #122：签署时固化的医生签名公钥快照；历史无法可靠确定的版本保持 null（未固化，绝不回退到最新档案公钥）。 */
    private String signerPubKey;
    /** 规范化哈希/快照算法版本：null/1=v1（旧），2=v2。 */
    private Integer canonicalVersion;
    /** #85：该版本快照的模板版本（v2 固定 outpatient-v1；旧 v1 版本为 null）。 */
    private String templateVersion;
    private Long createdBy;
    private Date createdAt;
}
