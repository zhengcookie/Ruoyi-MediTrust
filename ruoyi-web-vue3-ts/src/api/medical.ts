import server from "@/utils/request";

// 接口定义
export interface UserDetail {
  id: number;
  name: string;
  gender: string;
  age: number;
  userType: number;
  email: string;
  avatar: string;
  /** 医疗角色：patient / doctor / admin（后端 /getInfo 返回，用于前端分流与守卫） */
  medicalRole?: string;
}

export interface UserUpdateParams {
  userId: number;
  name: string;
  gender: string;
  age: number;
  email: string;
  avatar: string;
}

export interface AppointmentDetail {
  appointmentId: number;
  patientId: number;
  doctorId: number;
  hospitalId?: number;
  departmentId?: number;
  patientName: string;
  doctorName: string;
  hospitalName: string;
  department: string;
  remark: string;
  status: string;
  createTime: number;
  isCompleted: boolean;
}

export interface MedicalDiagnosisItem {
  diagnosisName: string;
  diagnosisCode?: string | null;
  primary?: boolean;
}

export interface MedicalRecordDetail {
  recordId: number;
  patientId: number;
  doctorId: number;
  hospitalId?: number;
  departmentId?: number;
  appointmentId?: number;
  patientName: string;
  doctorName: string;
  hospitalName: string;
  department: string;
  registrationInfo: string;
  pastMedicalHistory: string;
  currentMedicalHistory: string;
  diagnoses?: MedicalDiagnosisItem[] | null;
  templateVersion?: string | null;
  canonicalVersion?: number;
  status: string;
  versionNo: number;
  contentHash?: string;
  createTime: number;
  isFilled: boolean;
  /** 后端计算：只有主治医生本人且病历仍是草稿时为 true；被授权只读病历为 false */
  canEdit?: boolean;
}

export interface HospitalItem {
  /** 后端字段名为 hospitalId（字典主键），与 DepartmentItem.departmentId 对称 */
  hospitalId: number;
  hospitalName: string;
  hospitalCode?: string;
  status?: string;
}

export interface DepartmentItem {
  departmentId: number;
  hospitalId: number;
  departmentName: string;
  departmentCode?: string;
  status?: string;
}

export interface MedicalRecordAuthorizationItem {
  id: number;
  recordId: number;
  patientId: number;
  doctorId: number;
  doctorName?: string;
  status: string;
  reason?: string;
  grantedAt: number;
  expiresAt?: number;
}

export interface MedicalRecordVersionItem {
  id: number;
  recordId: number;
  versionNo: number;
  changeType: string;
  contentHash?: string;
  canonicalVersion?: number;
  /** 该版本快照的模板版本；旧 v1 版本为 null */
  templateVersion?: string | null;
  createdBy?: string;
  createdAt: number;
}

/** P1：门诊诊断词典（med_diagnosis，ICD-10 子集） */
export interface DiagnosisDictionaryItem {
  diagnosisName: string;
  diagnosisCode?: string | null;
  sort?: number;
}

export interface StatisticsInfo {
  patient: number;
  appointment: number;
  medicalRecord: number;
}

export interface BlockchainInfo {
  blockNumber: number;
  transactionCount: number;
}

// 用户管理API
// 发送验证码
export function sendCode(email: string) {
  return server.request({
    url: "/sendCode",
    method: "post",
    data: { email },
  });
}

// 用户注册
export function register(name: string, gender: string, age: number, password: string, userType: number, email: string, code: string) {
  return server.request({
    url: "/register",
    method: "post",
    headers: {
      // 设置标志，告诉拦截器这是登录相关请求，不应该进行会话检查
      isLogin: true,
    },
    // 验证码由服务端校验，走 query 参数与后端 @RequestParam 对齐
    params: { code },
    data: {
      name,
      gender,
      age,
      userType,
      password,
      email,
    },
  });
}

