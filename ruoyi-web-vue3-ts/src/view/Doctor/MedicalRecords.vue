<template>
  <div class="medical-records">
    <h2 class="page-title">病历管理</h2>
    <div class="search-section">
      <el-input v-model="searchText" placeholder="请输入病历ID" class="search-input"></el-input>
      <el-button type="primary" class="search-button" @click="handleSearch">搜索病历</el-button>
      <el-button type="primary" class="add-button" @click="openFillInDialog">填写病历</el-button>
      <el-button type="danger" class="search-button" :disabled="!selectedRows.length" @click="handleBatchDelete">
        <i class="el-icon-delete"></i>
        批量删除
      </el-button>
    </div>

    <el-table :data="tableData" border style="min-width: 100%" @selection-change="handleSelectionChange">
      <el-table-column type="selection" width="55" />
      <el-table-column fixed prop="recordId" label="病历ID" width="120" />
      <el-table-column prop="patientName" label="患者姓名" width="120" />
      <el-table-column prop="hospitalName" label="医院名称" width="180" />
      <el-table-column prop="department" label="科室" width="120" />
      <el-table-column prop="doctorName" label="医生姓名" width="120" />
      <el-table-column label="访问来源" width="120">
        <template #default="scope">
          <el-tag v-if="isAuthorizedReadonly(scope.row)" type="warning" size="small">患者授权</el-tag>
          <el-tag v-else-if="scope.row.canEdit === false" type="info" size="small">主治（只读）</el-tag>
          <el-tag v-else type="success" size="small">主治</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="120" />
      <el-table-column prop="isFilled" label="病历状态" width="100">
        <template #default="scope">
          <el-tag :type="scope.row.isFilled ? 'success' : 'info'">
            {{ scope.row.isFilled ? "已完成" : "未完成" }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column label="规范化版本" width="110">
        <template #default="scope">
          <el-tag size="small" :type="(scope.row.canonicalVersion ?? 1) >= 2 ? 'success' : 'info'">
            v{{ scope.row.canonicalVersion ?? 1 }}
          </el-tag>
          <div v-if="(scope.row.canonicalVersion ?? 1) < 2" class="tx-hash">旧版病历</div>
        </template>
      </el-table-column>
      <el-table-column label="可信状态" width="180">
        <template #default="scope">
          <el-tag :type="statusTagType(scope.row.status)" size="small">
            {{ statusLabel(scope.row.status) }}
          </el-tag>
          <el-tag v-if="scope.row.evidenceStatus === 'FAILED'" type="danger" size="small" style="margin-left: 4px">存证失败</el-tag>
          <div v-if="scope.row.txHash" class="tx-hash" :title="scope.row.txHash">tx: {{ shortHash(scope.row.txHash) }}</div>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="320">
        <template #default="scope">
          <template v-if="scope.row.canEdit">
            <el-button type="primary" size="small" @click="completeRecord(scope.row)">完成</el-button>
            <el-button type="info" size="small" @click="EditRecord(scope.row)">编辑</el-button>
            <el-button type="danger" size="small" :disabled="!scope.row.isFilled" @click="deleteRecord(scope.row)">删除</el-button>
          </template>
          <el-tag v-else type="warning" size="small">只读</el-tag>
          <div class="record-actions">
            <el-button v-if="canSign(scope.row)" type="warning" size="small" @click="signRecord(scope.row)">签署</el-button>
            <el-button v-if="canEvidence(scope.row)" type="success" size="small" @click="evidenceRecord(scope.row)">{{ evidenceButtonText(scope.row) }}</el-button>
            <el-button size="small" @click="verifyRecord(scope.row)">验真</el-button>
          </div>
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

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="60%" @close="closeDialog">
      <el-form ref="recordFormRef" :model="recordForm" :rules="rules">
        <el-descriptions :column="2" border>
          <el-descriptions-item v-if="dialogTitle === '填写病历'" label="关联预约">
            <el-select
              v-model="recordForm.appointmentId"
              placeholder="请选择本次就诊的预约"
              filterable
              :loading="appointmentsLoading"
              style="width: 100%"
              @change="handleAppointmentSelect"
            >
              <el-option
                v-for="item in appointmentOptions"
                :key="item.appointmentId"
                :label="`#${item.appointmentId} ${item.patientName} · ${item.hospitalName}`"
                :value="item.appointmentId"
              />
            </el-select>
          </el-descriptions-item>
          <el-descriptions-item v-if="dialogTitle !== '填写病历'" label="病历编号">
            <el-input v-model="recordForm.recordId" :disabled="true" />
          </el-descriptions-item>
          <el-descriptions-item label="患者姓名">
            <el-autocomplete
              v-model="recordForm.patientName"
              :fetch-suggestions="queryPatientNames"
              placeholder="请输入患者姓名"
              :trigger-on-focus="true"
              clearable
              :disabled="viewOnly || dialogTitle === '填写病历'"
              @select="handlePatientSelect"
              @focus="onPatientInputFocus"
            ></el-autocomplete>
          </el-descriptions-item>

          <el-descriptions-item label="医院名称">
            <el-autocomplete
              v-model="recordForm.hospitalName"
              :fetch-suggestions="queryHospitals"
              placeholder="请输入或选择医院"
              clearable
              :disabled="viewOnly || dialogTitle === '填写病历'"
              @select="handleHospitalSelect"
            ></el-autocomplete>
          </el-descriptions-item>
          <el-descriptions-item label="科室">
            <el-autocomplete
              v-model="recordForm.department"
              :fetch-suggestions="queryDepartments"
              placeholder="请输入或选择科室"
              clearable
              :disabled="viewOnly || dialogTitle === '填写病历'"
              @select="handleDepartmentSelect"
            ></el-autocomplete>
          </el-descriptions-item>
          <el-descriptions-item label="医生姓名">
            <el-input v-model="recordForm.doctorName" :disabled="viewOnly || dialogTitle === '填写病历'" />
          </el-descriptions-item>

          <el-descriptions-item label="挂号信息">
            <el-input v-model="recordForm.registrationInfo" type="textarea" :rows="2" :disabled="viewOnly" />
          </el-descriptions-item>
          <el-descriptions-item label="既往病史">
            <el-input v-model="recordForm.pastMedicalHistory" type="textarea" :rows="3" :disabled="viewOnly" />
          </el-descriptions-item>
          <el-descriptions-item label="诊断列表" :span="2">
            <div class="diagnosis-panel">
              <div class="diagnosis-head">
                <span class="diagnosis-hint">门诊模板 outpatient-v1；最多 10 条；完成/签署前至少 1 条且恰好 1 条主要诊断（草稿可暂存空/不完整）。</span>
                <el-button v-if="!viewOnly" type="primary" link @click="addDiagnosis">新增诊断</el-button>
              </div>
              <el-table :data="recordForm.diagnoses" border size="small" style="width: 100%">
                <el-table-column label="主要" width="70" align="center">
                  <template #default="scope">
                    <el-radio v-model="primaryDiagnosisIndex" :label="scope.$index" :disabled="viewOnly" @change="markPrimary(scope.$index)">主</el-radio>
                  </template>
                </el-table-column>
                <el-table-column label="诊断名称" min-width="180">
                  <template #default="scope">
                    <el-select
                      v-if="!viewOnly"
                      v-model="scope.row.diagnosisName"
                      filterable
                      allow-create
                      default-first-option
                      clearable
                      placeholder="选择或输入诊断名称"
                      style="width: 100%"
                      @change="onDiagnosisPicked(scope.row)"
                    >
                      <el-option
                        v-for="opt in diagnosisOptions"
                        :key="opt.diagnosisName"
                        :label="opt.diagnosisName"
                        :value="opt.diagnosisName"
                      />
                    </el-select>
                    <span v-else>{{ scope.row.diagnosisName || "—" }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="诊断编码(可选)" min-width="140">
                  <template #default="scope">
                    <el-input v-model="scope.row.diagnosisCode" :disabled="viewOnly" placeholder="如：J06.9" />
                  </template>
                </el-table-column>
                <el-table-column v-if="!viewOnly" label="操作" width="80" align="center">
                  <template #default="scope">
                    <el-button type="danger" link @click="removeDiagnosis(scope.$index)">删除</el-button>
                  </template>
                </el-table-column>
              </el-table>
              <div v-if="!recordForm.diagnoses || recordForm.diagnoses.length === 0" class="diagnosis-empty">
                {{ (recordForm.canonicalVersion ?? 1) <= 1 && dialogTitle !== '填写病历' && recordForm.recordId ? '旧版病历，无结构化诊断字段' : '尚未填写诊断' }}
              </div>
            </div>
          </el-descriptions-item>
          <el-descriptions-item label="现病史">
            <el-input v-model="recordForm.currentMedicalHistory" type="textarea" :rows="3" :disabled="viewOnly" />
          </el-descriptions-item>
          <el-descriptions-item label="状态">{{ recordForm.isFilled ? "已完成" : "未完成" }}</el-descriptions-item>
          <el-descriptions-item label="创建日期">
            <template v-if="dialogTitle === '填写病历'">
              <span>{{ currentDateTime }}</span>
            </template>
            <template v-else>
              {{ formatDateTime(recordForm.createdAt) }}
            </template>
          </el-descriptions-item>
        </el-descriptions>
      </el-form>
      <template #footer>
        <span class="dialog-footer">
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" @click="saveRecord">保存</el-button>
        </span>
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
          <el-descriptions-item label="当前内容哈希">{{ verifyResult.recomputedHash }}</el-descriptions-item>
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

    <!-- <el-dialog v-model="infoDialogVisible" title="病历详情" width="60%">
            <div>
                <p><strong>病历ID:</strong> {{ medicalRecordDetails.recordId }}</p>
                <p><strong>患者姓名:</strong> {{ medicalRecordDetails.patientName }}</p>
                <p><strong>医院名称:</strong> {{ medicalRecordDetails.hospitalName }}</p>
                <p><strong>科室:</strong> {{ medicalRecordDetails.department }}</p>
                <p><strong>医生姓名:</strong> {{ medicalRecordDetails.doctorName }}</p>
                <p><strong>挂号信息:</strong> {{ medicalRecordDetails.registrationInfo }}</p>
                <p><strong>既往病史:</strong> {{ medicalRecordDetails.pastMedicalHistory }}</p>
                <p><strong>现病史:</strong> {{ medicalRecordDetails.currentMedicalHistory }}</p>
            </div>
            <template #footer>
                <el-button @click="infoDialogVisible = false">关闭</el-button>
            </template>
        </el-dialog> -->
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, onUnmounted } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import type { FormInstance } from "element-plus";
import {
  getMedicalRecordByIdentityNumber,
  getMedicalRecordList,
  completeMedicalRecord,
  createMedicalRecord,
  updateMedicalRecord,
  deleteMedicalRecord,
  getAllPatientsName,
  getAppointmentsList,
  signMedicalRecord,
  evidenceMedicalRecord,
  verifyMedicalRecord,
  getDiagnosisDictionary,
  type MedicalVerifyResult,
  type DiagnosisDictionaryItem,
} from "../../api/medical";

const searchText = ref("");
const dialogVisible = ref(false);
const dialogTitle = ref("");
const viewOnly = ref(false);
const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);
const tableData = ref<any[]>([]);
const loading = ref(false);
const selectedRows = ref<any[]>([]);
const isDeleting = ref(false);

