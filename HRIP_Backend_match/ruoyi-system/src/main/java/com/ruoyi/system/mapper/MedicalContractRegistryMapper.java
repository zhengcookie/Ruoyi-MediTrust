package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.MedicalContractRegistry;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 合约登记表 Mapper（T02）。
 */
public interface MedicalContractRegistryMapper {
    List<MedicalContractRegistry> selectAll(@Param("groupId") Integer groupId);

    MedicalContractRegistry selectById(@Param("id") Long id);

    MedicalContractRegistry selectActiveWriteByGroup(@Param("groupId") Integer groupId);

    int insertRegistry(MedicalContractRegistry record);

    int demoteActiveWrite(@Param("groupId") Integer groupId, @Param("excludeId") Long excludeId);

    int updateRole(@Param("id") Long id, @Param("role") String role);
}