/** 登录响应：identity 声明全部是服务端已认证主体的投影，判权仍靠 token */
export interface MedicalLoginResult {
  code?: number;
  msg?: string;
  /** 会话令牌：唯一可信的判权凭据来源 */
  token?: string;
  /** 认证主体（sys_user）标识，仅用于前端展示/缓存 */
  sysUserId?: number;
  username?: string;
  roles?: string[];
  /** 医疗档案标识（当前等于 sysUserId，保留字段以便前端按档案维度取数） */
  profileId?: number;
  /** 医疗角色：patient / doctor / admin */
  medicalUserType?: string;
  medicalRole?: string;
  displayName?: string;
  /** 兼容字段：旧的医疗档案编号（info id），只用于旧页面对照，不参与判权 */
  legacyMedicalUserId?: number;
}

// 用户登录：图形验证码随请求提交（sys.account.captchaEnabled=true 时后端强制校验）
export function login(userName: string, userType: number, password: string, code?: string, uuid?: string) {
  return server.requestT<MedicalLoginResult>({
    url: "/login",
    method: "post",
    headers: {
      // 设置标志，告诉拦截器这是登录请求，不应该进行会话检查
      isLogin: true,
    },
    params: { userName, userType, password, code, uuid },
  });
}

// 忘记密码
export function forgetPassword(userName: string, userType: number, code: string, password: string) {
  return server.request({
    url: `/forgetPassword?userName=${userName}&userType=${userType}&code=${encodeURIComponent(code)}&password=${encodeURIComponent(password)}`,
    method: "post",
    headers: {
      // 设置标志，告诉拦截器这是登录相关请求，不应该进行会话检查
      isLogin: true,
    },
  });
}

// 获取当前登录用户信息（身份由后端 token 解析，不再传 userId）
export function getUserDetails() {
  return server.requestT<UserDetail>({
    url: "/getInfo",
    method: "get",
  });
}

// 更新用户信息
export function updateInfo(params: UserUpdateParams) {
  return server.request({
    url: "/updateInfo",
    method: "post",
    data: {
      id: params.userId,
      name: params.name,
      gender: params.gender,
      age: params.age,
      email: params.email,
      avatar: params.avatar,
    },
  });
}

// 获取所有患者
export function getAllPatients() {
  return server.requestT<Array<{ userId: number; name: string; gender: string; age: number; email: string }>>({
    url: "/getPatientsList",
    method: "get",
  });
}

// 获取所有医生姓名
export interface DoctorInfo {
  doctorId: number;
  doctorName: string;
}
// 获取所有病人姓名
export interface PatientInfo {
  doctorId: number;
  doctorName: string;
}

export function getAllDoctorsName() {
  return server.requestT<DoctorInfo[]>({
    url: "/getAllDoctorsName",
    method: "get",
  });
}

export function getAllPatientsName() {
  return server.requestT<PatientInfo[]>({
    url: "/getAllPatientsName",
    method: "get",
  });
}

// 预约管理API
// 创建预约
export interface CreateAppointmentParams {
  /** 医生稳定 ID（优先生效；仅传姓名时后端按唯一姓名解析） */
  doctorId?: number;
  doctorName: string;
  /** 医院/科室字典 ID；不传则后端按名称解析或自动建档 */
  hospitalId?: number;
  hospitalName: string;
  departmentId?: number;
  department: string;
  remark?: string;
  createdAt: number;
}

export function createAppointment(params: CreateAppointmentParams) {
  return server.request({
    url: "/createAppointment",
    method: "post",
    data: params,
  });
}

// 完成预约
export function completeAppointment(appointmentId: number) {
  return server.request({
    url: `/completeAppointment?appointmentId=${appointmentId}`,
    method: "post",
  });
}

// 更新预约
export function updateAppointment(id: number, hospitalName: string, department: string, remark: string, createdAt: number) {
  return server.request({
    url: "/updateAppointment",
    method: "post",
    data: {
      id,
      hospitalName,
      department,
      remark,
      createdAt,
    },
  });
}

// 获取预约详情
export function getSickAppointment(appointmentId: number) {
  return server.requestT<AppointmentDetail>({
    url: "/getSickAppointment",
    method: "get",
    params: { appointmentId },
  });
}

// 获取用户关联的所有预约
export function getAppointmentsList() {
  return server.requestT<AppointmentDetail[]>({
    url: "/getAppointmentsList",
    method: "get",
  });
}

