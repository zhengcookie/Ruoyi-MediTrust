package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.Department;

/** 科室字典 数据层（T2） */
public interface DepartmentMapper {
    Department selectById(Long id);
    Department selectByHospitalAndName(@org.apache.ibatis.annotations.Param("hospitalId") Long hospitalId,
                                       @org.apache.ibatis.annotations.Param("departmentName") String departmentName);
    List<Department> selectByHospital(Long hospitalId);
    List<Department> selectAll();
    /** 管理台视图：含停用项（患者端 selectByHospital/selectAll 只出 status='0'） */
    List<Department> selectAllIncludingDisabled(@org.apache.ibatis.annotations.Param("hospitalId") Long hospitalId);
    int insertDepartment(Department department);
    int updateDepartment(Department department);
    int deleteById(Long id);
}
