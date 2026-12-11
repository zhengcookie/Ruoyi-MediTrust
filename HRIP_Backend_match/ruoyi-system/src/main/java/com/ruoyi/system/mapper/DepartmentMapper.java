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
    int insertDepartment(Department department);
    int updateDepartment(Department department);
    int deleteById(Long id);
}
