package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 科室字典（T2）：科室归属医院，ID 稳定。
 */
@Data
public class Department implements Serializable {
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long hospitalId;
    private String departmentName;
    private String departmentCode;
    /** 0 正常 1 停用 */
    private String status;
    private Integer sortNo;
    private String createBy;
    private Date createTime;
    private String updateBy;
    private Date updateTime;
}
