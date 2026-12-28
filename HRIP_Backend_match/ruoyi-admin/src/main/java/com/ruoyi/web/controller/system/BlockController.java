package com.ruoyi.web.controller.system;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.framework.web.service.MedicalLoginService;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.Department;
import com.ruoyi.system.domain.Hospital;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.service.IBlockService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * 医疗业务接口。
 *
 * <p>T1 的访问控制模型：
 * <ul>
 *   <li>粗粒度（角色/是否登录）由 Spring Security + {@code @PreAuthorize} 决定；</li>
 *   <li>细粒度（这条预约/病历是不是我的）由 {@code IBlockService} 内部的
 *       {@code MedicalAccessPolicy} 决定；</li>
 *   <li>请求参数里<b>不再有</b> userId —— 身份一律来自 token，
 *       这是 IDOR 修复的关键：客户端无法通过改参数冒充别人。</li>
 * </ul>
 */
@Controller
@CrossOrigin
public class BlockController {

    private static final Logger log = LoggerFactory.getLogger(BlockController.class);

    @Autowired
    private IBlockService blockService;
    @Autowired
    private MedicalLoginService medicalLoginService;

    /**
     * 发送验证码。
     *
     * <p>响应体默认不包含验证码（CODE-01）；本地演示可通过
     * {@code meditrust.security.expose-verification-code=true} 开启回传。
     */
    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/sendCode", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject code(@RequestBody Map<String, String> request) {
        String email = request.get("email");
        return blockService.sendCode(email);
    }

    /**
     * 登录薄适配器（issue #61）。
     *
     * <p>真正的认证交给 RuoYi 认证链（{@link MedicalLoginService} → SysLoginService →
     * UserDetailsServiceImpl），走图形验证码、失败重试计数与锁定；
     * 医疗登录页只是把「医疗登录名」翻译成 sys_user.user_name 的一个入口。
     *
     * <p>返回 token 与已认证主体声明（sysUserId / roles / medicalUserType / profileId / displayName）。
     * 这里<b>不</b>返回、也不接受任何「授权用 userId」——后端判权一律从 token 重新解析。
     */
    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/login", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject login(String userName, BigInteger userType, String password,
                            @RequestParam(name = "code", required = false) String code,
                            @RequestParam(name = "uuid", required = false) String uuid) {
        return medicalLoginService.login(userName, userType, password, code, uuid);
    }

    /** 当前登录用户的档案；身份来自 token */
    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/getInfo", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject getInfo() {
        return blockService.getInfo();
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/register", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject register(@RequestBody Info info,
                               @RequestParam(name = "code", required = false) String code) {
        return blockService.register(info, code);
    }

    /** 忘记密码：必须携带邮箱验证码（CODE-02） */
    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/forgetPassword", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject forgetPassword(String userName, BigInteger userType, String code, String password) {
        return blockService.forgetPassword(userName, userType, code, password);
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/updateInfo", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject updateInfo(@RequestBody Info info) {
        return blockService.updateInfo(info);
    }

    /**
     * 头像/图片读取接口已下线（历史上无实现且无校验，属任意文件读取风险面）。
     * 需要头像时走静态资源目录，不经过业务接口。
     */
    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/getImage", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> getImage(String imagePath) {
        return blockService.getImage(imagePath);
    }

    /** 医生名单：患者挂号时需要，登录即可读 */
    @ResponseBody
    @CrossOrigin
    @GetMapping("/getAllDoctorsName")
    public List<JSONObject> getAllDoctorsName() {
        return blockService.getAllDoctorsName();
    }

    /** 患者名单：仅医生与管理员可见，不是患者该看到的数据 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('doctor,admin')")
    @RequestMapping(path = "/getAllPatientsName", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<JSONObject> getAllPatientsName() {
        return blockService.getAllPatientsName();
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('patient,doctor')")
    @RequestMapping(path = "/createAppointment", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject createAppointment(@RequestBody Appointments appointment) {
        return blockService.createAppointment(appointment);
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/updateAppointment", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject updateAppointment(@RequestBody Appointments appointment) {
        return blockService.updateAppointment(appointment);
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('patient,doctor')")
    @RequestMapping(path = "/completeAppointment", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject completeAppointment(@RequestParam("appointmentId") BigInteger appointmentId) {
        return blockService.completeAppointment(appointmentId);
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/deleteAppointment", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject deleteAppointment(@RequestParam("appointmentId") BigInteger appointmentId) {
        return blockService.deleteAppointment(appointmentId);
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/getSickAppointment", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject getSickAppointment(@RequestParam("appointmentId") BigInteger appointmentId) {
        return blockService.getSickAppointment(appointmentId);
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/getAppointmentsList", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Object> getAppointmentsList() {
        return blockService.getAppointmentsList();
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('doctor')")
    @RequestMapping(path = "/createMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject createMedicalRecord(@RequestBody MedicalRecord medicalRecord) {
        return blockService.createMedicalRecord(medicalRecord);
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('doctor')")
    @RequestMapping(path = "/updateMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject updateMedicalRecord(@RequestBody MedicalRecord medicalRecord) {
        return blockService.updateMedicalRecord(medicalRecord);
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('doctor')")
    @RequestMapping(path = "/completeMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject completeMedicalRecord(@RequestParam("recordId") BigInteger recordId) {
        return blockService.completeMedicalRecord(recordId);
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('doctor')")
    @RequestMapping(path = "/deleteMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject deleteMedicalRecord(@RequestParam("recordId") BigInteger recordId) {
        return blockService.deleteMedicalRecord(recordId);
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/getMedicalRecordList", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<JSONObject> getMedicalRecordList() {
        return blockService.getMedicalRecordList();
    }

    @ResponseBody
    @CrossOrigin
    @RequestMapping(path = "/getMedicalRecordByIdentityNumber", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject getMedicalRecordByIdentityNumber(BigInteger recordId) {
        return blockService.getMedicalRecordByIdentityNumber(recordId);
    }

    // ------------------------------------------------------------------
    // T3：病历签名 / 存证 / 验真
    // ------------------------------------------------------------------

    /** 责任医生对已完成病历签名（COMPLETED -> SIGNED） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('doctor')")
    @PostMapping(path = "/signMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject signMedicalRecord(@RequestParam("recordId") Long recordId) {
        return blockService.signMedicalRecord(recordId);
    }

    /** 责任医生将已签名病历上链存证（SIGNED -> EVIDENCED，幂等可重试） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('doctor')")
    @PostMapping(path = "/evidenceMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject evidenceMedicalRecord(@RequestParam("recordId") Long recordId) {
        return blockService.evidenceMedicalRecord(recordId);
    }

    /** 验真：hash_match / signature_valid / chain_receipt */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('doctor,patient,admin')")
    @GetMapping(path = "/verifyMedicalRecord", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject verifyMedicalRecord(@RequestParam("recordId") Long recordId,
                                          @RequestParam(value = "versionNo", required = false) Integer versionNo) {
        return blockService.verifyMedicalRecord(recordId, versionNo);
    }

    /** T02 管理员：合约台账列表（Service 内同样做管理员校验） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping(path = "/contractRegistry/list", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject listContractRegistry() {
        return blockService.listContractRegistry();
    }

    /** T02 管理员：当前写入合约信息 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping(path = "/contractRegistry/activeWrite", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject getActiveWriteContract() {
        return blockService.getActiveWriteContract();
    }

    /** #127 T09 管理员：存量 EVIDENCED 三摞只读体检（Service 内同样做管理员校验） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping(path = "/admin/evidenceHealth", produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject checkEvidenceHealth(@RequestParam(value = "category", required = false) String category,
                                          @RequestParam(value = "pageNum", required = false) Integer pageNum,
                                          @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return blockService.checkEvidenceHealth(category, pageNum, pageSize);
    }

    /** #127 T09 管理员：仅缺回执记录原交易补登（只写回原交易哈希，绝不发新交易） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/admin/evidenceHealth/backfillReceipt", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject backfillEvidenceReceipt(@RequestParam("evidenceId") Long evidenceId,
                                              @RequestParam(value = "reason", required = false) String reason) {
        return blockService.backfillEvidenceOriginalReceipt(evidenceId, reason);
    }

    /** #130 管理员：切换当前写入合约（Service 内同样做管理员校验与事务切换） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/contractRegistry/switch", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject switchContractRegistry(@RequestParam("contractId") Long contractId) {
        return blockService.switchContractWriteTarget(contractId);
    }

    /** #130 管理员：一键回滚当前写入合约到 V1 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/contractRegistry/rollbackV1", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject rollbackContractRegistryToV1() {
        return blockService.rollbackContractWriteToV1();
    }

    /** #130 管理员：ANCHOR_INVALID 逐条确认重锚定到当前写入合约并归档原锚定历史 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/admin/evidenceHealth/reanchor", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject reanchorEvidence(@RequestParam("evidenceId") Long evidenceId,
                                       @RequestParam(value = "reason", required = false) String reason) {
        return blockService.reanchorEvidenceToCurrentWrite(evidenceId, reason);
    }

    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('doctor,admin')")
    @RequestMapping(path = "/getPatientsList", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<JSONObject> getPatientsList() {
        return blockService.getPatientsList();
    }

    /** 链上元数据：仅登录用户可见 */
    @GetMapping("/blockchainInfo")
    public ResponseEntity<Map<String, Object>> getBlockchainInfo() {
        return ResponseEntity.ok(blockService.getBlockchainInfo());
    }

    @GetMapping("/getAll")
    public ResponseEntity<Map<String, Object>> getAll() {
        return ResponseEntity.ok(blockService.getAll());
    }

    // ------------------------------------------------------------------
    // 机构字典（T2）：医院/科室有稳定 ID，业务写入只认 ID + 名称快照
    // ------------------------------------------------------------------

    /** 医院字典：登录即可读（挂号/病历展示需要） */
    @ResponseBody
    @CrossOrigin
    @GetMapping("/hospitals")
    public List<JSONObject> getHospitals() {
        return blockService.getHospitals();
    }

    /** 科室字典：可按医院过滤 */
    @ResponseBody
    @CrossOrigin
    @GetMapping("/departments")
    public List<JSONObject> getDepartments(@RequestParam(name = "hospitalId", required = false) Long hospitalId) {
        return blockService.getDepartments(hospitalId);
    }

    /** 门诊诊断常用词典（med_diagnosis 启用项；下拉辅助输入，仍允许手写） */
    @ResponseBody
    @CrossOrigin
    @GetMapping("/diagnoses")
    public List<JSONObject> getDiagnosisDictionary() {
        return blockService.getDiagnosisDictionary();
    }

    /** 维护医院字典：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/createHospital", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject createHospital(@RequestBody Hospital hospital) {
        return blockService.createHospital(hospital);
    }

    /** 维护科室字典：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/createDepartment", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject createDepartment(@RequestBody Department department) {
        return blockService.createDepartment(department);
    }

    /** 管理台医院字典：含停用项（患者端 /hospitals 只出启用项）：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping("/hospitalsForAdmin")
    public List<JSONObject> getHospitalsForAdmin() {
        return blockService.getHospitalsForAdmin();
    }

    /** 管理台科室字典：含停用项（患者端 /departments 只出启用项）：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping("/departmentsForAdmin")
    public List<JSONObject> getDepartmentsForAdmin(@RequestParam(name = "hospitalId", required = false) Long hospitalId) {
        return blockService.getDepartmentsForAdmin(hospitalId);
    }

    /** 编辑医院（改名/编码/排序）：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/updateHospital", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject updateHospital(@RequestBody Hospital hospital) {
        return blockService.updateHospital(hospital);
    }

    /** 编辑科室（改名/编码/排序）：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/updateDepartment", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject updateDepartment(@RequestBody Department department) {
        return blockService.updateDepartment(department);
    }

    /** 启用/停用医院（status 0 启用 1 停用，重复调用幂等）：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/changeHospitalStatus", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject changeHospitalStatus(@RequestParam("hospitalId") Long hospitalId,
                                           @RequestParam("status") String status) {
        return blockService.changeHospitalStatus(hospitalId, status);
    }

    /** 启用/停用科室（status 0 启用 1 停用，重复调用幂等）：仅管理员 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @RequestMapping(path = "/changeDepartmentStatus", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject changeDepartmentStatus(@RequestParam("departmentId") Long departmentId,
                                             @RequestParam("status") String status) {
        return blockService.changeDepartmentStatus(departmentId, status);
    }

    // ------------------------------------------------------------------
    // 记录授权（T2 3.1）：默认按治疗关系放行，单条记录可另行授权/撤销
    // ------------------------------------------------------------------

    /** 患者为某份病历授权医生查看 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('patient')")
    @RequestMapping(path = "/authorizeMedicalRecord", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject authorizeMedicalRecord(@RequestParam("recordId") Long recordId,
                                            @RequestParam("doctorId") Long doctorId,
                                            @RequestParam(name = "expiresInHours", required = false) Integer expiresInHours,
                                            @RequestParam(name = "reason", required = false) String reason) {
        return blockService.authorizeMedicalRecord(recordId, doctorId, expiresInHours, reason);
    }

    /** 患者撤销某位医生对某份病历的授权 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('patient')")
    @RequestMapping(path = "/revokeMedicalRecordAuthorization", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    public JSONObject revokeMedicalRecordAuthorization(@RequestParam("recordId") Long recordId,
                                                      @RequestParam("doctorId") Long doctorId) {
        return blockService.revokeMedicalRecordAuthorization(recordId, doctorId);
    }

    /** 某份病历的授权列表：患者本人或主治医生可见 */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('patient,doctor')")
    @GetMapping("/getMedicalRecordAuthorizations")
    public List<JSONObject> getMedicalRecordAuthorizations(@RequestParam("recordId") Long recordId) {
        return blockService.getMedicalRecordAuthorizations(recordId);
    }

    // ------------------------------------------------------------------
    // T7：管理员病历元数据视图（不含正文，破窗保持关闭）
    // ------------------------------------------------------------------

    /**
     * 管理员病历元数据列表：只出元数据（ID/状态/版本/哈希/存证回执/时间）。
     *
     * <p>响应体刻意不含 registrationInfo / pastMedicalHistory / currentMedicalHistory 与患者姓名；
     * 管理员查看病历正文仍需走治疗关系或显式授权，破窗不在这里打开。
     */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping("/admin/medicalRecordMetadata")
    public List<JSONObject> getMedicalRecordMetadataForAdmin() {
        return blockService.getMedicalRecordMetadataForAdmin();
    }

    /**
     * 审计日志查询（T8）：按动作 / 操作者 / 时间范围过滤并分页。
     *
     * <p>只暴露已经脱敏的结构化字段（actor 形如「王*」、resource 只含业务 ID），
     * 不返回病历正文、明文密码或验证码。
     */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping("/admin/auditLogs")
    public Map<String, Object> getAuditLogs(@RequestParam(value = "action", required = false) String action,
                                            @RequestParam(value = "actor", required = false) String actor,
                                            @RequestParam(value = "from", required = false) Long from,
                                            @RequestParam(value = "to", required = false) Long to,
                                            @RequestParam(value = "pageNum", required = false) Integer pageNum,
                                            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return blockService.getAuditLogs(action, actor, from, to, pageNum, pageSize);
    }

    /**
     * 本人相关审计记录（患者/医生）：仅返回脱敏字段，不含病历正文。
     */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('patient,doctor')")
    @GetMapping("/my/auditLogs")
    public Map<String, Object> getMyAuditLogs(@RequestParam(value = "action", required = false) String action,
                                              @RequestParam(value = "from", required = false) Long from,
                                              @RequestParam(value = "to", required = false) Long to,
                                              @RequestParam(value = "pageNum", required = false) Integer pageNum,
                                              @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return blockService.getMyAuditLogs(action, from, to, pageNum, pageSize);
    }

    /**
     * 运营汇总（T9）：存证统计 + 用户/挂号/病历分布。
     *
     * <p>链不可用时返回 200 且 {@code available=false}，由页面展示降级提示，不抛 500。
     */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasRole('admin')")
    @GetMapping("/admin/evidenceSummary")
    public Map<String, Object> getEvidenceSummary() {
        return blockService.getEvidenceSummary();
    }

    /** 某份病历的版本轨迹：患者本人或主治医生可见（不含快照正文） */
    @ResponseBody
    @CrossOrigin
    @PreAuthorize("@ss.hasAnyRoles('patient,doctor')")
    @GetMapping("/getMedicalRecordVersions")
    public List<JSONObject> getMedicalRecordVersions(@RequestParam("recordId") Long recordId) {
        return blockService.getMedicalRecordVersions(recordId);
    }
}
