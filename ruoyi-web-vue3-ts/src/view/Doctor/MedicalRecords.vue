<template>
  <div class="medical-records medical-page">
    <MedicalPageHeader title="病历管理" description="按病历 ID 查询，查看临床内容与可信状态。仅对后端允许操作的病历展示对应入口。" />
    <div class="medical-search record-search">
      <el-input v-model="searchText" placeholder="请输入病历ID" clearable class="search-input" @keyup.enter="handleSearch" />
      <el-button type="primary" @click="handleSearch">搜索病历</el-button>
      <el-button type="primary" plain @click="openFillInDialog">填写病历</el-button>
      <el-button type="danger" plain :disabled="!selectedRows.length" @click="handleBatchDelete">批量删除</el-button>
      <span class="medical-search__summary">共 {{ total }} 条病历</span>
    </div>

    <el-card shadow="never" class="medical-panel medical-panel--table">
    <el-table :data="tableData" row-key="recordId" border class="medical-data" style="width: 100%" @selection-change="handleSelectionChange">
      <el-table-column type="selection" width="44" />
      <el-table-column prop="recordId" label="病历ID" min-width="80" />
      <el-table-column label="患者 / 医生" min-width="124">
        <template #default="scope">
          <div class="medical-cell-stack">
            <span class="medical-cell-primary">{{ scope.row.patientName }}</span>
            <span class="medical-cell-secondary">医生：{{ scope.row.doctorName }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="医院 / 科室" min-width="132">
        <template #default="scope">
          <div class="medical-cell-stack">
            <span class="medical-cell-primary">{{ scope.row.hospitalName }}</span>
            <span class="medical-cell-secondary">科室：{{ scope.row.department }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="访问来源" width="116">
        <template #default="scope">
          <el-tag v-if="isAuthorizedReadonly(scope.row)" type="warning" size="small">患者授权</el-tag>
          <el-tag v-else-if="scope.row.canEdit === false" type="info" size="small">主治（只读）</el-tag>
          <el-tag v-else type="success" size="small">主治</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" min-width="160">
        <template #default="scope">
          <span class="medical-cell-date">{{ scope.row.createTime }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="isFilled" label="病历状态" width="112">
        <template #default="scope">
          <div class="medical-cell-stack">
            <el-tag :type="scope.row.isFilled ? 'success' : 'info'">
              {{ scope.row.isFilled ? "已完成" : "未完成" }}
            </el-tag>
            <span class="medical-cell-secondary">
              <template v-if="(scope.row.canonicalVersion ?? 1) >= 2">规范化 v{{ scope.row.canonicalVersion }}</template>
              <template v-else>v{{ scope.row.canonicalVersion ?? 1 }} · 旧版病历</template>
            </span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="可信状态" width="146">
        <template #default="scope">
          <el-tag :type="statusTagType(scope.row.status)" size="small">
            {{ statusLabel(scope.row.status) }}
          </el-tag>
          <el-tag v-if="scope.row.evidenceStatus === 'FAILED'" type="danger" size="small" style="margin-left: 4px">存证失败</el-tag>
          <div v-if="scope.row.txHash" class="tx-hash" :title="scope.row.txHash">tx: {{ shortHash(scope.row.txHash) }}</div>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="168" fixed="right">
        <template #default="scope">
          <div class="record-operator">
            <div v-if="scope.row.canEdit" class="record-actions">
              <el-button type="primary" link @click="completeRecord(scope.row)">完成</el-button>
              <el-button type="primary" link @click="EditRecord(scope.row)">编辑</el-button>
              <el-button type="danger" link :disabled="!scope.row.isFilled" @click="deleteRecord(scope.row)">删除</el-button>
            </div>
            <span v-else class="record-readonly">只读</span>
            <div class="record-actions">
              <el-button
                v-if="canSign(scope.row)"
                type="warning"
                link
                :loading="isSignPending(scope.row)"
                :disabled="isRecordActionPending(scope.row)"
                @click="signRecord(scope.row)"
              >签署</el-button>
              <el-button
                v-if="canEvidence(scope.row)"
                type="success"
                link
                :loading="isEvidencePending(scope.row)"
                :disabled="isRecordActionPending(scope.row)"
                @click="evidenceRecord(scope.row)"
              >{{ evidenceButtonText(scope.row) }}</el-button>
              <el-button type="primary" link @click="verifyRecord(scope.row)">验真</el-button>
            </div>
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
    </el-card>

    <el-dialog v-model="dialogVisible" class="record-dialog" :title="dialogTitle" width="min(820px, calc(100vw - 32px))" @close="closeDialog">
      <el-form ref="recordFormRef" :model="recordForm" :rules="rules">
        <el-descriptions :column="compactDialog ? 1 : 2" border>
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
            <el-form-item prop="patientName" label-width="0">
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
            </el-form-item>
          </el-descriptions-item>

          <el-descriptions-item label="医院名称">
            <el-form-item prop="hospitalName" label-width="0">
              <el-autocomplete
                v-model="recordForm.hospitalName"
                :fetch-suggestions="queryHospitals"
                placeholder="请输入或选择医院"
                clearable
                :disabled="viewOnly || dialogTitle === '填写病历'"
                @select="handleHospitalSelect"
              ></el-autocomplete>
            </el-form-item>
          </el-descriptions-item>
          <el-descriptions-item label="科室">
            <el-form-item prop="department" label-width="0">
              <el-autocomplete
                v-model="recordForm.department"
                :fetch-suggestions="queryDepartments"
                placeholder="请输入或选择科室"
                clearable
                :disabled="viewOnly || dialogTitle === '填写病历'"
                @select="handleDepartmentSelect"
              ></el-autocomplete>
            </el-form-item>
          </el-descriptions-item>
          <el-descriptions-item label="医生姓名">
            <el-form-item prop="doctorName" label-width="0">
              <el-input v-model="recordForm.doctorName" :disabled="viewOnly || dialogTitle === '填写病历'" />
            </el-form-item>
          </el-descriptions-item>

          <el-descriptions-item label="挂号信息">
            <el-input v-model="recordForm.registrationInfo" type="textarea" :rows="2" :disabled="viewOnly" />
          </el-descriptions-item>
          <el-descriptions-item label="既往病史">
            <el-input v-model="recordForm.pastMedicalHistory" type="textarea" :rows="3" :disabled="viewOnly" />
          </el-descriptions-item>
        </el-descriptions>
        <!-- 多条诊断需要完整行宽，避免在双列表中挤压表格和输入控件。 -->
        <section class="diagnosis-field" aria-label="诊断列表">
          <div class="diagnosis-field-label">诊断列表</div>
          <div class="diagnosis-panel">
              <div class="diagnosis-head">
                <span class="diagnosis-hint">门诊模板 outpatient-v1；最多 10 条；完成/签署前至少 1 条且恰好 1 条主要诊断（草稿可暂存空/不完整）。</span>
                <el-button v-if="!viewOnly" type="primary" link @click="addDiagnosis">新增诊断</el-button>
              </div>
              <el-table :data="recordForm.diagnoses" border size="small" style="width: 100%">
                <el-table-column label="主要" width="70" align="center">
                  <template #default="scope">
                    <el-radio v-model="primaryDiagnosisIndex" :value="scope.$index" :disabled="viewOnly" @change="markPrimary(scope.$index)">主</el-radio>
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
        </section>
        <el-descriptions :column="compactDialog ? 1 : 2" border>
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
          <el-button v-if="!viewOnly" type="primary" @click="saveRecord">保存</el-button>
        </span>
      </template>
    </el-dialog>

    <MedicalVerifyDialog v-model="verifyDialogVisible" :verify-result="verifyResult" show-recomputed-hash />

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
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { useMediaQuery } from "@/utils/responsive";
import MedicalVerifyDialog from "../../components/MedicalVerifyDialog.vue";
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
const compactDialog = useMediaQuery("(max-width: 600px)");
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

// #125：按病历记录在途动作。按钮与函数入口共用这份状态，连点不会重复发请求；
// 失败、取消确认框或超时都必须在 finally 里释放。超时兜底防止底层请求永不 settle。
const RECORD_ACTION_TIMEOUT_MS = 30000;
const pendingSignRecordIds = reactive(new Set<string>());
const pendingEvidenceRecordIds = reactive(new Set<string>());
const actionKeyOf = (row: any) => String(row?.recordId);
const isSignPending = (row: any) => pendingSignRecordIds.has(actionKeyOf(row));
const isEvidencePending = (row: any) => pendingEvidenceRecordIds.has(actionKeyOf(row));
const isRecordActionPending = (row: any) => isSignPending(row) || isEvidencePending(row);
const withRecordActionTimeout = <T,>(request: Promise<T>, timeoutMessage: string): Promise<T> => {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timeout = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(new Error(timeoutMessage)), RECORD_ACTION_TIMEOUT_MS);
  });
  return Promise.race([request, timeout]).finally(() => {
    if (timer !== undefined) clearTimeout(timer);
  });
};

