<template>
  <div class="admin-hospital medical-page">
    <MedicalPageHeader title="机构字典">
      <template #description>
        维护医院与科室字典：新增、编辑（名称/编码/排序）、启用与停用。停用只影响患者挂号下拉（仅返回启用项），历史挂号与病历里的名称快照和 ID 不受影响。
      </template>
    </MedicalPageHeader>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />

    <el-row :gutter="16" class="directory-grid">
      <!-- 两张表各自保留完整操作列；只有宽屏才并排，常规桌面纵向排列。 -->
      <el-col :xs="24" :xl="12">
        <el-card shadow="never" class="medical-panel">
          <template #header>
            <div class="card-header">
              <span>医院</span>
              <el-button type="primary" size="small" @click="openHospitalCreate">新增医院</el-button>
            </div>
          </template>

          <el-table v-loading="hospitalLoading" :data="hospitals" border class="medical-data">
            <el-table-column prop="hospitalName" label="医院名称" min-width="160" />
            <el-table-column prop="hospitalCode" label="编码" width="120" />
            <el-table-column prop="sortNo" label="排序" width="80" />
            <el-table-column label="状态" width="110">
              <template #default="scope">
                <el-switch
                  :model-value="scope.row.status === '0'"
                  :loading="savingKey === keyOf('hospital', scope.row.hospitalId)"
                  active-text="启用"
                  inactive-text="停用"
                  inline-prompt
                  @change="(value: string | number | boolean) => toggleHospital(scope.row, value)"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100">
              <template #default="scope">
                <el-button link type="primary" @click="openHospitalEdit(scope.row)">编辑</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>

      <el-col :xs="24" :xl="12">
        <el-card shadow="never" class="medical-panel department-panel">
          <template #header>
            <div class="card-header">
              <span class="department-title">科室<span v-if="currentHospitalName" class="department-name">{{ currentHospitalName }}</span></span>
              <span class="header-actions">
                <el-select v-model="selectedHospitalId" placeholder="选择医院" class="hospital-select" aria-label="选择科室所属医院" @change="loadDepartments">
                  <el-option v-for="item in hospitals" :key="item.hospitalId" :label="item.hospitalName" :value="item.hospitalId" />
                </el-select>
                <el-button type="primary" :disabled="!selectedHospitalId" @click="openDepartmentCreate">新增科室</el-button>
              </span>
            </div>
          </template>

          <el-empty v-if="!selectedHospitalId" description="先在左侧或上方选择一家医院" />
          <el-table v-else v-loading="departmentLoading" :data="departments" border class="medical-data">
            <el-table-column prop="departmentName" label="科室名称" min-width="140" />
            <el-table-column prop="departmentCode" label="编码" width="120" />
            <el-table-column prop="sortNo" label="排序" width="80" />
            <el-table-column label="状态" width="110">
              <template #default="scope">
                <el-switch
                  :model-value="scope.row.status === '0'"
                  :loading="savingKey === keyOf('department', scope.row.departmentId)"
                  active-text="启用"
                  inactive-text="停用"
                  inline-prompt
                  @change="(value: string | number | boolean) => toggleDepartment(scope.row, value)"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100">
              <template #default="scope">
                <el-button link type="primary" @click="openDepartmentEdit(scope.row)">编辑</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>

    <!-- 新增/编辑共用对话框：只提交名称、编码、排序，启停单独走开关 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="min(440px, calc(100vw - 32px))">
      <el-form :model="form" label-width="80px">
        <el-form-item :label="dialogKind === 'hospital' ? '医院名称' : '科室名称'" required>
          <el-input v-model.trim="form.name" placeholder="请输入名称" />
        </el-form-item>
        <el-form-item label="编码">
          <el-input v-model.trim="form.code" placeholder="可选，用于外部编码对齐" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortNo" :min="0" :step="1" controls-position="right" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitDialog">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { ElMessage } from "element-plus";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import {
  changeDepartmentStatus,
  changeHospitalStatus,
  createDepartment,
  createHospital,
  getDepartmentsForAdmin,
  getHospitalsForAdmin,
  updateDepartment,
  updateHospital,
} from "@/api/medical";
import type { DepartmentAdminItem, HospitalAdminItem } from "@/api/medical";
import { describeAdminApiError } from "./errorText";

type DialogKind = "hospital" | "department";

const hospitals = ref<HospitalAdminItem[]>([]);
const departments = ref<DepartmentAdminItem[]>([]);
const hospitalLoading = ref(false);
const departmentLoading = ref(false);
const errorText = ref("");
const savingKey = ref("");
const selectedHospitalId = ref<number>();

const dialogVisible = ref(false);
const dialogKind = ref<DialogKind>("hospital");
const dialogEditingId = ref<number>();
const submitting = ref(false);
const form = reactive<{ name: string; code: string; sortNo: number }>({
  name: "",
  code: "",
  sortNo: 0,
});

const dialogTitle = computed(() => {
  const entity = dialogKind.value === "hospital" ? "医院" : "科室";
  return (dialogEditingId.value ? "编辑" : "新增") + entity;
});

const currentHospitalName = computed(() => hospitals.value.find((item) => item.hospitalId === selectedHospitalId.value)?.hospitalName || "");

/** 同一时刻只允许一个开关在保存，用 kind+id 区分 */
function keyOf(kind: DialogKind, id?: number) {
  return kind + ":" + id;
}

