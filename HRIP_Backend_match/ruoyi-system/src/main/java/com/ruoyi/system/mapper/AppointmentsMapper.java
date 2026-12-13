package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.Appointments;

/**
 * 预约信息 数据层。
 *
 * <p>T2 起鉴权按稳定 ID（patient_id / doctor_id）；按姓名的查询仅保留给历史展示与回填排查。
 */
public interface AppointmentsMapper {

    Appointments selectAppointmentById(Long id);
    List<Appointments> selectAppointmentList(Appointments appointments);
    int insertAppointment(Appointments appointments);
    int updateAppointment(Appointments appointments);
    int deleteAppointmentById(Long id);
    int deleteAppointmentByIds(Long[] ids);
    int checkAppointmentUnique(Appointments appointments);

    List<Appointments> selectAppointmentsByPatientExact(String patientName);
    List<Appointments> selectAppointmentsByDoctorExact(String doctorName);
    List<String> selectPatientNamesByDoctor(String doctorName);

    /** 患者本人的预约（ID 精确匹配） */
    List<Appointments> selectAppointmentsByPatientId(Long patientId);

    /** 挂给该医生的预约（ID 精确匹配） */
    List<Appointments> selectAppointmentsByDoctorId(Long doctorId);

    /** issue #61：患者本人的预约（按认证主体 sys_user.user_id 精确匹配） */
    List<Appointments> selectAppointmentsByPatientSysUserId(@org.apache.ibatis.annotations.Param("patientSysUserId") Long patientSysUserId);

    /** issue #61：挂给该医生的预约（按认证主体 sys_user.user_id 精确匹配） */
    List<Appointments> selectAppointmentsByDoctorSysUserId(@org.apache.ibatis.annotations.Param("doctorSysUserId") Long doctorSysUserId);

    /** 该医生责任范围内的患者 ID（去重） */
    List<Long> selectPatientIdsByDoctor(Long doctorId);

    /** 当前医生与该患者的有效预约（用于校验病历来源） */
    List<Appointments> selectAppointmentsByPatientAndDoctor(@org.apache.ibatis.annotations.Param("patientId") Long patientId,
                                                            @org.apache.ibatis.annotations.Param("doctorId") Long doctorId);

    int updateStatus(@org.apache.ibatis.annotations.Param("id") Long id,
                     @org.apache.ibatis.annotations.Param("status") String status,
                     @org.apache.ibatis.annotations.Param("updateBy") String updateBy);

    int countAll();

    /** 按预约状态计数（T9 运营汇总） */
    int countByStatus(@org.apache.ibatis.annotations.Param("status") String status);
}