interface DiagnosisItem { diagnosisName: string; diagnosisCode?: string | null; primary?: boolean }

// Define recordForm as a reactive object
const recordForm = reactive({
  recordId: 0,
  appointmentId: 0,
  patientName: "",
  doctorName: "",
  hospitalName: "",
  department: "",
  registrationInfo: "",
  pastMedicalHistory: "",
  currentMedicalHistory: "",
  diagnoses: [] as DiagnosisItem[],
  templateVersion: "outpatient-v1",
  canonicalVersion: undefined as number | undefined,
  isFilled: false,
  createdAt: 0,
});

const recordFormRef = ref<FormInstance>();
const userId = parseInt(localStorage.getItem("userId") || "0");
const primaryDiagnosisIndex = ref<number>(-1);
// P1：诊断词典仅作输入辅助；allow-create 保留医生手写名称/编码的能力
const diagnosisOptions = ref<DiagnosisDictionaryItem[]>([]);
const loadDiagnosisDictionary = async () => {
  try {
    diagnosisOptions.value = (await getDiagnosisDictionary()) || [];
  } catch {
    diagnosisOptions.value = [];
  }
};
const onDiagnosisPicked = (row: DiagnosisItem) => {
  const name = (row?.diagnosisName || "").trim();
  const hit = diagnosisOptions.value.find((o) => o.diagnosisName === name);
  if (hit && hit.diagnosisCode) {
    row.diagnosisCode = hit.diagnosisCode;
  }
};