// 删除预约
export function deleteAppointment(appointmentId: number) {
  return server.request({
    url: "/deleteAppointment",
    method: "post",
    params: { appointmentId },
  });
}

// 病历管理API
// 创建病历
/**
 * 创建病历：归属与机构快照一律由后端从预约记录读取，
 * 前端只提交「哪一次预约」与临床内容，避免伪造患者/医生。
 */
export function createMedicalRecord(
  appointmentId: number,
  registrationInfo: string,
  pastMedicalHistory: string,
  currentMedicalHistory: string,
  diagnoses?: MedicalDiagnosisItem[]
) {
  return server.request({
    url: "/createMedicalRecord",
    method: "post",
    data: {
      appointmentId,
      registrationInfo,
      pastMedicalHistory,
      currentMedicalHistory,
      ...(diagnoses !== undefined ? { diagnoses } : {}),
    },
  });
}

// 完成病历填写
export function completeMedicalRecord(recordId: number) {
  return server.request({
    url: "/completeMedicalRecord",
    method: "post",
    params: { recordId },
  });
}

// 更新病历
export function updateMedicalRecord(
  id: number,
  hospitalName: string,
  department: string,
  registrationInfo: string,
  pastMedicalHistory: string,
  currentMedicalHistory: string,
  createdAt: number,
  diagnoses?: MedicalDiagnosisItem[]
) {
  return server.request({
    url: "/updateMedicalRecord",
    method: "post",
    data: {
      id,
      hospitalName,
      department,
      registrationInfo,
      pastMedicalHistory,
      currentMedicalHistory,
      createdAt,
      ...(diagnoses !== undefined ? { diagnoses } : {}),
    },
  });
}

// 删除病历
export function deleteMedicalRecord(recordId: number) {
  return server.request({
    url: "/deleteMedicalRecord",
    method: "post",
    params: { recordId },
  });
}

// 获取病历详情
export function getMedicalRecordByIdentityNumber(recordId: number) {
  return server.requestT<MedicalRecordDetail>({
    url: `/getMedicalRecordByIdentityNumber?recordId=${recordId}`,
    method: "get",
  });
}

// 获取用户关联的所有病历
export function getMedicalRecordList() {
  return server.requestT<MedicalRecordDetail[]>({
    url: "/getMedicalRecordList",
    method: "get",
  });
}

// 系统统计API
// 获取区块链信息
export function getBlockchainInfo() {
  return server.requestT<BlockchainInfo>({
    url: "/blockchainInfo",
    method: "get",
  });
}

// 获取用户所有信息统计
export function getUserStatistics() {
  return server.requestT<StatisticsInfo>({
    url: "/getAll",
    method: "get",
  });
}

// 医院 / 科室字典
export function getHospitals() {
  return server.requestT<HospitalItem[]>({
    url: "/hospitals",
    method: "get",
  });
}

export function getDepartments(hospitalId?: number) {
  return server.requestT<DepartmentItem[]>({
    url: "/departments",
    method: "get",
    params: hospitalId ? { hospitalId } : {},
  });
}

export function createHospital(hospitalName: string) {
  return server.request({
    url: "/createHospital",
    method: "post",
    data: { hospitalName },
  });
}

export function createDepartment(hospitalId: number, departmentName: string) {
  return server.request({
    url: "/createDepartment",
    method: "post",
    data: { hospitalId, departmentName },
  });
}

// 机构字典维护（管理台，T5）：含停用项；患者端 getHospitals/getDepartments 只出启用项
export interface HospitalAdminItem {
  hospitalId: number;
  hospitalName: string;
  hospitalCode?: string;
  status?: string;
  sortNo?: number;
}

export interface DepartmentAdminItem {
  departmentId: number;
  hospitalId: number;
  departmentName: string;
  departmentCode?: string;
  status?: string;
  sortNo?: number;
}

export function getHospitalsForAdmin() {
  return server.requestT<HospitalAdminItem[]>({
    url: "/hospitalsForAdmin",
    method: "get",
  });
}

export function getDepartmentsForAdmin(hospitalId?: number) {
  return server.requestT<DepartmentAdminItem[]>({
    url: "/departmentsForAdmin",
    method: "get",
    params: hospitalId ? { hospitalId } : {},
  });
}

