package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 合约登记表条目（T02）：记录存证合约版本、地址、群组、字节码哈希、部署交易哈希与角色。
 *
 * <p>角色语义：ACTIVE_WRITE（该群组当前唯一写入合约）、READ_ONLY（只读历史合约）、PREPARING（部署中待启用）。
 */
@Data
public class MedicalContractRegistry implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String ROLE_ACTIVE_WRITE = "ACTIVE_WRITE";
    public static final String ROLE_READ_ONLY = "READ_ONLY";
    public static final String ROLE_PREPARING = "PREPARING";

    private Long id;
    private String contractName;
    private String contractVersion;
    private String contractAddress;
    private Integer groupId;
    private String codeHash;
    private String deployTxHash;
    private String role;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
}
