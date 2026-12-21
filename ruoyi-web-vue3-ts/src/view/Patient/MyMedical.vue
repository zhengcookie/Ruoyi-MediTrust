<template>
  <div class="my-medical">
    <h2 class="page-title">我的病历</h2>
    <div class="search-section">
      <el-input v-model="searchText" placeholder="请输入病历ID" />
      <el-button type="primary" class="search-btn" @click="handleSearch">搜索病历</el-button>
    </div>
    <el-table :data="medicalRecords" border style="width: 100%">
      <el-table-column prop="recordId" label="病历ID" width="120" />
      <el-table-column prop="patientName" label="患者姓名" width="120" />
      <el-table-column prop="hospitalName" label="医院名称" width="180" />
      <el-table-column prop="department" label="科室" width="120" />
      <el-table-column prop="doctorName" label="医生姓名" width="120" />
      <el-table-column prop="isFilled" label="状态" width="100">
        <template #default="scope">
          <el-tag :type="scope.row.isFilled ? 'success' : 'info'">
            {{ scope.row.isFilled ? "已完成" : "未完成" }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="可信状态" width="160">
        <template #default="scope">
          <el-tag :type="trustTagType(scope.row)" size="small">{{ statusText(scope.row) }}</el-tag>
          <div class="evidence-text">{{ evidenceText(scope.row) }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="180" />
      <el-table-column label="操作" width="300">
        <template #default="scope">
          <el-button type="primary" size="small" @click="viewRecord(scope.row)">查看</el-button>
          <el-button size="small" @click="handleVerify(scope.row)">验真</el-button>
          <el-button size="small" @click="openAuthorization(scope.row)">授权管理</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div class="pagination">
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :page-sizes="[10, 20, 30, 50]"
        :total="total"
        layout="total, sizes, prev, pager, next"
        @size-change="handleSizeChange"
        @current-change="handleCurrentChange"
      />
    </div>

    <el-divider content-position="left">我的授权与访问审计</el-divider>
    <div class="audit-toolbar">
      <el-select v-model="auditQuery.action" clearable placeholder="动作筛选" style="width: 220px">
        <el-option label="ACCESS_DENIED" value="ACCESS_DENIED" />
        <el-option label="SENSITIVE_VIEW" value="SENSITIVE_VIEW" />
        <el-option label="AUTHORIZATION_CHANGE" value="AUTHORIZATION_CHANGE" />
        <el-option label="RECORD_WRITE" value="RECORD_WRITE" />
        <el-option label="APPOINTMENT_STATUS" value="APPOINTMENT_STATUS" />
      </el-select>
      <el-button type="primary" :loading="auditLoading" @click="loadMyAuditLogs">查询</el-button>
    </div>
    <el-table v-loading="auditLoading" :data="auditRows" border size="small" style="width: 100%">
      <el-table-column prop="createdAt" label="时间" width="180">
        <template #default="scope">{{ formatDateTime(scope.row.createdAt) }}</template>
      </el-table-column>
      <el-table-column prop="action" label="动作" width="170" />
      <el-table-column prop="actor" label="操作者(脱敏)" width="120" />
      <el-table-column prop="role" label="角色" width="100" />
      <el-table-column prop="resource" label="资源" min-width="160" show-overflow-tooltip />
      <el-table-column prop="operation" label="操作" width="120" />
      <el-table-column prop="result" label="结果" width="100" />
    </el-table>
    <div class="pagination">
      <el-pagination
        v-model:current-page="auditQuery.pageNum"
        v-model:page-size="auditQuery.pageSize"
        :page-sizes="[10, 20, 50]"
        :total="auditTotal"
        layout="total, sizes, prev, pager, next"
        @size-change="loadMyAuditLogs"
        @current-change="loadMyAuditLogs"
      />
    </div>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="60%">
      <el-descriptions :column="2" border>
        <el-descriptions-item label="病历编号">
          <el-input v-model="selectedRecord.recordId" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="患者姓名">
          <el-input v-model="selectedRecord.patientName" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="医院名称">
          <el-input v-model="selectedRecord.hospitalName" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="科室">
          <el-input v-model="selectedRecord.department" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="医生姓名">
          <el-input v-model="selectedRecord.doctorName" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="挂号信息">
          <el-input v-model="selectedRecord.registrationInfo" type="textarea" :rows="2" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="既往病史">
          <el-input v-model="selectedRecord.pastMedicalHistory" type="textarea" :rows="3" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="现病史">
          <el-input v-model="selectedRecord.currentMedicalHistory" type="textarea" :rows="3" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="状态">{{ selectedRecord.isFilled ? "已完成" : "未完成" }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="dialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="verifyDialogVisible" title="病历验真结果" width="60%">
      <template v-if="verifyResult">
        <el-alert
          :title="verifyResult.trusted ? '三项校验全部通过，病历可信' : verifyResult.chainError ? '链上服务不可用，无法完成链上回执校验' : '存在未通过的校验项，请核对'"
          :type="verifyResult.trusted ? 'success' : 'warning'"
          :closable="false"
          show-icon
        />
        <el-alert
          v-if="verifyResult.chainError"
          :title="'链上服务不可用，无法查询回执：' + verifyResult.chainError"
          type="error"
          :closable="false"
          show-icon
          style="margin-top: 8px"
        />
        <el-descriptions :column="1" border style="margin-top: 16px">
          <el-descriptions-item label="canonical 版本">{{ verifyResult.canonicalVersion ?? "—" }}{{ (verifyResult.canonicalVersion ?? 1) <= 1 ? "（旧版 v1）" : "（v2）" }}</el-descriptions-item>
          <el-descriptions-item label="模板版本">{{ verifyResult.templateVersion || ((verifyResult.canonicalVersion ?? 1) <= 1 ? "旧版病历，无结构化诊断字段" : "—") }}</el-descriptions-item>
          <el-descriptions-item label="哈希一致">
            <el-tag :type="verifyResult.hashMatch ? 'success' : 'danger'" size="small">
              {{ verifyResult.hashMatch ? "通过" : "不通过" }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="签名有效">
            <el-tag :type="verifyResult.signatureValid ? 'success' : 'danger'" size="small">
              {{ verifyResult.signatureValid ? "通过" : "不通过" }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="链上回执">
            <el-tag :type="verifyResult.chainReceipt ? 'success' : 'danger'" size="small">
              {{ verifyResult.chainError ? "不可用" : verifyResult.chainReceipt ? "通过" : "不通过" }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="存证哈希">{{ verifyResult.contentHash }}</el-descriptions-item>
          <el-descriptions-item label="交易哈希">{{ verifyResult.txHash || "—" }}</el-descriptions-item>
          <el-descriptions-item label="区块高度">{{ verifyResult.blockNumber || "—" }}</el-descriptions-item>
          <el-descriptions-item label="存证合约">{{ verifyResult.contractAddress || "—" }}</el-descriptions-item>
          <el-descriptions-item label="存证时间">
            {{ verifyResult.evidenceTime ? formatEvidenceTime(verifyResult.evidenceTime) : "—" }}
          </el-descriptions-item>
        </el-descriptions>
      </template>
      <template #footer>
        <el-button @click="verifyDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="authDialogVisible" title="病历授权管理" width="70%">
      <div class="auth-record-head">
        病历编号
        <strong>{{ authRecordId }}</strong>
        <span class="auth-record-hint">授权后该医生可查看本份病历（只读），撤销或过期后立即失去访问权。</span>
      </div>
      <el-table v-loading="authLoading" :data="authorizations" border style="width: 100%">
        <el-table-column label="医生" width="140">
          <template #default="scope">
            {{ scope.row.doctorName || "医生 #" + scope.row.doctorId }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="scope">
            <el-tag :type="authStatusTagType(scope.row)" size="small">{{ authStatusText(scope.row) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="授权时间" width="180">
          <template #default="scope">{{ formatDateTime(scope.row.grantedAt) }}</template>
        </el-table-column>
        <el-table-column label="有效期至" width="180">
          <template #default="scope">
            {{ scope.row.expiresAt ? formatDateTime(scope.row.expiresAt) : "长期有效" }}
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="事由" show-overflow-tooltip />
        <el-table-column label="操作" width="110">
          <template #default="scope">
            <el-button v-if="scope.row.status === 'ACTIVE'" type="danger" size="small" :loading="revokingId === scope.row.doctorId" @click="handleRevoke(scope.row)">
              撤销
            </el-button>
            <span v-else class="auth-muted">—</span>
          </template>
        </el-table-column>
      </el-table>

      <el-divider content-position="left">新增授权</el-divider>
      <div class="auth-form">
        <div class="auth-field">
          <label class="auth-label">医生</label>
          <el-select v-model="authForm.doctorId" filterable placeholder="请选择医生" style="width: 200px">
            <el-option v-for="doctor in doctorOptions" :key="doctor.doctorId" :label="doctor.doctorName" :value="doctor.doctorId" />
          </el-select>
        </div>
        <div class="auth-field">
          <label class="auth-label">有效期(小时)</label>
          <el-input-number v-model="authForm.expiresInHours" :min="1" :max="8760" :step="1" :controls="false" placeholder="留空=长期" style="width: 140px" />
        </div>
        <div class="auth-field">
          <label class="auth-label">事由</label>
          <el-input v-model="authForm.reason" placeholder="如：复诊查阅" maxlength="100" style="width: 220px" />
        </div>
        <el-button type="primary" :loading="authorizing" @click="handleAuthorize">授权</el-button>
      </div>
      <div class="auth-tip">有效期留空表示长期有效；授权过期后需重新授权，界面上会标记「已过期」。</div>

      <template #footer>
        <el-button @click="authDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, reactive } from "vue";
import { ElMessage } from "element-plus";
import {
  getMedicalRecordList,
  getMedicalRecordByIdentityNumber,
  verifyMedicalRecord,
  getAllDoctorsName,
  getMedicalRecordAuthorizations,
  authorizeMedicalRecord,
  revokeMedicalRecordAuthorization,
  getMyAuditLogs,
  type MedicalVerifyResult,
  type DoctorInfo,
  type MedicalRecordAuthorizationItem,
  type AuditLogItem,
} from "../../api/medical";

interface MedicalRecord {
  recordId: number;
  patientName: string;
  hospitalName: string;
  department: string;
  doctorName: string;
  pastMedicalHistory: string;
  currentMedicalHistory: string;
  createTime: string;
  isFilled: boolean;
  registrationInfo: string;
  status?: string;
  evidenceStatus?: string;
  txHash?: string;
  blockNumber?: string;
  evidenceTime?: number;
}

const searchText = ref("");
const medicalRecords = ref<MedicalRecord[]>([]);
const dialogVisible = ref(false);
const dialogTitle = ref("病历详情");
const verifyDialogVisible = ref(false);
const verifyResult = ref<MedicalVerifyResult | null>(null);

const auditDialogVisible = ref(false);
const auditLoading = ref(false);
const auditRows = ref<AuditLogItem[]>([]);
const auditTotal = ref(0);
const auditQuery = reactive({
  action: "",
  pageNum: 1,
  pageSize: 10,
});

const loadMyAuditLogs = async () => {
  auditLoading.value = true;
  try {
    const page = await getMyAuditLogs({
      action: auditQuery.action || undefined,
      pageNum: auditQuery.pageNum,
      pageSize: auditQuery.pageSize,
    });
    auditRows.value = page.rows || [];
    auditTotal.value = page.total || 0;
  } catch (error) {
    ElMessage.error("加载审计记录失败");
  } finally {
    auditLoading.value = false;
  }
};
const selectedRecord = reactive({
  recordId: 0,
  patientName: "",
  hospitalName: "",
  department: "",
  doctorName: "",
  pastMedicalHistory: "",
  currentMedicalHistory: "",
  createTime: "",
  isFilled: false,
  registrationInfo: "",
});
const viewOnly = ref(true);
const userId = parseInt(localStorage.getItem("userId") || "0");

// 添加分页相关的响应式变量
const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);

const handleVerify = async (record: any) => {
  try {
    const res = await verifyMedicalRecord(Number(record.recordId));
    verifyResult.value = res;
    verifyDialogVisible.value = true;
    if (res && res.code !== 200) ElMessage.warning(res.msg || "验真返回异常");
  } catch (e: any) {
    ElMessage.error(e?.message || "验真失败");
  }
};

const statusText = (row: any) => {
  const map: Record<string, string> = { DRAFT: "草稿", COMPLETED: "已完成", SIGNED: "已签名", EVIDENCED: "已存证", VOID: "已作废" };
  return map[row?.status || ""] || (row?.isFilled ? "已完成" : "未完成");
};
const evidenceText = (row: any) => {
  if (row?.evidenceStatus === "FAILED") return "存证失败";
  if (row?.status === "EVIDENCED" || row?.evidenceStatus === "EVIDENCED") return "已上链存证";
  if (row?.status === "SIGNED") return "已签名，待存证";
  return "未存证";
};
const trustTagType = (row: any) => {
  if (row?.status === "EVIDENCED") return "success";
  if (row?.status === "SIGNED") return "warning";
  if (row?.status === "VOID") return "danger";
  if (row?.evidenceStatus === "FAILED") return "danger";
  return "info";
};
const formatEvidenceTime = (ts: number) => new Date(ts * 1000).toLocaleString();

const formatDateTime = (timestamp: number): string => {
  if (!timestamp) return "";
  const date = new Date(timestamp);
  return date.toLocaleString() !== "Invalid Date" ? date.toLocaleString() : "";
};

const fetchMedicalRecords = async () => {
  try {
    const response = await getMedicalRecordList();
    console.log("获取病历列表响应:", response); // 查看响应结构
    if (response) {
      medicalRecords.value = response.map((record: any) => ({
        ...record,
        createTime: formatDateTime(record.createTime),
      }));
      total.value = response.length || 0;
    }
  } catch (error) {
    console.error("获取病历失败", error);
  }
};

const handleSizeChange = (val: number) => {
  pageSize.value = val;
  fetchMedicalRecords();
};

const handleCurrentChange = (val: number) => {
  currentPage.value = val;
  fetchMedicalRecords();
};

const handleSearch = async () => {
  if (!searchText.value) {
    fetchMedicalRecords();
    return;
  }

  try {
    const recordId = parseInt(searchText.value);
    if (isNaN(recordId)) {
      console.error("病历ID必须是数字");
      return;
    }

    const response = await getMedicalRecordByIdentityNumber(recordId);
    console.log("查询病历响应:", response); // 查看响应结构

    if (response) {
      // 重置选中记录对象，确保没有旧数据
      resetSelectedRecord();

      // 直接设置属性
      selectedRecord.recordId = response.recordId;
      selectedRecord.patientName = response.patientName || "未知";
      selectedRecord.doctorName = response.doctorName || "未知";
      selectedRecord.hospitalName = response.hospitalName || "";
      selectedRecord.department = response.department || "";
      selectedRecord.pastMedicalHistory = response.pastMedicalHistory || "";
      selectedRecord.currentMedicalHistory = response.currentMedicalHistory || "";
      selectedRecord.registrationInfo = response.registrationInfo || "";
      selectedRecord.createTime = formatDateTime(response.createTime);
      selectedRecord.isFilled = response.isFilled || false;

      // 更新单条数据的视图
      medicalRecords.value = [
        {
          recordId: response.recordId,
          patientName: response.patientName || "未知",
          doctorName: response.doctorName || "未知",
          hospitalName: response.hospitalName || "",
          department: response.department || "",
          pastMedicalHistory: response.pastMedicalHistory || "",
          currentMedicalHistory: response.currentMedicalHistory || "",
          registrationInfo: response.registrationInfo || "",
          createTime: formatDateTime(response.createTime),
          isFilled: response.isFilled || false,
        },
      ];
      total.value = 1;

      // 设置视图状态
      viewOnly.value = response.isFilled || true;
      dialogTitle.value = "病历详情";

      // 显示对话框
      dialogVisible.value = true;
    } else {
      console.error("未找到病历信息");
    }
  } catch (error) {
    console.error("搜索失败", error);
  }
};

// 重置选中记录的方法
const resetSelectedRecord = () => {
  selectedRecord.recordId = 0;
  selectedRecord.patientName = "";
  selectedRecord.hospitalName = "";
  selectedRecord.department = "";
  selectedRecord.doctorName = "";
  selectedRecord.pastMedicalHistory = "";
  selectedRecord.currentMedicalHistory = "";
  selectedRecord.createTime = "";
  selectedRecord.isFilled = false;
  selectedRecord.registrationInfo = "";
};

const viewRecord = (row: MedicalRecord) => {
  // 重置选中记录
  resetSelectedRecord();

  // 复制数据
  Object.assign(selectedRecord, row);

  // 设置视图状态
  viewOnly.value = row.isFilled;
  dialogTitle.value = "病历详情";

  // 显示对话框
  dialogVisible.value = true;
};

// ==================== 病历显式授权（T6） ====================
const authDialogVisible = ref(false);
const authRecordId = ref(0);
const authLoading = ref(false);
const authorizing = ref(false);
const revokingId = ref<number | null>(null);
const authorizations = ref<MedicalRecordAuthorizationItem[]>([]);
const doctorOptions = ref<DoctorInfo[]>([]);
const authForm = reactive<{ doctorId: number | undefined; expiresInHours: number | undefined; reason: string }>({
  doctorId: undefined,
  expiresInHours: undefined,
  reason: "",
});

// 与后端 selectActive 同口径：只有 ACTIVE 且未过期才算有效授权。
// 后端会把已过期但仍是 ACTIVE 的行原样返回，所以过期判定必须在界面上补一次。
const isAuthExpired = (row: MedicalRecordAuthorizationItem) => row?.expiresAt != null && Number(row.expiresAt) <= Date.now();

const authStatusText = (row: MedicalRecordAuthorizationItem) => {
  if (row?.status === "REVOKED") return "已撤销";
  if (isAuthExpired(row)) return "已过期";
  if (row?.status === "EXPIRED") return "已过期";
  return "生效中";
};

const authStatusTagType = (row: MedicalRecordAuthorizationItem) => {
  if (row?.status === "REVOKED") return "info";
  if (isAuthExpired(row) || row?.status === "EXPIRED") return "danger";
  return "success";
};

// request.ts 的响应拦截器在 code!==200 时已经用 ElNotification/ElMessage 弹过后端 msg，
// 并把 rejection 收敛成字符串 "error"。这里不再叠一条通用提示，避免一个失败弹两个框。
const isAlreadyNotified = (e: any) => typeof e === "string";

const loadAuthorizations = async () => {
  if (!authRecordId.value) return;
  authLoading.value = true;
  try {
    const rows = await getMedicalRecordAuthorizations(authRecordId.value);
    authorizations.value = Array.isArray(rows) ? rows : [];
  } catch (e: any) {
    authorizations.value = [];
    if (!isAlreadyNotified(e)) ElMessage.error(e?.message || "获取授权列表失败");
  } finally {
    authLoading.value = false;
  }
};

const loadDoctorOptions = async () => {
  if (doctorOptions.value.length) return;
  try {
    const doctors = await getAllDoctorsName();
    doctorOptions.value = Array.isArray(doctors) ? doctors : [];
  } catch (e: any) {
    if (!isAlreadyNotified(e)) ElMessage.error(e?.message || "获取医生列表失败");
  }
};

const openAuthorization = async (row: MedicalRecord) => {
  authRecordId.value = Number(row.recordId);
  authForm.doctorId = undefined;
  authForm.expiresInHours = undefined;
  authForm.reason = "";
  authorizations.value = [];
  authDialogVisible.value = true;
  await Promise.all([loadAuthorizations(), loadDoctorOptions()]);
};

const handleAuthorize = async () => {
  if (!authForm.doctorId) {
    ElMessage.warning("请选择要授权的医生");
    return;
  }
  if (authForm.expiresInHours != null && authForm.expiresInHours <= 0) {
    ElMessage.warning("有效期小时数必须大于 0，留空表示长期有效");
    return;
  }
  authorizing.value = true;
  try {
    const res: any = await authorizeMedicalRecord(
      authRecordId.value,
      Number(authForm.doctorId),
      authForm.expiresInHours ?? undefined,
      authForm.reason ? authForm.reason : undefined
    );
    if (res && res.code !== undefined && res.code !== 200) {
      ElMessage.error(res.msg || "授权失败");
      return;
    }
    ElMessage.success(res?.msg || "授权成功");
    authForm.doctorId = undefined;
    authForm.expiresInHours = undefined;
    authForm.reason = "";
    await loadAuthorizations();
  } catch (e: any) {
    if (!isAlreadyNotified(e)) ElMessage.error(e?.message || "授权失败");
  } finally {
    authorizing.value = false;
  }
};

const handleRevoke = async (row: MedicalRecordAuthorizationItem) => {
  revokingId.value = Number(row.doctorId);
  try {
    const res: any = await revokeMedicalRecordAuthorization(authRecordId.value, Number(row.doctorId));
    if (res && res.code !== undefined && res.code !== 200) {
      ElMessage.error(res.msg || "撤销授权失败");
      return;
    }
    ElMessage.success(res?.msg || "授权已撤销");
    await loadAuthorizations();
  } catch (e: any) {
    if (!isAlreadyNotified(e)) ElMessage.error(e?.message || "撤销授权失败");
  } finally {
    revokingId.value = null;
  }
};

onMounted(() => {
  fetchMedicalRecords();
  loadMyAuditLogs();
});
</script>

<style lang="scss" scoped>
.my-medical {
  padding: 20px;
  background: linear-gradient(135deg, #ffffff 0%, #f8faff 100%);
  border-radius: 15px;
  position: relative;
  overflow: hidden;
}

.my-medical::before {
  content: "";
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, #4a9e5c, #2196f3);
  border-radius: 3px;
}

.page-title {
  font-size: 24px;
  color: #2c3e50;
  margin-bottom: 25px;
  font-weight: 600;
  display: flex;
  align-items: center;
  position: relative;
  padding-left: 15px;
}

.page-title::before {
  content: "";
  position: absolute;
  left: 0;
  top: 50%;
  transform: translateY(-50%);
  width: 4px;
  height: 24px;
  background: linear-gradient(180deg, #4a9e5c, #2196f3);
  border-radius: 2px;
}

.search-section {
  margin-bottom: 25px;
  padding: 20px;
  background: rgba(255, 255, 255, 0.8);
  border-radius: 12px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.8);
  display: flex;
  gap: 15px;
  align-items: center;
}

:deep(.el-input__wrapper) {
  background: rgba(255, 255, 255, 0.9);
  border-radius: 8px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.05) !important;
  transition: all 0.3s ease;
}

:deep(.el-input__wrapper:hover) {
  box-shadow: 0 4px 15px rgba(0, 0, 0, 0.08) !important;
}

:deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 1px #4a9e5c !important;
  transform: translateY(-1px);
}

.search-btn {
  padding: 12px 25px;
  border-radius: 8px;
  font-size: 15px;
  font-weight: 500;
  transition: all 0.3s ease;
  background: linear-gradient(135deg, #4a9e5c 0%, #2196f3 100%);
  border: none;
  color: white;
  position: relative;
  overflow: hidden;
}

.search-btn:hover {
  transform: translateY(-2px);
  box-shadow: 0 5px 15px rgba(74, 158, 92, 0.3);
}

.search-btn::after {
  content: "";
  position: absolute;
  top: -50%;
  left: -50%;
  width: 200%;
  height: 200%;
  background: linear-gradient(45deg, transparent, rgba(255, 255, 255, 0.1), transparent);
  transform: rotate(45deg);
  animation: shine 3s infinite;
}

@keyframes shine {
  0% {
    transform: translateX(-100%) rotate(45deg);
  }

  100% {
    transform: translateX(100%) rotate(45deg);
  }
}

:deep(.el-table) {
  background: transparent;
  border-radius: 12px;
  overflow: hidden;
}

:deep(.el-table__header) {
  background: linear-gradient(90deg, rgba(74, 158, 92, 0.1), rgba(33, 150, 243, 0.1));
}

:deep(.el-table__header-wrapper th) {
  background: transparent;
  color: #2c3e50;
  font-weight: 600;
  border-bottom: 2px solid rgba(74, 158, 92, 0.2);
}

:deep(.el-table__row) {
  background: rgba(255, 255, 255, 0.8);
  transition: all 0.3s ease;
}

:deep(.el-table__row:hover) {
  background: rgba(255, 255, 255, 0.95);
  transform: translateY(-2px);
  box-shadow: 0 5px 15px rgba(0, 0, 0, 0.05);
}

:deep(.el-table__cell) {
  border-bottom: 1px solid rgba(74, 158, 92, 0.1);
}

:deep(.el-button--primary) {
  background: linear-gradient(135deg, #4a9e5c 0%, #2196f3 100%);
  border: none;
}

:deep(.el-tag--info) {
  background: linear-gradient(135deg, #90a4ae 0%, #b0bec5 100%);
  border: none;
  color: white;
}

.operation-btn {
  padding: 8px 15px;
  border-radius: 6px;
  font-size: 14px;
  transition: all 0.3s ease;
  background: transparent;
  border: 1px solid #4a9e5c;
  color: #4a9e5c;
}

.operation-btn:hover {
  background: linear-gradient(135deg, #4a9e5c 0%, #2196f3 100%);
  color: white;
  border-color: transparent;
  transform: translateY(-1px);
  box-shadow: 0 4px 12px rgba(74, 158, 92, 0.2);
}

:deep(.el-dialog) {
  border-radius: 15px;
  overflow: hidden;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.1);
  background: rgba(255, 255, 255, 0.95);
}

:deep(.el-dialog__header) {
  background: linear-gradient(90deg, rgba(74, 158, 92, 0.1), rgba(33, 150, 243, 0.1));
  padding: 20px;
  margin: 0;
}

:deep(.el-dialog__title) {
  color: #2c3e50;
  font-weight: 600;
  font-size: 18px;
}

:deep(.el-dialog__body) {
  padding: 30px;
}

:deep(.el-dialog__footer) {
  border-top: 1px solid rgba(74, 158, 92, 0.1);
  padding: 15px 20px;
}

.dialog-footer button {
  padding: 10px 20px;
  border-radius: 8px;
  font-size: 14px;
  transition: all 0.3s ease;
}

.dialog-footer .confirm-btn {
  background: linear-gradient(135deg, #4a9e5c 0%, #2196f3 100%);
  border: none;
  color: white;
}

.dialog-footer .confirm-btn:hover {
  transform: translateY(-2px);
  box-shadow: 0 5px 15px rgba(74, 158, 92, 0.3);
}

/* 病历授权管理（T6） */
.auth-record-head {
  margin-bottom: 14px;
  font-size: 14px;
  color: #2c3e50;
}

.auth-record-hint {
  margin-left: 10px;
  color: #90a4ae;
  font-size: 12px;
}

.auth-form {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  align-items: center;
}

.auth-field {
  display: flex;
  align-items: center;
  gap: 8px;
}

.auth-label {
  font-size: 14px;
  color: #2c3e50;
  white-space: nowrap;
}

.auth-tip {
  margin-top: 12px;
  font-size: 12px;
  color: #90a4ae;
}

.auth-muted {
  color: #b0bec5;
}

/* 添加分页样式 */
.pagination {
  margin-top: 20px;
  padding: 15px;
  display: flex;
  justify-content: flex-end;
  background: linear-gradient(135deg, #ffffff 0%, #f8faff 100%);
  border-radius: 12px;
  box-shadow: 0 4px 15px rgba(74, 158, 92, 0.08);
}

:deep(.el-pagination) {
  .el-pagination__total {
    margin-right: 16px;
  }

  .el-pagination__sizes {
    margin-right: 16px;
  }

  .el-pager li {
    background: transparent;
    &.is-active {
      background: linear-gradient(135deg, #4a9e5c 0%, #2196f3 100%);
      color: white;
    }
  }
}
</style>