const syncPrimaryDiagnosisIndex = () => {
  const idx = (recordForm.diagnoses || []).findIndex((d) => d && d.primary === true);
  primaryDiagnosisIndex.value = idx;
};
const normalizeDiagnosisDraft = () => {
  recordForm.diagnoses = (recordForm.diagnoses || []).slice(0, 10).map((d) => ({
    diagnosisName: (d?.diagnosisName || "").trim(),
    diagnosisCode: ((d?.diagnosisCode || "").trim() || null),
    primary: d?.primary === true,
  }));
  if (primaryDiagnosisIndex.value >= 0 && primaryDiagnosisIndex.value < recordForm.diagnoses.length) {
    recordForm.diagnoses.forEach((d, i) => (d.primary = i === primaryDiagnosisIndex.value));
  } else {
    const idx = recordForm.diagnoses.findIndex((d) => d.primary === true);
    primaryDiagnosisIndex.value = idx;
  }
};
const addDiagnosis = () => {
  if (viewOnly.value) return;
  if (!recordForm.diagnoses) recordForm.diagnoses = [];
  if (recordForm.diagnoses.length >= 10) {
    ElMessage.warning("诊断最多 10 条");
    return;
  }
  const makePrimary = recordForm.diagnoses.length === 0;
  recordForm.diagnoses.push({ diagnosisName: "", diagnosisCode: "", primary: makePrimary });
  if (makePrimary) primaryDiagnosisIndex.value = 0;
  syncPrimaryDiagnosisIndex();
};
const removeDiagnosis = (index: number) => {
  if (viewOnly.value) return;
  recordForm.diagnoses.splice(index, 1);
  if (primaryDiagnosisIndex.value === index) primaryDiagnosisIndex.value = -1;
  if (primaryDiagnosisIndex.value > index) primaryDiagnosisIndex.value -= 1;
  if (primaryDiagnosisIndex.value < 0 && recordForm.diagnoses.length === 1) {
    recordForm.diagnoses[0].primary = true;
    primaryDiagnosisIndex.value = 0;
  }
  syncPrimaryDiagnosisIndex();
};
const markPrimary = (index: number) => {
  primaryDiagnosisIndex.value = index;
  recordForm.diagnoses.forEach((d, i) => { d.primary = i === index; });
};

// 可写入病历的预约（T2：病历必须绑定一次真实预约，归属由预约快照决定）
interface AppointmentOption {
  appointmentId: number;
  patientName: string;
  doctorName: string;
  hospitalName: string;
  department: string;
  status: string;
}
const appointmentOptions = ref<AppointmentOption[]>([]);
const appointmentsLoading = ref(false);

const fetchAppointmentOptions = async () => {
  appointmentsLoading.value = true;
  try {
    const [list, records] = await Promise.all([
      getAppointmentsList(),
      Array.isArray(tableData.value) && tableData.value.length > 0
        ? Promise.resolve(tableData.value)
        : getMedicalRecordList(),
    ]);
    const recordSource = Array.isArray(records) ? records : (Array.isArray(tableData.value) ? tableData.value : []);
    const recordedAppointmentIds = new Set(
      recordSource
        .map((record: any) => Number(record?.appointmentId))
        .filter((appointmentId: number) => Number.isFinite(appointmentId) && appointmentId > 0)
    );
    appointmentOptions.value = (Array.isArray(list) ? list : []).filter((item: any) => {
      const appointmentId = Number(item?.appointmentId);
      const alreadyHasRecord = Number.isFinite(appointmentId) && recordedAppointmentIds.has(appointmentId);
      return item?.status !== "CANCELLED" && item?.status !== "COMPLETED" && !alreadyHasRecord;
    });
  } catch (error) {
    console.error("获取可关联预约失败", error);
    appointmentOptions.value = [];
  } finally {
    appointmentsLoading.value = false;
  }
};

const handleAppointmentSelect = (appointmentId: number) => {
  const target = appointmentOptions.value.find((item) => item.appointmentId === appointmentId);
  if (!target) return;
  recordForm.patientName = target.patientName;
  recordForm.doctorName = target.doctorName;
  recordForm.hospitalName = target.hospitalName;
  recordForm.department = target.department;
};

// 添加当前流动的时间
const currentDateTime = ref("");
let timeInterval: ReturnType<typeof setInterval> | null = null;

// 更新当前时间的函数
const updateCurrentTime = () => {
  currentDateTime.value = formatDateTime(Date.now());
};

// 存储所有患者信息
const patientsList = ref<Array<{ patientId: number; patientName: string }>>([]);

// 在输入框获得焦点时也尝试加载数据
const onPatientInputFocus = () => {
  console.log("患者输入框获得焦点");
  if (patientsList.value.length === 0) {
    console.log("尝试加载患者列表...");
    fetchPatients();
  }
};

