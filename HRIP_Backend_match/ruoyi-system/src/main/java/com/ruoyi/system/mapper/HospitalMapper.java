package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.Hospital;

/** 医院字典 数据层（T2） */
public interface HospitalMapper {
    Hospital selectById(Long id);
    Hospital selectByName(String hospitalName);
    List<Hospital> selectAll();
    int insertHospital(Hospital hospital);
    int updateHospital(Hospital hospital);
    int deleteById(Long id);
}
