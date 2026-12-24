<template>
  <div class="my-medical medical-page">
    <MedicalPageHeader title="我的病历" description="查看个人病历及可信状态，按病历 ID 检索后将打开对应病历详情。" />
    <div class="medical-search patient-record-search">
      <el-input v-model="searchText" placeholder="请输入病历ID" clearable @keyup.enter="handleSearch" />
      <el-button type="primary" @click="handleSearch">搜索病历</el-button>
      <span class="medical-search__summary">共 {{ total }} 份病历</span>
    </div>
    <section class="medical-panel patient-record-list" aria-labelledby="patient-record-list-title">
    <div class="patient-section-title" id="patient-record-list-title">病历列表</div>
    <el-table :data="medicalRecords" border class="medical-data patient-record-table" style="width: 100%">
      <el-table-column prop="recordId" label="病历ID" width="86" />
      <el-table-column prop="patientName" label="患者姓名" min-width="100" />
      <el-table-column prop="hospitalName" label="医院名称" min-width="118" show-overflow-tooltip />
      <el-table-column prop="department" label="科室" min-width="100" />
      <el-table-column prop="doctorName" label="医生姓名" min-width="100" />
      <el-table-column prop="isFilled" label="状态" width="100">
        <template #default="scope">
          <el-tag :type="scope.row.isFilled ? 'success' : 'info'">
            {{ scope.row.isFilled ? "已完成" : "未完成" }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="可信状态" width="136">
        <template #default="scope">
          <el-tag :type="trustTagType(scope.row)" size="small">{{ statusText(scope.row) }}</el-tag>
          <div class="evidence-text">{{ evidenceText(scope.row) }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="172" />
      <el-table-column label="操作" min-width="168">
        <template #default="scope">
          <div class="medical-table-actions">
            <el-button type="primary" link @click="viewRecord(scope.row)">查看</el-button>
            <el-button type="primary" link @click="handleVerify(scope.row)">验真</el-button>
            <el-button type="primary" link @click="openAuthorization(scope.row)">授权管理</el-button>
          </div>
        </template>
      </el-table-column>
    </el-table>
    <div class="medical-pagination">
      <span class="medical-table-scroll-hint">可左右滚动查看全部字段</span>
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
    </section>
    <section class="medical-panel patient-audit" aria-labelledby="patient-audit-title">
    <div class="patient-section-title" id="patient-audit-title">我的授权与访问审计</div>
    <div class="audit-toolbar">
      <el-select v-model="auditQuery.action" clearable placeholder="动作筛选" style="width: 220px" aria-label="动作筛选">
        <el-option label="ACCESS_DENIED" value="ACCESS_DENIED" />
        <el-option label="SENSITIVE_VIEW" value="SENSITIVE_VIEW" />
        <el-option label="AUTHORIZATION_CHANGE" value="AUTHORIZATION_CHANGE" />
        <el-option label="RECORD_WRITE" value="RECORD_WRITE" />
        <el-option label="APPOINTMENT_STATUS" value="APPOINTMENT_STATUS" />
      </el-select>
      <el-button type="primary" :loading="auditLoading" @click="loadMyAuditLogs">查询</el-button>
    </div>
    <el-table v-loading="auditLoading" :data="auditRows" border class="medical-data" style="width: 100%">
      <el-table-column prop="createdAt" label="时间" width="180">
        <template #default="scope">{{ formatDateTime(scope.row.createdAt) }}</template>
      </el-table-column>
      <el-table-column prop="action" label="动作" min-width="170" />
      <el-table-column prop="actor" label="操作者(脱敏)" min-width="124" />
      <el-table-column prop="role" label="角色" min-width="88" />
      <el-table-column prop="resource" label="资源" min-width="160" show-overflow-tooltip />
      <el-table-column prop="operation" label="操作" min-width="110" />
      <el-table-column prop="result" label="结果" width="100" />
    </el-table>
    <div class="medical-pagination">
      <span class="medical-table-scroll-hint">可左右滚动查看全部字段</span>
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
    </section>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" class="patient-record-detail" width="min(820px, calc(100vw - 32px))">
      <el-descriptions :column="2" border class="record-details">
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

    <MedicalVerifyDialog v-model="verifyDialogVisible" :verify-result="verifyResult" />

    <el-dialog v-model="authDialogVisible" title="病历授权管理" width="min(1050px, calc(100vw - 32px))" class="auth-dialog">
      <div class="auth-record-head">
        病历编号
        <strong>{{ authRecordId }}</strong>
        <span class="auth-record-hint">授权后该医生可查看本份病历（只读），撤销或过期后立即失去访问权。</span>
      </div>
      <el-table v-loading="authLoading" :data="authorizations" border class="medical-data" style="width: 100%">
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
            <el-button v-if="scope.row.status === 'ACTIVE'" type="danger" link :loading="revokingId === scope.row.doctorId" @click="handleRevoke(scope.row)">
              撤销
            </el-button>
            <span v-else class="auth-muted">—</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="patient-section-title auth-form-title">新增授权</div>
      <div class="auth-form">
        <div class="auth-field">
          <label class="auth-label">医生</label>
          <el-select v-model="authForm.doctorId" filterable placeholder="请选择医生" style="width: 200px" aria-label="医生">
            <el-option v-for="doctor in doctorOptions" :key="doctor.doctorId" :label="doctor.doctorName" :value="doctor.doctorId" />
          </el-select>
        </div>
        <div class="auth-field">
          <label class="auth-label">有效期(小时)</label>
          <el-input-number v-model="authForm.expiresInHours" :min="1" :max="8760" :step="1" :controls="false" placeholder="留空=长期" style="width: 150px" aria-label="有效期(小时)" />
        </div>
        <div class="auth-field">
          <label class="auth-label">事由</label>
          <el-input v-model="authForm.reason" placeholder="如：复诊查阅" maxlength="100" style="width: 220px" aria-label="事由" />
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
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import MedicalVerifyDialog from "../../components/MedicalVerifyDialog.vue";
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

<style scoped>
.patient-record-search .el-input {
  width: 280px;
}

.patient-record-list {
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-lg);
  background: var(--medical-surface);
  box-shadow: var(--medical-shadow-card);
  overflow: hidden;
}

.patient-record-list .medical-data {
  --el-table-row-hover-bg-color: var(--medical-surface-subtle);
}

.patient-section-title {
  padding: 15px 20px;
  border-bottom: 1px solid var(--medical-border);
  color: var(--medical-text-strong);
  font-size: 15px;
  font-weight: 600;
  line-height: 22px;
}

.patient-record-table :deep(.evidence-text) {
  margin-top: 2px;
  color: var(--medical-text-secondary);
  font-size: 12px;
  line-height: 18px;
}

.patient-record-table :deep(.medical-table-actions) {
  gap: 4px 10px;
}

.patient-record-table :deep(.medical-table-actions .el-button) {
  margin-left: 0;
  padding-right: 0;
  padding-left: 0;
}

.patient-audit {
  margin-top: 16px;
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-lg);
  background: var(--medical-surface);
  box-shadow: var(--medical-shadow-card);
  overflow: hidden;
}