// 获取所有患者信息
const fetchPatients = async () => {
  console.log("开始获取患者列表...");

  // 添加一些测试数据，以防API暂时不工作
  const testPatients = [
    { patientId: 1, patientName: "张三" },
    { patientId: 2, patientName: "李四" },
    { patientId: 3, patientName: "王五" },
  ];

  try {
    const response = await getAllPatientsName();
    console.log("API返回原始患者数据:", response);

    if (response && Array.isArray(response) && response.length > 0) {
      patientsList.value = response.map((patient: any) => ({
        patientId: patient.patientId,
        patientName: patient.patientName,
      }));
      console.log("获取患者列表成功，数量:", patientsList.value.length);
      return Promise.resolve(response);
    } else {
      console.warn("API未返回有效患者数据，使用测试数据");
      patientsList.value = testPatients;
      return Promise.resolve(testPatients);
    }
  } catch (error) {
    console.error("获取患者列表失败", error);
    console.warn("使用测试数据代替");
    patientsList.value = testPatients;
    return Promise.resolve(testPatients);
  }
};

// 查询过滤患者姓名
const queryPatientNames = (queryString: string, callback: (suggestions: any[]) => void) => {
  console.log("查询患者，查询字符串:", queryString, "当前列表长度:", patientsList.value.length);

  // 如果列表为空或长度为0，使用测试数据
  if (!patientsList.value || patientsList.value.length === 0) {
    console.log("患者列表为空，尝试加载...");
    fetchPatients().then(() => {
      console.log("加载后过滤患者");
      filterPatients(queryString, callback);
    });
  } else {
    console.log("使用现有患者列表过滤");
    filterPatients(queryString, callback);
  }
};

// 过滤患者数据
const filterPatients = (queryString: string, callback: (suggestions: any[]) => void) => {
  console.log("过滤患者，输入字符:", queryString);

  // 确保有至少一个患者数据
  if (!patientsList.value || patientsList.value.length === 0) {
    // 如果没有数据，返回测试数据
    const testPatients = [
      { patientId: 1, patientName: "张三" },
      { patientId: 2, patientName: "李四" },
      { patientId: 3, patientName: "王五" },
    ].map((patient) => ({
      value: patient.patientName,
      id: String(patient.patientId),
      label: `${patient.patientName}`,
    }));
    console.log("没有患者数据，使用测试数据");
    callback(testPatients);
    return;
  }

  // 如果查询字符串为空或未定义，返回所有患者
  if (!queryString) {
    const allPatients = patientsList.value.map((patient) => ({
      value: patient.patientName,
      id: String(patient.patientId || 0),
      label: `${patient.patientName}`,
    }));
    console.log("返回所有患者:", allPatients.length);
    callback(allPatients);
    return;
  }

  // 对患者名进行过滤，支持单个字符匹配
  const results = patientsList.value.filter((patient) => {
    if (!patient || !patient.patientName) return false;
    // 对患者名进行字符匹配，忽略大小写
    return patient.patientName.toLowerCase().includes(queryString.toLowerCase());
  });

  console.log("过滤后的结果数量:", results.length);

  // 转换为autocomplete所需格式
  const suggestions = results.map((patient) => ({
    value: patient.patientName,
    id: String(patient.patientId || 0),
    label: `${patient.patientName}`,
  }));

  console.log("返回的患者建议列表数量:", suggestions.length);
  callback(suggestions);
};

// 选择患者处理
const handlePatientSelect = (item: any) => {
  recordForm.patientName = item.value;
  console.log("已选择患者:", item);
};

// 科室选项列表
const departmentOptions = [
  { value: "内科", label: "内科" },
  { value: "外科", label: "外科" },
  { value: "妇产科", label: "妇产科" },
  { value: "儿科", label: "儿科" },
  { value: "眼科", label: "眼科" },
  { value: "口腔科", label: "口腔科" },
  { value: "耳鼻喉科", label: "耳鼻喉科" },
  { value: "皮肤科", label: "皮肤科" },
  { value: "神经科", label: "神经科" },
  { value: "精神心理科", label: "精神心理科" },
  { value: "肿瘤科", label: "肿瘤科" },
  { value: "中医科", label: "中医科" },
  { value: "急诊科", label: "急诊科" },
  { value: "检验科", label: "检验科" },
  { value: "放射科", label: "放射科" },
  { value: "麻醉科", label: "麻醉科" },
  { value: "整形科", label: "整形科" },
  { value: "营养科", label: "营养科" },
  { value: "康复科", label: "康复科" },
];

// 查询过滤科室
const queryDepartments = (queryString: string, callback: (suggestions: any[]) => void) => {
  const results = queryString ? departmentOptions.filter((dept) => dept.value.toLowerCase().includes(queryString.toLowerCase())) : departmentOptions;

  callback(results);
};

// 选择科室处理
const handleDepartmentSelect = (item: any) => {
  recordForm.department = item.value;
};

// 常见医院列表
const hospitalOptions = [
  { value: "北京协和医院", label: "北京协和医院" },
  { value: "首都医科大学附属北京天坛医院", label: "首都医科大学附属北京天坛医院" },
  { value: "北京大学第一医院", label: "北京大学第一医院" },
  { value: "北京大学人民医院", label: "北京大学人民医院" },
  { value: "北京大学第三医院", label: "北京大学第三医院" },
  { value: "中国医学科学院北京协和医院", label: "中国医学科学院北京协和医院" },
  { value: "中国医学科学院肿瘤医院", label: "中国医学科学院肿瘤医院" },
  { value: "首都医科大学附属北京友谊医院", label: "首都医科大学附属北京友谊医院" },
  { value: "首都医科大学宣武医院", label: "首都医科大学宣武医院" },
  { value: "北京中医药大学东直门医院", label: "北京中医药大学东直门医院" },
  { value: "复旦大学附属中山医院", label: "复旦大学附属中山医院" },
  { value: "复旦大学附属华山医院", label: "复旦大学附属华山医院" },
  { value: "上海交通大学医学院附属瑞金医院", label: "上海交通大学医学院附属瑞金医院" },
  { value: "上海交通大学医学院附属仁济医院", label: "上海交通大学医学院附属仁济医院" },
  { value: "中山大学附属第一医院", label: "中山大学附属第一医院" },
];

