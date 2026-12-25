package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.MedicalRecord;

/**
 * 医疗记录 数据层。
 *
 * <p>T2 起按稳定 ID 过滤；姓名查询仅保留给历史回填与排查。
 */
public interface MedicalRecordMapper {

    MedicalRecord selectMedicalRecordById(Long id);
    List<MedicalRecord> selectMedicalRecordList(MedicalRecord medicalRecord);
    List<MedicalRecord> selectMedicalRecordByPatientName(String patientName);
    List<MedicalRecord> selectMedicalRecordByDoctorName(String doctorName);
    int insertMedicalRecord(MedicalRecord medicalRecord);
    int updateMedicalRecord(MedicalRecord medicalRecord);
    int deleteMedicalRecordById(Long id);
    int deleteMedicalRecordByIds(Long[] ids);

    List<MedicalRecord> selectByPatientId(Long patientId);
    List<MedicalRecord> selectByDoctorId(Long doctorId);

    /** issue #61：患者病历（按认证主体 sys_user.user_id 精确匹配） */
    List<MedicalRecord> selectByPatientSysUserId(@org.apache.ibatis.annotations.Param("patientSysUserId") Long patientSysUserId);

    /** issue #61：医生主治病历（按认证主体 sys_user.user_id 精确匹配） */
    List<MedicalRecord> selectByDoctorSysUserId(@org.apache.ibatis.annotations.Param("doctorSysUserId") Long doctorSysUserId);
    MedicalRecord selectByAppointmentId(Long appointmentId);

    /** 该医生通过 explicit 授权可查看的病历 */
    List<MedicalRecord> selectAuthorizedByDoctorId(Long doctorId);

    int updateStatus(@org.apache.ibatis.annotations.Param("id") Long id,
                     @org.apache.ibatis.annotations.Param("status") String status,
                     @org.apache.ibatis.annotations.Param("versionNo") Integer versionNo,
                     @org.apache.ibatis.annotations.Param("contentHash") String contentHash,
                     @org.apache.ibatis.annotations.Param("updateBy") String updateBy);

    /** #125 病历状态推进的乐观前置条件：只有状态、版本号和内容哈希仍与读取时一致才更新。 */
    int updateStatusIfCurrent(@org.apache.ibatis.annotations.Param("id") Long id,
                              @org.apache.ibatis.annotations.Param("status") String status,
                              @org.apache.ibatis.annotations.Param("versionNo") Integer versionNo,
                              @org.apache.ibatis.annotations.Param("contentHash") String contentHash,
                              @org.apache.ibatis.annotations.Param("updateBy") String updateBy,
                              @org.apache.ibatis.annotations.Param("expectedStatus") String expectedStatus,
                              @org.apache.ibatis.annotations.Param("expectedVersionNo") Integer expectedVersionNo,
                              @org.apache.ibatis.annotations.Param("expectedContentHash") String expectedContentHash);

    int countAll();

    /** 按病历状态计数（T9 运营汇总） */
    int countByStatus(@org.apache.ibatis.annotations.Param("status") String status);

    /**
     * 管理台元数据列表（T7）：仅供 admin 元数据视图使用。
     * 通过 SQL 只查元数据列，配合服务层投影确保响应不含病历正文/患者姓名。
     */
    List<MedicalRecord> selectMetadataForAdmin();
}
