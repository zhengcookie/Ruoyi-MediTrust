package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 医院字典（T2）：机构稳定 ID 的唯一来源。
 */
@Data
public class Hospital implements Serializable {
    private static final long serialVersionUID = 1L;

    private Long id;
    private String hospitalName;
    private String hospitalCode;
    /** 0 正常 1 停用 */
    private String status;
    private Integer sortNo;
    private String createBy;
    private Date createTime;
    private String updateBy;
    private Date updateTime;
}