// 查询过滤医院
const queryHospitals = (queryString: string, callback: (suggestions: any[]) => void) => {
  const results = queryString ? hospitalOptions.filter((hospital) => hospital.value.toLowerCase().includes(queryString.toLowerCase())) : hospitalOptions;

  callback(results);
};

// 选择医院处理
const handleHospitalSelect = (item: any) => {
  recordForm.hospitalName = item.value;
};

const handleSearch = async () => {
  if (searchText.value == "") {
    ElMessage.error("请输入病历ID");
    return;
  }

  try {
    const recordId = parseInt(searchText.value);
    if (isNaN(recordId)) {
      ElMessage.error("病历ID必须是数字");
      return;
    }

    // 临时尝试使用其他API方法获取病历详情
    loading.value = true;
    console.log(`尝试搜索病历，ID: ${recordId}, 用户ID: ${userId}`);

    // 首先尝试使用getMedicalRecord获取病历
    const res = await getMedicalRecordByIdentityNumber(recordId);
    console.log("病历查询结果:", res); // 添加日志查看响应结构

    // 确保res不为空且有数据
    if (res.code === 200) {
      console.log("病历查询结果:", res); // 添加日志查看响应结构
      // 重置表单，确保没有旧数据
      resetRecordForm();

      // 直接设置属性而不是使用Object.assign
      recordForm.recordId = res.recordId;
      recordForm.patientName = res.patientName || "";
      recordForm.doctorName = res.doctorName || "";
      recordForm.hospitalName = res.hospitalName || "";
      recordForm.department = res.department || "";
      recordForm.registrationInfo = res.registrationInfo || "";
      recordForm.pastMedicalHistory = res.pastMedicalHistory || "";
      recordForm.currentMedicalHistory = res.currentMedicalHistory || "";
      recordForm.isFilled = res.isFilled || false;
      recordForm.createdAt = res.createTime || Date.now();

      // 设置视图状态
      viewOnly.value = res.isFilled;
      dialogTitle.value = "病历详情";

      // 确保对话框可见
      dialogVisible.value = true;

      // 通知用户查询成功
      ElMessage.success("查询病历成功");
    } else {
      ElMessage.error("搜索失败，未找到病历信息");
    }
  } catch (error) {
    console.error("搜索病历出错:", error);
    ElMessage.error("搜索失败");
  } finally {
    loading.value = false;
  }
};

const handleSizeChange = (val: number) => {
  pageSize.value = val;
  getMedicalRecord();
};

const handleCurrentChange = (val: number) => {
  currentPage.value = val;
  getMedicalRecord();
};

const statusLabel = (s?: string) => {
  const map: Record<string, string> = { DRAFT: "草稿", COMPLETED: "已完成", SIGNED: "已签署", EVIDENCED: "已存证", VOID: "已作废" };
  return map[s || ""] || s || "未知";
};
const statusTagType = (s?: string) => {
  const map: Record<string, string> = { DRAFT: "info", COMPLETED: "", SIGNED: "warning", EVIDENCED: "success", VOID: "danger" };
  return (map[s || ""] || "info") as any;
};
// 动作权限由后端按「主治医生本人 + 状态机」算好（canSign/canEvidence），
// 前端不再复制一份状态机，避免两边判断漂移。
const canSign = (row: any) => row?.canSign === true;
const canEvidence = (row: any) => row?.canEvidence === true;
// 被患者显式授权而进入列表的病历：主治医生不是当前登录医生，后端下发 canEdit=false，
// 界面上必须标出来，否则医生会以为这份病历坏了（或以为自己有写权限）。
const isAuthorizedReadonly = (row: any) => row?.canEdit === false && userId > 0 && Number(row?.doctorId) !== userId;
const evidenceButtonText = (row: any) => (row?.evidenceStatus === "FAILED" ? "重试存证" : "上链存证");

const verifyResult = ref<MedicalVerifyResult | null>(null);
const verifyDialogVisible = ref(false);

const shortHash = (h?: string) => (h && h.length > 12 ? h.slice(0, 10) + "…" : h || "");
const formatEvidenceTime = (ts: number) => new Date(ts * 1000).toLocaleString();

const signRecord = async (row: any) => {
  try {
    const res = await signMedicalRecord(Number(row.recordId));
    if (res && res.code === 200) {
      ElMessage.success(res.msg || "签署成功");
      getMedicalRecord();
    } else {
      ElMessage.error(res?.msg || "签署失败");
    }
  } catch (e: any) {
    ElMessage.error(e?.message || "签署失败");
  }
};

const EVIDENCE_NOTICE =
  "存证前告知：病历正文（三段文本、诊断、版本快照）加密保存在链下数据库（ENC:v1）。本次上链仅写入最小存证字段：recordId、versionNo、contentHash、医生签名、公钥，以及提交者与时间元数据；链上不包含病历正文/诊断明文。";

const evidenceRecord = async (row: any) => {
  try {
    await ElMessageBox.confirm(EVIDENCE_NOTICE, "上链存证告知", {
      confirmButtonText: "我已知悉，继续存证",
      cancelButtonText: "取消",
      type: "warning",
    });
  } catch {
    return;
  }
  try {
    const res = await evidenceMedicalRecord(Number(row.recordId));
    if (res && res.code === 200) {
      ElMessage.success(res.msg || (res.idempotent ? "已存在存证（幂等）" : "存证成功"));
      getMedicalRecord();
    } else {
      ElMessage.error(res?.msg || "存证失败，可重试");
    }
  } catch (e: any) {
    ElMessage.error(e?.message || "存证失败，可重试");
  }
};

const verifyRecord = async (row: any) => {
  try {
    const res = await verifyMedicalRecord(Number(row.recordId));
    verifyResult.value = res;
    verifyDialogVisible.value = true;
    if (res && res.code !== 200) ElMessage.warning(res.msg || "验真返回异常");
  } catch (e: any) {
    ElMessage.error(e?.message || "验真失败");
  }
};