async function loadHospitals() {
  hospitalLoading.value = true;
  errorText.value = "";
  try {
    const list = await getHospitalsForAdmin();
    hospitals.value = Array.isArray(list) ? list : [];
    if (!selectedHospitalId.value && hospitals.value.length > 0) {
      selectedHospitalId.value = hospitals.value[0].hospitalId;
      await loadDepartments();
    }
  } catch (error) {
    hospitals.value = [];
    errorText.value = describeAdminApiError(error, "机构字典维护");
  } finally {
    hospitalLoading.value = false;
  }
}

async function loadDepartments() {
  if (!selectedHospitalId.value) {
    departments.value = [];
    return;
  }
  departmentLoading.value = true;
  try {
    const list = await getDepartmentsForAdmin(selectedHospitalId.value);
    departments.value = Array.isArray(list) ? list : [];
  } catch (error) {
    departments.value = [];
    errorText.value = describeAdminApiError(error, "科室字典维护");
  } finally {
    departmentLoading.value = false;
  }
}

function resetForm(name = "", code = "", sortNo = 0) {
  form.name = name;
  form.code = code;
  form.sortNo = sortNo;
}

function openHospitalCreate() {
  dialogKind.value = "hospital";
  dialogEditingId.value = undefined;
  resetForm();
  dialogVisible.value = true;
}

function openHospitalEdit(row: HospitalAdminItem) {
  dialogKind.value = "hospital";
  dialogEditingId.value = row.hospitalId;
  resetForm(row.hospitalName, row.hospitalCode || "", row.sortNo ?? 0);
  dialogVisible.value = true;
}

function openDepartmentCreate() {
  dialogKind.value = "department";
  dialogEditingId.value = undefined;
  resetForm();
  dialogVisible.value = true;
}

function openDepartmentEdit(row: DepartmentAdminItem) {
  dialogKind.value = "department";
  dialogEditingId.value = row.departmentId;
  resetForm(row.departmentName, row.departmentCode || "", row.sortNo ?? 0);
  dialogVisible.value = true;
}

async function submitDialog() {
  if (!form.name) {
    ElMessage.warning("名称不能为空");
    return;
  }
  submitting.value = true;
  try {
    if (dialogKind.value === "hospital") {
      const res = dialogEditingId.value
        ? await updateHospital({
            id: dialogEditingId.value,
            hospitalName: form.name,
            hospitalCode: form.code,
            sortNo: form.sortNo,
          })
        : await createHospital(form.name);
      if (res.code !== 200) {
        ElMessage.error(res.msg || "保存失败");
        return;
      }
      ElMessage.success(res.msg || "已保存");
      dialogVisible.value = false;
      await loadHospitals();
      return;
    }

    const hospitalId = selectedHospitalId.value;
    if (!hospitalId) {
      ElMessage.warning("请先选择医院");
      return;
    }
    const res = dialogEditingId.value
      ? await updateDepartment({
          id: dialogEditingId.value,
          departmentName: form.name,
          departmentCode: form.code,
          sortNo: form.sortNo,
        })
      : await createDepartment(hospitalId, form.name);
    if (res.code !== 200) {
      ElMessage.error(res.msg || "保存失败");
      return;
    }
    ElMessage.success(res.msg || "已保存");
    dialogVisible.value = false;
    await loadDepartments();
  } catch (error) {
    ElMessage.error(describeAdminApiError(error, "机构字典维护"));
  } finally {
    submitting.value = false;
  }
}

async function toggleHospital(row: HospitalAdminItem, value: string | number | boolean) {
  const nextStatus = value ? "0" : "1";
  savingKey.value = keyOf("hospital", row.hospitalId);
  try {
    const res = await changeHospitalStatus(row.hospitalId, nextStatus);
    if (res.code !== 200) {
      ElMessage.error(res.msg || "状态修改失败");
      return;
    }
    row.status = nextStatus;
    ElMessage.success(res.msg || (nextStatus === "0" ? "已启用" : "已停用"));
  } catch (error) {
    ElMessage.error(describeAdminApiError(error, "机构字典维护"));
  } finally {
    savingKey.value = "";
  }
}

async function toggleDepartment(row: DepartmentAdminItem, value: string | number | boolean) {
  const nextStatus = value ? "0" : "1";
  savingKey.value = keyOf("department", row.departmentId);
  try {
    const res = await changeDepartmentStatus(row.departmentId, nextStatus);
    if (res.code !== 200) {
      ElMessage.error(res.msg || "状态修改失败");
      return;
    }
    row.status = nextStatus;
    ElMessage.success(res.msg || (nextStatus === "0" ? "已启用" : "已停用"));
  } catch (error) {
    ElMessage.error(describeAdminApiError(error, "机构字典维护"));
  } finally {
    savingKey.value = "";
  }
}

onMounted(loadHospitals);
</script>

<style scoped>
.block-gap {
  margin-bottom: 16px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}

.header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.hospital-select {
  width: 180px;
}

.department-title {
  display: inline-flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
}

.department-name {
  color: var(--medical-text-secondary);
  font-size: 13px;
  font-weight: 400;
}

.directory-grid {
  align-items: stretch;
  row-gap: 16px;
}

.directory-grid > .el-col {
  display: flex;
  margin-bottom: 0;
}

.directory-grid > .el-col > .medical-panel {
  flex: 1;
  min-width: 0;
  min-height: 310px;
}

.department-panel :deep(.el-empty) {
  padding: 28px 16px;
}

.department-panel :deep(.el-card__header) {
  min-height: 63px;
}
</style>