/** 后端是 @RequestBody，走 JSON body */
export function updateHospital(payload: { id: number; hospitalName?: string; hospitalCode?: string; sortNo?: number }) {
  return server.request({
    url: "/updateHospital",
    method: "post",
    data: payload,
  });
}

/** 后端是 @RequestBody，走 JSON body */
export function updateDepartment(payload: { id: number; departmentName?: string; departmentCode?: string; sortNo?: number }) {
  return server.request({
    url: "/updateDepartment",
    method: "post",
    data: payload,
  });
}

/** 后端是 @RequestParam，必须走 query 而非 JSON body */
export function changeHospitalStatus(hospitalId: number, status: string) {
  return server.request({
    url: "/changeHospitalStatus",
    method: "post",
    params: { hospitalId, status },
  });
}

/** 后端是 @RequestParam，必须走 query 而非 JSON body */
export function changeDepartmentStatus(departmentId: number, status: string) {
  return server.request({
    url: "/changeDepartmentStatus",
    method: "post",
    params: { departmentId, status },
  });
}

// 病历显式授权（患者授予医生查阅权，可设有效期）
export function authorizeMedicalRecord(recordId: number, doctorId: number, expiresInHours?: number, reason?: string) {
  return server.request({
    url: "/authorizeMedicalRecord",
    method: "post",
    // 后端是 @RequestParam，必须走 query 而非 JSON body
    params: { recordId, doctorId, expiresInHours, reason },
  });
}

export function revokeMedicalRecordAuthorization(recordId: number, doctorId: number) {
  return server.request({
    url: "/revokeMedicalRecordAuthorization",
    method: "post",
    params: { recordId, doctorId },
  });
}

export function getMedicalRecordAuthorizations(recordId: number) {
  return server.requestT<MedicalRecordAuthorizationItem[]>({
    url: "/getMedicalRecordAuthorizations",
    method: "get",
    params: { recordId },
  });
}

/** P1：诊断下拉候选；仅作输入辅助，医生仍可手写名称/编码 */
export function getDiagnosisDictionary() {
  return server.requestT<DiagnosisDictionaryItem[]>({
    url: "/diagnoses",
    method: "get",
  });
}

export function getMedicalRecordVersions(recordId: number) {
  return server.requestT<MedicalRecordVersionItem[]>({
    url: "/getMedicalRecordVersions",
    method: "get",
    params: { recordId },
  });
}

// ==================== T3：签名 / 存证 / 验真 ====================

export interface MedicalVerifyResult {
  code?: number;
  msg?: string;
  recordId?: number;
  versionNo?: number;
  canonicalVersion?: number;
  templateVersion?: string | null;
  status?: string;
  contentHash?: string;
  recomputedHash?: string;
  hashMatch?: boolean;
  signerPubKey?: string;
  signerPubKeyFixed?: boolean;
  signatureValid?: boolean;
  chainReceipt?: boolean;
  pubKeyChainMatch?: boolean;
  txReceiptVerified?: boolean;
  txHash?: string;
  blockNumber?: string;
  contractAddress?: string;
  evidenceTime?: number;
  evidenceStatus?: string;
  failReason?: string;
  /** Independent outcome computed by the backend strict verifier. */
  verificationStatus?: "TRUSTED" | "MISMATCH" | "CHAIN_UNAVAILABLE";
  /** Stable machine-readable reasons for a non-trusted outcome. */
  reasonCodes?: string[];
  /** Present when a chain query failed; never sufficient on its own to claim tampering. */
  chainError?: string | null;
  chainEvidenceTime?: number;
  chainContractAddress?: string;
  chainStatus?: string;
  anchorContractAddress?: string;
  groupId?: number;
  trusted?: boolean;
}

export interface MedicalEvidenceResult {
  code?: number;
  msg?: string;
  recordId?: number;
  versionNo?: number;
  status?: string;
  contentHash?: string;
  signature?: string;
  txHash?: string;
  blockNumber?: string;
  contractAddress?: string;
  evidenceTime?: number;
  evidenceStatus?: string;
  /** 仅存证接口返回：命中既有存证时 true，表示没有重复上链 */
  idempotent?: boolean;
}