const completeRecord = (row: any) => {
  ElMessageBox.confirm("确认完成此病历?", "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  }).then(async () => {
    try {
      const recordId = parseInt(row.recordId);
      const response = await completeMedicalRecord(recordId);
      console.log("完成病历响应:", response); // 查看响应结构

      if (response && response.code === 200) {
        ElMessage.success("病历已完成");
        getMedicalRecord();
      } else {
        ElMessage.error(response?.msg || "操作失败");
      }
    } catch (error) {
      ElMessage.error("操作失败");
    }
  });
};

const openFillInDialog = () => {
  resetRecordForm();
  appointmentOptions.value = [];
  fetchAppointmentOptions();
  dialogTitle.value = "填写病历";
  viewOnly.value = false;
  dialogVisible.value = true;

  // 启动时间流逝效果
  updateCurrentTime(); // 立即更新一次
  if (timeInterval) clearInterval(timeInterval);
  timeInterval = setInterval(updateCurrentTime, 1000); // 每秒更新一次
};

// 表单验证规则
const rules = {
  patientName: [{ required: true, message: "请输入患者姓名", trigger: "blur" }],
  doctorName: [{ required: true, message: "请输入医生姓名", trigger: "blur" }],
  hospitalName: [{ required: true, message: "请输入医院名称", trigger: "blur" }],
  department: [{ required: true, message: "请输入科室", trigger: "blur" }],
};

const saveRecord = async () => {
  if (!recordFormRef.value) return;

  try {
    await recordFormRef.value.validate(async (valid) => {
      if (valid) {
        // 确保patientName是字符串类型
        if (typeof recordForm.patientName !== "string") {
          recordForm.patientName = String(recordForm.patientName);
        }

        // 确保doctorName是字符串类型
        if (typeof recordForm.doctorName !== "string") {
          recordForm.doctorName = String(recordForm.doctorName);
        }

        // 获取当前时间戳，用于发送到后端
        const currentTimestamp = Date.now();

        if (dialogTitle.value === "填写病历") {
          if (!recordForm.appointmentId) {
            ElMessage.warning("请先选择要关联的就诊预约");
            return;
          }
          // 归属与机构快照由后端从预约读取，这里只提交预约 ID 与临床内容
          normalizeDiagnosisDraft();
          const response = await createMedicalRecord(
            recordForm.appointmentId,
            recordForm.registrationInfo,
            recordForm.pastMedicalHistory,
            recordForm.currentMedicalHistory,
            recordForm.diagnoses
          );
          console.log("创建病历响应:", response); // 查看响应结构

          if (response && response.code === 200) {
            ElMessage.success("病历填写成功");
            dialogVisible.value = false;
            getMedicalRecord();
            resetRecordForm();
          } else {
            ElMessage.error((response && response.msg) || "病历填写失败");
          }
        } else {
          // 更新现有病历，使用当前时间戳
          recordForm.createdAt = currentTimestamp;
          normalizeDiagnosisDraft();
          const response = await updateMedicalRecord(
            recordForm.recordId,
            recordForm.hospitalName,
            recordForm.department,
            recordForm.registrationInfo,
            recordForm.pastMedicalHistory,
            recordForm.currentMedicalHistory,
            currentTimestamp, // 发送时间戳到后端
            recordForm.diagnoses
          );
          console.log("更新病历响应:", response); // 查看响应结构

          if (response && response.code === 200) {
            ElMessage.success("病历详情保存成功");
            dialogVisible.value = false;
            getMedicalRecord();
            resetRecordForm();
          } else {
            ElMessage.error("病历详情保存失败");
          }
        }

        // 对话框关闭时清除定时器
        if (timeInterval) {
          clearInterval(timeInterval);
          timeInterval = null;
        }
      } else {
        ElMessage.warning("请填写完整病历信息并确保格式正确");
      }
    });
  } catch (error) {
    ElMessage.error("填写病历失败");
  }
};

const EditRecord = async (row: any) => {
  try {
    const detail = await getMedicalRecordByIdentityNumber(row.recordId);
    const source = detail && typeof detail === "object" ? (detail as any) : row;
    Object.assign(recordForm, {
      recordId: source.recordId ?? row.recordId,
      appointmentId: 0,
      patientName: typeof source.patientName === "number" ? String(source.patientName) : (source.patientName ?? ""),
      doctorName: typeof source.doctorName === "number" ? String(source.doctorName) : (source.doctorName ?? ""),
      hospitalName: source.hospitalName ?? "",
      department: source.department ?? "",
      registrationInfo: source.registrationInfo ?? "",
      pastMedicalHistory: source.pastMedicalHistory ?? "",
      currentMedicalHistory: source.currentMedicalHistory ?? "",
      diagnoses: Array.isArray(source.diagnoses)
        ? source.diagnoses.map((d: any) => ({
            diagnosisName: d?.diagnosisName ?? "",
            diagnosisCode: d?.diagnosisCode ?? "",
            primary: d?.primary === true,
          }))
        : [],
      templateVersion: source.templateVersion ?? ((source.canonicalVersion ?? 1) >= 2 ? "outpatient-v1" : undefined),
      canonicalVersion: source.canonicalVersion,
      isFilled: source.isFilled ?? row.isFilled,
      createdAt:
        source.createTime ??
        (row.createTime && typeof row.createTime === "string" && !isNaN(Date.parse(row.createTime))
          ? Date.parse(row.createTime)
          : row.createdAt || Date.now()),
    });
    viewOnly.value = !(source.canEdit === true);
  } catch (error) {
    console.error("加载病历详情失败，回退列表行数据", error);
    Object.assign(recordForm, {
      recordId: row.recordId,
      appointmentId: 0,
      patientName: typeof row.patientName === "number" ? String(row.patientName) : row.patientName,
      doctorName: typeof row.doctorName === "number" ? String(row.doctorName) : row.doctorName,
      hospitalName: row.hospitalName,
      department: row.department,
      registrationInfo: row.registrationInfo,
      pastMedicalHistory: row.pastMedicalHistory,
      currentMedicalHistory: row.currentMedicalHistory,
      diagnoses: Array.isArray((row as any).diagnoses) ? (row as any).diagnoses : [],
      templateVersion: (row as any).templateVersion,
      canonicalVersion: (row as any).canonicalVersion,
      isFilled: row.isFilled,
      createdAt:
        row.createTime && typeof row.createTime === "string" && !isNaN(Date.parse(row.createTime))
          ? Date.parse(row.createTime)
          : row.createdAt || Date.now(),
    });
    viewOnly.value = !((row as any).canEdit === true);
  }
  syncPrimaryDiagnosisIndex();
  dialogTitle.value = "病历详情";
  dialogVisible.value = true;
};