.patient-audit .audit-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 12px;
  padding: 14px 20px;
}

.patient-audit .audit-toolbar .el-select {
  width: 220px;
  max-width: 100%;
}

.record-details :deep(.el-descriptions__label) {
  width: 112px;
  white-space: nowrap;
}

.record-details :deep(.el-descriptions__cell) {
  vertical-align: top;
}

.record-details :deep(.el-input.is-disabled .el-input__wrapper),
.record-details :deep(.el-textarea.is-disabled .el-textarea__inner) {
  box-shadow: 0 0 0 1px var(--medical-border) inset;
  background: var(--medical-surface-subtle);
}

.record-details :deep(.el-input.is-disabled .el-input__inner),
.record-details :deep(.el-textarea.is-disabled .el-textarea__inner) {
  color: var(--medical-text);
  -webkit-text-fill-color: var(--medical-text);
  background: var(--medical-surface-subtle);
}

.auth-record-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
  margin-bottom: 14px;
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
}

.auth-record-head strong {
  color: var(--medical-text-strong);
  font-weight: 600;
}

.auth-record-hint {
  flex: 1 1 280px;
  min-width: 0;
}

.auth-muted {
  color: var(--medical-text-secondary);
}

.auth-form-title {
  margin-top: 18px;
  padding: 0 0 8px;
  border-bottom: 0;
}

.auth-form {
  display: flex;
  align-items: flex-end;
  flex-wrap: wrap;
  gap: 12px 18px;
  padding: 14px 16px;
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-md);
  background: var(--medical-surface-subtle);
}

.auth-field {
  display: grid;
  gap: 5px;
  min-width: 0;
  max-width: 100%;
}

.auth-label {
  color: var(--medical-text);
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
}

.auth-field .el-select,
.auth-field .el-input,
.auth-field .el-input-number {
  max-width: 100%;
}

.auth-tip {
  margin-top: 10px;
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
}

:global(.patient-record-detail .el-descriptions__table) {
  width: 100%;
  table-layout: fixed;
}

@media (max-width: 720px) {
  .patient-record-search .el-input {
    width: 100%;
    flex-basis: 100%;
  }

  .patient-record-search .medical-search__summary {
    margin-left: 0;
  }

  .record-details :deep(.el-descriptions__table) {
    display: block;
    overflow-x: auto;
  }

  .auth-field,
  .auth-field .el-select,
  .auth-field .el-input,
  .auth-field .el-input-number {
    width: 100% !important;
  }
}
</style>