// 签署：COMPLETED -> SIGNED，由责任医生本人发起
export function signMedicalRecord(recordId: number) {
  return server.requestT<MedicalEvidenceResult>({
    url: "/signMedicalRecord",
    method: "post",
    params: { recordId },
  });
}

// 存证：SIGNED -> EVIDENCED，幂等可重试
export function evidenceMedicalRecord(recordId: number) {
  return server.requestT<MedicalEvidenceResult>({
    url: "/evidenceMedicalRecord",
    method: "post",
    params: { recordId },
  });
}

// ==================== T7：管理员病历元数据（不含正文） ====================

export interface MedicalRecordMetadataItem {
  recordId: number;
  patientId: number;
  doctorId: number;
  hospitalId?: number;
  departmentId?: number;
  appointmentId?: number;
  status: string;
  versionNo: number;
  contentHash?: string;
  evidenceStatus?: string;
  txHash?: string;
  blockNumber?: string;
  evidenceTime?: number;
  createTime?: number;
  updateTime?: number;
}

/** 管理员病历元数据：后端只返元数据，响应体不含病历正文与患者姓名 */
export function getMedicalRecordMetadata() {
  return server.requestT<MedicalRecordMetadataItem[]>({
    url: "/admin/medicalRecordMetadata",
    method: "get",
  });
}

// ==================== T8：审计日志查询（管理员） ====================

export interface AuditLogItem {
  id: number;
  action: string;
  actor: string;
  role?: string;
  resource?: string;
  operation?: string;
  result: string;
  createTime?: number;
}

export interface AuditLogPage {
  code: number;
  total: number;
  pageNum: number;
  pageSize: number;
  rows: AuditLogItem[];
}

export interface AuditLogQuery {
  action?: string;
  actor?: string;
  from?: number;
  to?: number;
  pageNum?: number;
  pageSize?: number;
}

/** 审计日志查询：后端全部走 @RequestParam，必须放 query */
export function getAuditLogs(query: AuditLogQuery) {
  return server.requestT<AuditLogPage>({
    url: "/admin/auditLogs",
    method: "get",
    params: query,
  });
}

export function getMyAuditLogs(query: Omit<AuditLogQuery, "actor">) {
  return server.requestT<AuditLogPage>({
    url: "/my/auditLogs",
    method: "get",
    params: query,
  });
}

// ==================== T9：运营汇总（管理员） ====================

export interface EvidenceSummary {
  code: number;
  available: boolean;
  evidence: {
    pending: number;
    evidenced: number;
    failed: number;
    total: number;
    /** EVIDENCED / (EVIDENCED + FAILED)，百分数，保留两位小数；FAILED 不计入成功率 */
    successRate: number;
    latestEvidenceTime?: number;
  };
  operations: {
    users: { patient: number; doctor: number; admin: number };
    appointmentStatus: Record<string, number>;
    medicalRecordStatus: Record<string, number>;
  };
}

/** 运营汇总：存证统计 + 用户/挂号/病历分布；链不可用时 available=false 而非 500 */
export function getEvidenceSummary() {
  return server.requestT<EvidenceSummary>({
    url: "/admin/evidenceSummary",
    method: "get",
  });
}

// 验真：返回 hashMatch / signatureValid / chainReceipt 三项独立结论
export function verifyMedicalRecord(recordId: number, versionNo?: number) {
  return server.requestT<MedicalVerifyResult>({
    url: "/verifyMedicalRecord",
    method: "get",
    params: versionNo == null ? { recordId } : { recordId, versionNo },
  });
}

// ==================== #127 T09：历史已存证三摞体检与原交易补登（仅管理员） ====================

export type EvidenceHealthCategory = "HEALTHY" | "MISSING_RECEIPT_ONLY" | "ANCHOR_INVALID" | "CHAIN_UNAVAILABLE";