const verifyResult = ref<MedicalVerifyResult | null>(null);
const verifyDialogVisible = ref(false);

const shortHash = (h?: string) => (h && h.length > 12 ? h.slice(0, 10) + "…" : h || "");

const signRecord = async (row: any) => {
  const key = actionKeyOf(row);
  if (isRecordActionPending(row)) return;
  pendingSignRecordIds.add(key);
  try {
    const res = await withRecordActionTimeout(signMedicalRecord(Number(row.recordId)), "签署请求超时，请稍后重试");
    if (res && res.code === 200) {
      ElMessage.success(res.msg || "签署成功");
      getMedicalRecord();
    } else {
      ElMessage.error(res?.msg || "签署失败");
    }
  } catch (e: any) {
    ElMessage.error(e?.message || "签署失败");
  } finally {
    pendingSignRecordIds.delete(key);
  }
};

const EVIDENCE_NOTICE =
  "存证前告知：病历正文（三段文本、诊断、版本快照）在本院链下数据库中以 ENC:v1 密文保存；尚未完成加密迁移的历史记录可能仍以明文保存，请先完成迁移后再存证。本次上链仅写入病历内容的摘要 contentHash（无法直接解码还原病历原文，但他人可将猜测的候选内容计算哈希后与 contentHash 比对，从而识别原文），以及 recordId、versionNo、医生签名、公钥、提交者与时间元数据；链上不包含病历正文/诊断明文。当前存证合约中已写入的每条记录不可删除或修改。";