const deleteRecord = async (row: any) => {
  if (!row.isFilled) {
    ElMessage.warning("只能删除已完成的病历");
    return;
  }

  ElMessageBox.confirm("确认删除此病历?", "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  }).then(async () => {
    try {
      const recordId = parseInt(row.recordId);
      const response = await deleteMedicalRecord(recordId);

      if (response.code === 200) {
        ElMessage.success("删除成功");
        getMedicalRecord();
      } else {
        ElMessage.error(response?.msg || "删除失败");
      }
    } catch (error) {
      ElMessage.error("删除失败");
    }
  });
};

const formatDateTime = (timestamp: number) => {
  if (!timestamp) return "";
  const date = new Date(timestamp);
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  const hours = String(date.getHours()).padStart(2, "0");
  const minutes = String(date.getMinutes()).padStart(2, "0");
  const seconds = String(date.getSeconds()).padStart(2, "0");
  return `${year}-${month}-${day} ${hours}:${minutes}:${seconds}`;
};

const getMedicalRecord = async () => {
  try {
    loading.value = true;
    const res = await getMedicalRecordList();
    console.log("获取病历列表响应:", res);
    tableData.value = res.map((record: any) => ({
      ...record,
      createTime: formatDateTime(record.createTime),
    }));
  } catch (error) {
    console.error("获取病历列表失败:", error);
    ElMessage.error("获取病历列表失败");
  } finally {
    loading.value = false;
  }
};

const resetRecordForm = () => {
  // Reset form fields
  Object.assign(recordForm, {
    recordId: 0,
    appointmentId: 0,
    patientName: "",
    doctorName: localStorage.getItem("name") || "", // 默认为当前登录医生
    hospitalName: "",
    department: "",
    registrationInfo: "",
    pastMedicalHistory: "",
    currentMedicalHistory: "",
    diagnoses: [],
    templateVersion: "outpatient-v1",
    canonicalVersion: undefined,
    isFilled: false,
    createdAt: 0,
  });
  primaryDiagnosisIndex.value = -1;
};

// 在关闭对话框时清除定时器
const closeDialog = () => {
  if (timeInterval) {
    clearInterval(timeInterval);
    timeInterval = null;
  }
  resetRecordForm();
};

// 处理表格多选
const handleSelectionChange = (selection: any[]) => {
  selectedRows.value = selection;
};

