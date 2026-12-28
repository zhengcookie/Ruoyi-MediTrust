package com.ruoyi.system.service;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.Department;
import com.ruoyi.system.domain.Hospital;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalRecord;

/**
 * 医疗业务服务。
 *
 * <p>T1 之后所有「查谁的数据」都不再由调用方传 userId 决定：
 * 实现类一律通过 {@link IMedicalIdentityService#currentProfile()} 解析当前登录者，
 * 并按 {@link MedicalAccessPolicy} 判定归属。参数里只保留「目标资源 ID」。
 */
public interface IBlockService {

    /** 注册（链上开户 + 落库 + 绑定医疗身份） */
    JSONObject register(Info info, String code);

    /** 登录（DB 为准校验凭据；链上仅作历史兼容回退） */
    JSONObject login(String userName, BigInteger userType, String password);

    /** 发送邮箱验证码（响应体不包含验证码） */
    JSONObject sendCode(String email);

    /** 重置密码（需要邮箱验证码，落库为 BCrypt） */
    JSONObject forgetPassword(String userName, BigInteger userType, String code, String password);

    /** 当前登录者的档案 */
    JSONObject getInfo();

    /** 更新当前登录者的档案（字段白名单，忽略客户端传入的 id/name/password/userType） */
    JSONObject updateInfo(Info info);

    List<JSONObject> getAllDoctorsName();

    List<JSONObject> getAllPatientsName();

    JSONObject createAppointment(Appointments appointment);

    JSONObject updateAppointment(Appointments appointment);

    JSONObject completeAppointment(BigInteger appointmentId);

    JSONObject deleteAppointment(BigInteger appointmentId);

    JSONObject getSickAppointment(BigInteger appointmentId);

    List<Object> getAppointmentsList();

    JSONObject createMedicalRecord(MedicalRecord medicalRecord);

    JSONObject updateMedicalRecord(MedicalRecord medicalRecord);

    JSONObject completeMedicalRecord(BigInteger recordId);

    JSONObject deleteMedicalRecord(BigInteger recordId);

    List<JSONObject> getMedicalRecordList();

    JSONObject getMedicalRecordByIdentityNumber(BigInteger recordId);

    List<JSONObject> getPatientsList();

    Map<String, Object> getBlockchainInfo();

    Map<String, Object> getAll();

    ResponseEntity<Map<String, Object>> getImage(String imagePath);

    JSONObject isCompleteMedicalRecord(BigInteger recordId);

    JSONObject isCompletedAppointment(BigInteger appointmentId);

    // ------------------------------------------------------------------
    // T2：机构/科室字典（稳定 ID 来源）
    // ------------------------------------------------------------------

    List<JSONObject> getHospitals();

    /** 患者端科室下拉；指定 hospitalId 时只返回启用医院的启用科室（医院不存在/已停用返回空表） */
    List<JSONObject> getDepartments(Long hospitalId);

    /** 门诊诊断常用词典（med_diagnosis 字典启用项；仅作输入辅助，允许医生手写） */
    List<JSONObject> getDiagnosisDictionary();

    /** 新增医院（管理员） */
    JSONObject createHospital(Hospital hospital);

    /** 新增科室（管理员；科室归属医院必须存在） */
    JSONObject createDepartment(Department department);

    /** 编辑医院（管理员；改名/编码/排序，不负责启停） */
    JSONObject updateHospital(Hospital hospital);

    /** 编辑科室（管理员；改名/编码/排序，不负责启停） */
    JSONObject updateDepartment(Department department);

    /** 启用/停用医院（管理员；status 0 启用 1 停用，重复调用幂等） */
    JSONObject changeHospitalStatus(Long hospitalId, String status);

    /** 启用/停用科室（管理员；status 0 启用 1 停用，重复调用幂等） */
    JSONObject changeDepartmentStatus(Long departmentId, String status);

    /** 管理台医院字典（含停用项，管理员；患者端 {@link #getHospitals()} 只出启用项） */
    List<JSONObject> getHospitalsForAdmin();

