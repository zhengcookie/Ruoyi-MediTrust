package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.Appointments;

/**
 * 预约信息 数据层
 *
 * @author ruoyi
 */
public interface AppointmentsMapper {

    public Appointments selectAppointmentById(Long id);
    public List<Appointments> selectAppointmentList(Appointments Appointments);
    public int insertAppointment(Appointments Appointments);
    public int updateAppointment(Appointments Appointments);
    public int deleteAppointmentById(Long id);
    public int deleteAppointmentByIds(Long[] ids);
    public int checkAppointmentUnique(Appointments Appointments);

    /**
     * 按患者姓名精确匹配（鉴权用）。
     *
     * <p>不能用 {@link #selectAppointmentList} 代替：后者是 LIKE '%x%' 模糊匹配，
     * 会把「张三」和「张三丰」混在一起，用它做归属过滤等于把别人的预约发给当前用户。
     */
    public List<Appointments> selectAppointmentsByPatientExact(String patientName);

    /** 按医生姓名精确匹配（鉴权用），理由同上。 */
    public List<Appointments> selectAppointmentsByDoctorExact(String doctorName);

    /** 该医生责任范围内的患者姓名（去重，用于把患者名单收敛到责任范围）。 */
    public List<String> selectPatientNamesByDoctor(String doctorName);
}