const evidenceRecord = async (row: any) => {
  const key = actionKeyOf(row);
  if (isRecordActionPending(row)) return;
  // 确认框期间也保持 busy：连点只弹一个确认框，取消或失败后在 finally 释放。
  pendingEvidenceRecordIds.add(key);
  try {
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
      const res = await withRecordActionTimeout(
        evidenceMedicalRecord(Number(row.recordId)),
        "存证请求超时，请稍后重试"
      );
      if (res && res.code === 200) {
        ElMessage.success(res.msg || (res.idempotent ? "已存在存证（幂等）" : "存证成功"));
        getMedicalRecord();
      } else {
        ElMessage.error(res?.msg || "存证失败，可重试");
      }
    } catch (e: any) {
      ElMessage.error(e?.message || "存证失败，可重试");
    }
  } finally {
    pendingEvidenceRecordIds.delete(key);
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

  // 校验失败时 Element Plus 会拒绝 Promise，且不会执行后续请求。
  const valid = await recordFormRef.value.validate().catch(() => false);
  if (!valid) {
    ElMessage.warning("请填写完整病历信息并确保格式正确");
    return;
  }

  try {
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
    // 当前列表接口一次返回全部记录；摘要与分页总数直接使用真实返回的行数。
    total.value = tableData.value.length;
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
.record-search .search-input {
  width: 280px;
  flex: 0 1 280px;
}

.record-search .medical-search__summary {
  margin-left: auto;
}

.record-operator {
  display: grid;
  justify-items: start;
  gap: 4px;
  width: fit-content;
  min-width: 0;
}

.record-readonly {
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
}

.record-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px 12px;
  min-height: 24px;
}

.record-actions .el-button {
  margin-left: 0;
  padding: 0;
}

.medical-records .tx-hash {
  overflow: hidden;
  margin-top: 4px;
  color: var(--medical-text-secondary);
  font-size: 12px;
  line-height: 18px;
  text-overflow: ellipsis;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

/* 电子病历表单较宽，固定标签列，避免自动表格布局挤压输入控件。 */
:global(.record-dialog .el-descriptions) {
  padding: 0;
}

:global(.record-dialog .el-descriptions__table) {
  width: 100%;
  table-layout: fixed;
}

:global(.record-dialog .el-descriptions__label) {
  width: 104px;
  white-space: nowrap;
}

.diagnosis-field {
  display: grid;
  grid-template-columns: 104px minmax(0, 1fr);
  width: 100%;
  box-sizing: border-box;
  margin-top: -1px;
  border: 1px solid var(--el-descriptions-table-border, var(--el-border-color-lighter));
  background: var(--el-fill-color-blank);
}

.diagnosis-field-label {
  padding: 12px;
  border-right: 1px solid var(--el-descriptions-table-border, var(--el-border-color-lighter));
  background: var(--el-fill-color-light);
  color: var(--medical-text);
  font-size: 14px;
  font-weight: 700;
  line-height: 22px;
}

.diagnosis-panel {
  min-width: 0;
  padding: 12px;
}

.diagnosis-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.diagnosis-hint {
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
}

.diagnosis-empty {
  margin-top: 8px;
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
}

@media (max-width: 720px) {
  .record-search .search-input {
    width: 100%;
    flex-basis: 100%;
  }

  .record-search .medical-search__summary {
    margin-left: 0;
  }

  :global(.record-dialog .el-descriptions__body .el-descriptions__table) {
    table-layout: auto;
  }

  :global(.record-dialog .diagnosis-field) {
    grid-template-columns: minmax(0, 1fr);
  }

  :global(.record-dialog .diagnosis-field-label) {
    padding: 8px 12px;
    border-right: 0;
    border-bottom: 1px solid var(--el-descriptions-table-border, var(--el-border-color-lighter));
  }

  :global(.record-dialog .diagnosis-head) {
    flex-wrap: wrap;
  }

  :global(.record-dialog .el-table__body-wrapper) {
    overflow-x: auto;
  }
}
</style>