// 批量删除
const handleBatchDelete = () => {
  if (selectedRows.value.length === 0) {
    ElMessage.warning("请选择要删除的病历");
    return;
  }

  // 过滤出已完成的病历
  const completedRecords = selectedRows.value.filter((row) => row.isFilled);
  if (completedRecords.length === 0) {
    ElMessage.warning("只能删除已完成的病历");
    return;
  }

  if (isDeleting.value) {
    ElMessage.warning("正在处理删除请求，请稍候...");
    return;
  }

  ElMessageBox.confirm(`确定要删除选中的 ${completedRecords.length} 条已完成的病历记录吗？`, "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  })
    .then(async () => {
      isDeleting.value = true;
      const failedDeletions: number[] = [];

      try {
        // 串行处理删除请求
        for (const row of completedRecords) {
          let retryCount = 0;
          const maxRetries = 3;

          while (retryCount < maxRetries) {
            try {
              await deleteMedicalRecord(row.recordId);
              // 增加延迟时间到1秒
              await new Promise((resolve) => setTimeout(resolve, 1000));
              break; // 如果成功，跳出重试循环
            } catch (error) {
              retryCount++;
              if (retryCount === maxRetries) {
                console.error(`删除病历 ${row.recordId} 失败，已重试${maxRetries}次:`, error);
                failedDeletions.push(row.recordId);
              } else {
                // 如果失败且还有重试机会，等待2秒后重试
                await new Promise((resolve) => setTimeout(resolve, 2000));
              }
            }
          }
        }

        if (failedDeletions.length === 0) {
          ElMessage.success("批量删除成功");
        } else {
          ElMessage.warning(`部分删除成功，${failedDeletions.length} 条记录删除失败，请稍后重试`);
        }

        // 等待一段时间后再刷新列表
        await new Promise((resolve) => setTimeout(resolve, 1000));
        getMedicalRecord(); // 刷新列表
        selectedRows.value = []; // 清空选中项
      } catch (error) {
        ElMessage.error("批量删除失败，请稍后重试");
        console.error("批量删除失败:", error);
      } finally {
        isDeleting.value = false;
      }
    })
    .catch(() => {
      // 用户取消删除操作
    });
};

onMounted(() => {
  getMedicalRecord();
  loadDiagnosisDictionary();
  // fetchPatients(); // 不再需要在挂载时获取患者列表

  // 初始化重置表单
  resetRecordForm();

  // 设置更新时间的定时器
  updateCurrentTime();
});

// 在组件卸载时清除定时器
onUnmounted(() => {
  if (timeInterval) {
    clearInterval(timeInterval);
  }
});
</script>

<style scoped>
.medical-records {
  padding: 20px;
  background: linear-gradient(135deg, #ffffff 0%, #f8faff 100%);
  border-radius: 15px;
  position: relative;
  overflow: hidden;
}

.medical-records::before {
  content: "";
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(135deg, var(--primary-color), var(--secondary-color));
  border-radius: 3px;
}

/* 搜索区域样式 */
.search-section {
  display: flex;
  align-items: center;
  margin-bottom: 20px;
  padding: 20px;
  background: rgba(255, 255, 255, 0.9);
  border-radius: 12px;
  position: relative;
  border: 1px solid rgba(33, 150, 243, 0.1);
  box-shadow: 0 4px 20px rgba(149, 157, 165, 0.1);
}

/* 添加科技感装饰线条 */
/* .search-section::before {
    content: '';
    position: absolute;
    top: 0;
    left: 20px;
    width: 60px;
    height: 3px;
    background: linear-gradient(90deg, #2196F3, transparent);
}

.search-section::after {
    content: '';
    position: absolute;
    bottom: 0;
    right: 20px;
    width: 60px;
    height: 3px;
    background: linear-gradient(360deg, transparent, #2196F3);
} */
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
  background: linear-gradient(180deg, var(--primary-color), var(--secondary-color));
  border-radius: 2px;
}

.search-label {
  margin-right: 15px;
  font-size: 15px;
  font-weight: 500;
  color: #2c3e50;
  position: relative;
  padding-left: 12px;
}

.search-input {
  display: flex;
  gap: 10px;
  flex: 1;
}

.add-button {
  padding: 12px 25px;
  border-radius: 8px;
  font-size: 15px;
  font-weight: 500;
  transition: all 0.3s ease;
  background: linear-gradient(135deg, var(--primary-color), var(--secondary-color));
  border: none;
  color: white;
  position: relative;
  overflow: hidden;
  margin-left: 10px;
}

.search-button::after {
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

.search-button {
  padding: 12px 25px;
  border-radius: 8px;
  font-size: 15px;
  font-weight: 500;
  transition: all 0.3s ease;
  background: linear-gradient(135deg, var(--primary-color), var(--secondary-color));
  border: none;
  color: white;
  position: relative;
  overflow: hidden;
  /* height: 100%; */
}

.add-button:hover,
.search-button:hover {
  transform: translateY(-2px);
  box-shadow: 0 5px 15px rgba(255, 255, 255, 0.1);
  /* height: 100%; */
}

.add-button::after,
.search-button::after {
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

:deep(.el-input-group__append) {
  background: linear-gradient(135deg, var(--primary-color), var(--secondary-color));
  border: none;
  padding: 0;
}

:deep(.el-input-group__append .el-button) {
  border: none;
  margin: 0;
  background: transparent;
  color: white;
  padding: 0 20px;
  height: 100%;
}

:deep(.el-input-group__append .el-button:hover) {
  background: rgba(255, 255, 255, 0.1);
}

:deep(.el-input__wrapper) {
  box-shadow: 0 4px 15px rgba(74, 158, 92, 0.08);
  width: 100%;
}

:deep(.el-input__inner) {
  height: 40px;
  transition: all 0.3s ease;
}

:deep(.el-input__inner:focus) {
  border-color: var(--primary-color);
  box-shadow: 0 0 8px rgba(74, 158, 92, 0.2);
}

:deep(.el-table) {
  background: transparent;
  border-radius: 12px;
  overflow: hidden;
}

:deep(.el-table__header) {
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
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

/* 按钮样式 */
:deep(.el-button) {
  border-radius: 6px;
  transition: all 0.3s ease;
  position: relative;
  overflow: hidden;
}

:deep(.el-button--primary) {
  background: linear-gradient(135deg, var(--primary-color), var(--secondary-color));
  border: none;
}

:deep(.el-button--primary:hover) {
  transform: translateY(-2px);
  box-shadow: 0 4px 12px rgba(74, 158, 92, 0.2);
}

/* 分页样式 */
.pagination {
  margin-top: 20px;
  padding: 15px;
  display: flex;
  justify-content: flex-end;
  background: linear-gradient(135deg, #ffffff 0%, #f8faff 100%);
  border-radius: 12px;
  box-shadow: 0 4px 15px rgba(74, 158, 92, 0.08);
}

/* 对话框样式 */
:deep(.el-dialog) {
  border-radius: 15px;
  overflow: hidden;
}

:deep(.el-dialog__header) {
  background: linear-gradient(135deg, #f8faff 0%, #f0f2f5 100%);
  padding: 20px;
  margin: 0;
  position: relative;
}

:deep(.el-dialog__header::before) {
  content: "";
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
}

/* 描述列表样式 */
:deep(.el-descriptions) {
  padding: 20px;
}

:deep(.el-descriptions__cell) {
  background: linear-gradient(135deg, #ffffff 0%, #f8faff 100%);
}

/* 添加科技感装饰元素 */
/* .medical-records::after {
    content: '';
    position: absolute;
    right: -50px;
    bottom: -50px;
    width: 200px;
    height: 200px;
    background: linear-gradient(45deg, rgba(74, 158, 92, 0.05), rgba(33, 150, 243, 0.05));
    clip-path: polygon(50% 0%, 100% 25%, 100% 75%, 50% 100%, 0% 75%, 0% 25%);
    z-index: 0;
} */

/* 标签样式 */
:deep(.el-tag) {
  border-radius: 4px;
}

:deep(.el-tag--success) {
  background: linear-gradient(135deg, var(--primary-color), var(--secondary-color));
  border: none;
  color: white;
}

:deep(.el-tag--info) {
  background: linear-gradient(135deg, #90a4ae 0%, #b0bec5 100%);
  border: none;
  color: white;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

/* 添加区块链地址格式提示样式 */
.form-tip {
  font-size: 12px;
  color: #909399;
  margin-top: 4px;
  line-height: 1.2;
}

/* 去除内嵌表单项的边距 */
.no-margin {
  margin: 0 !important;
}

/* 表单验证状态样式 */
:deep(.el-form-item.is-error .el-input__wrapper) {
  box-shadow: 0 0 0 1px #f56c6c !important;
}

:deep(.el-form-item.is-success .el-input__wrapper) {
  box-shadow: 0 0 0 1px #67c23a !important;
}
</style>