export interface EvidenceHealthItem {
  evidenceId: number;
  id: number;
  recordId: number;
  versionNo: number;
  contentHash?: string;
  txHash?: string;
  blockNumber?: string;
  anchorContractAddress?: string;
  groupId?: number;
  category: EvidenceHealthCategory;
  repairable: boolean;
  reasonCodes: string[];
  strictVerificationStatus?: string;
  chainReceipt?: boolean;
  txReceiptVerified?: boolean;
  pubKeyChainMatch?: boolean;
  localFactsClean?: boolean;
  reanchorable?: boolean;
}

export interface EvidenceHealthSummary {
  HEALTHY: number;
  MISSING_RECEIPT_ONLY: number;
  ANCHOR_INVALID: number;
  CHAIN_UNAVAILABLE?: number;
  totalEvidenced: number;
}

export interface EvidenceHealthPage {
  code: number;
  msg?: string;
  summary: EvidenceHealthSummary;
  total: number;
  pageNum: number;
  pageSize: number;
  rows: EvidenceHealthItem[];
}

export interface EvidenceHealthQuery {
  category?: EvidenceHealthCategory | "";
  pageNum?: number;
  pageSize?: number;
}

/** 管理员三摞只读体检：不发送任何链上写交易 */
export function getEvidenceHealth(query: EvidenceHealthQuery = {}) {
  return server.requestT<EvidenceHealthPage>({
    url: "/admin/evidenceHealth",
    method: "get",
    params: query,
  });
}

export interface BackfillReceiptResult {
  code: number;
  msg?: string;
  evidenceId?: number;
  recordId?: number;
  versionNo?: number;
  txHash?: string;
  blockNumber?: string;
  category?: EvidenceHealthCategory;
  repaired?: boolean;
  alreadyFilled?: boolean;
  trusted?: boolean;
}

/** 管理员确认后对仅缺回执记录补登链上原交易哈希（绝不发新交易） */
export function backfillEvidenceReceipt(evidenceId: number, reason?: string) {
  return server.requestT<BackfillReceiptResult>({
    url: "/admin/evidenceHealth/backfillReceipt",
    method: "post",
    params: { evidenceId, reason: reason || undefined },
  });
}

// ==================== #130：合约写入目标切换/回滚与 ANCHOR_INVALID 重锚定（仅管理员） ====================

export interface ContractRegistryItem {
  id: number;
  contractName?: string;
  contractVersion?: string;
  contractAddress?: string;
  groupId?: number;
  role?: string;
  remark?: string;
}

export interface ContractRegistryListResult {
  code: number;
  msg?: string;
  contracts?: ContractRegistryItem[];
}

export interface ActiveWriteContractResult {
  code: number;
  msg?: string;
  groupId?: number;
  activeWrite?: ContractRegistryItem | null;
}

export interface ContractSwitchResult {
  code: number;
  msg?: string;
  contractId?: number;
  groupId?: number;
  contractVersion?: string;
}

export interface ReanchorEvidenceResult {
  code: number;
  msg?: string;
  evidenceId?: number;
  reanchored?: boolean;
  trusted?: boolean;
  requireResign?: boolean;
  category?: string;
  reasonCodes?: string[];
  anchorContractAddress?: string;
  txHash?: string;
  blockNumber?: string;
}

export function getContractRegistryList() {
  return server.requestT<ContractRegistryListResult>({
    url: "/contractRegistry/list",
    method: "get",
  });
}

export function getActiveWriteContract() {
  return server.requestT<ActiveWriteContractResult>({
    url: "/contractRegistry/activeWrite",
    method: "get",
  });
}

export function switchContractWriteTarget(contractId: number) {
  return server.requestT<ContractSwitchResult>({
    url: "/contractRegistry/switch",
    method: "post",
    params: { contractId },
  });
}

export function rollbackContractWriteToV1() {
  return server.requestT<ContractSwitchResult>({
    url: "/contractRegistry/rollbackV1",
    method: "post",
  });
}

/** 管理员逐条确认后对 ANCHOR_INVALID 证据重锚定到当前写入合约并归档旧锚定凭据 */
export function reanchorEvidence(evidenceId: number, reason?: string) {
  return server.requestT<ReanchorEvidenceResult>({
    url: "/admin/evidenceHealth/reanchor",
    method: "post",
    params: { evidenceId, reason: reason || undefined },
  });
}