    /** 管理台科室字典（含停用项，管理员；患者端 {@link #getDepartments(Long)} 只出启用项） */
    List<JSONObject> getDepartmentsForAdmin(Long hospitalId);

    // ------------------------------------------------------------------
    // T2：病历显式授权与版本留痕
    // ------------------------------------------------------------------

    /** 患者把自己的病历授权给指定医生（默认仅治疗关系医生可见） */
    JSONObject authorizeMedicalRecord(Long recordId, Long doctorId, Integer expiresInHours, String reason);

    /** 患者撤销授权 */
    JSONObject revokeMedicalRecordAuthorization(Long recordId, Long doctorId);

    /** 查看某条病历的授权记录（患者本人或该病历主治医生） */
    List<JSONObject> getMedicalRecordAuthorizations(Long recordId);

    /** 某条病历的版本轨迹（患者本人、主治医生或获授权医生） */
    List<JSONObject> getMedicalRecordVersions(Long recordId);

    /** 管理员病历元数据视图（T7）：仅元数据，不含病历正文/患者姓名 */
    List<JSONObject> getMedicalRecordMetadataForAdmin();

    /**
     * 审计日志查询（T8，管理员）：按动作 / 操作者 / 时间范围过滤并分页。
     *
     * @param from 起始时间（epoch 毫秒，含），可为 null
     * @param to   结束时间（epoch 毫秒，含），可为 null
     */
    Map<String, Object> getAuditLogs(String action, String actor, Long from, Long to,
                                     Integer pageNum, Integer pageSize);

    /**
     * 患者/医生查询与本人相关的审计记录（脱敏、无病历正文）。
     */
    Map<String, Object> getMyAuditLogs(String action, Long from, Long to,
                                       Integer pageNum, Integer pageSize);

    /**
     * 运营汇总（T9，管理员）：存证统计（PENDING/EVIDENCED/FAILED、成功率、最近存证时间）
     * + 按角色的用户数 + 挂号/病历状态分布。链不可用时降级 {@code available=false}，不抛异常。
     */
    Map<String, Object> getEvidenceSummary();

    // ------------------------------------------------------------------
    // T3：签名 / 存证 / 验真
    // ------------------------------------------------------------------

    /** 责任医生对已完成病历签名（生成内容哈希 + 医生签名，状态 COMPLETED->SIGNED） */
    JSONObject signMedicalRecord(Long recordId);

    /** 责任医生将已签名病历上链存证（幂等；失败可重试） */
    JSONObject evidenceMedicalRecord(Long recordId);

    /** 验真：返回 hash_match / signature_valid / chain_receipt 等 */
    JSONObject verifyMedicalRecord(Long recordId);
    JSONObject verifyMedicalRecord(Long recordId, Integer versionNo);

    /** T02 管理员：合约台账列表 */
    JSONObject listContractRegistry();

    /** T02 管理员：当前写入合约（ACTIVE_WRITE）信息 */
    JSONObject getActiveWriteContract();

    /** #127 T09 管理员：存量 EVIDENCED 三摞体检（HEALTHY / MISSING_RECEIPT_ONLY / ANCHOR_INVALID） */
    JSONObject checkEvidenceHealth(String category, Integer pageNum, Integer pageSize);

    /** #127 T09 管理员：对仅缺回执记录补登链上原始交易哈希与区块高度（绝不发新交易） */
    JSONObject backfillEvidenceOriginalReceipt(Long evidenceId, String reason);

    /** #130 管理员：切换当前群组 ACTIVE_WRITE 写入合约 */
    JSONObject switchContractWriteTarget(Long contractId);

    /** #130 管理员：一键回滚写入合约到 V1 */
    JSONObject rollbackContractWriteToV1();

    /** #130 管理员：逐条确认重锚定 ANCHOR_INVALID 证据到当前写入合约并归档旧锚定历史 */
    JSONObject reanchorEvidenceToCurrentWrite(Long evidenceId, String reason);
}
