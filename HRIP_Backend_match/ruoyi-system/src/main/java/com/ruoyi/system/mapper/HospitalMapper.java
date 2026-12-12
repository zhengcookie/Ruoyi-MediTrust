package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.Hospital;

/** 医院字典 数据层（T2） */
public interface HospitalMapper {
    Hospital selectById(Long id);
    Hospital selectByName(String hospitalName);
    List<Hospital> selectAll();
    /** 管理台视图：含停用项（患者端 selectAll 只出 status='0'） */
    List<Hospital> selectAllIncludingDisabled();
    int insertHospital(Hospital hospital);
    int updateHospital(Hospital hospital);
    int deleteById(Long id);
}
