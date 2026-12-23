<template>
  <div class="admin-record-meta medical-page">
    <MedicalPageHeader title="病历元数据">
      <template #description>
        查看病历的版本号、内容哈希与上链存证状态。<b>本页不展示病历正文与患者姓名</b>：管理员查看正文仍需走治疗关系或患者显式授权，破窗保持关闭。
      </template>
    </MedicalPageHeader>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />

    <el-card shadow="never" class="medical-panel medical-panel--table">
      <div class="meta-toolbar">
        <div class="medical-toolbar">
          <el-select v-model="statusFilter" placeholder="按状态筛选" clearable class="status-select" aria-label="按病历状态筛选">
            <el-option v-for="item in statusOptions" :key="item" :label="item" :value="item" />
          </el-select>
          <el-select v-model="evidenceFilter" placeholder="按存证状态筛选" clearable class="status-select" aria-label="按存证状态筛选">
            <el-option v-for="item in evidenceOptions" :key="item" :label="item" :value="item" />
          </el-select>
          <span class="count">共 {{ filtered.length }} 条</span>
        </div>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>

      <el-table v-loading="loading" :data="filtered" border class="medical-data">
      <el-table-column prop="recordId" label="病历ID" width="100" />
      <el-table-column prop="patientId" label="患者ID" width="100" />
      <el-table-column prop="doctorId" label="医生ID" width="100" />
      <el-table-column prop="status" label="状态" width="110">
        <template #default="scope">
          <el-tag :type="statusTagType(scope.row.status)">{{ scope.row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="versionNo" label="版本" width="80" />
      <el-table-column prop="contentHash" label="内容哈希" min-width="180" show-overflow-tooltip />
      <el-table-column label="存证" width="110">
        <template #default="scope">
          <el-tag v-if="scope.row.evidenceStatus" :type="evidenceTagType(scope.row.evidenceStatus)">
            {{ scope.row.evidenceStatus }}
          </el-tag>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column prop="txHash" label="交易哈希" min-width="180" show-overflow-tooltip />
      <el-table-column prop="blockNumber" label="区块号" width="100" />
      <el-table-column label="创建时间" width="190">
        <template #default="scope">{{ formatTime(scope.row.createTime) }}</template>
      </el-table-column>
      </el-table>
      <el-empty v-if="!loading && !filtered.length && !errorText" description="暂无病历元数据" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { getMedicalRecordMetadata } from "@/api/medical";
import type { MedicalRecordMetadataItem } from "@/api/medical";
import { describeAdminApiError } from "./errorText";

const rows = ref<MedicalRecordMetadataItem[]>([]);
const loading = ref(false);
const errorText = ref("");
const statusFilter = ref("");
const evidenceFilter = ref("");

const statusOptions = ["DRAFT", "COMPLETED", "SIGNED", "EVIDENCED", "VOID"];
const evidenceOptions = ["EVIDENCED", "PENDING", "FAILED"];

// 票 #21 要求按「状态」与「存证状态」两个维度筛：元数据列表不大，仍在客户端筛，
// 「共 N 条」与表格都用过滤后的结果。
const filtered = computed(() =>
  rows.value.filter((row) => {
    const statusMatched = !statusFilter.value || row.status === statusFilter.value;
    const evidenceMatched = !evidenceFilter.value || row.evidenceStatus === evidenceFilter.value;
    return statusMatched && evidenceMatched;
  })
);

function statusTagType(status: string) {
  if (status === "EVIDENCED") return "success";
  if (status === "SIGNED" || status === "COMPLETED") return "warning";
  if (status === "VOID") return "info";
  return "";
}

function evidenceTagType(status: string) {
  if (status === "EVIDENCED") return "success";
  if (status === "FAILED") return "danger";
  return "warning";
}

function formatTime(value?: number) {
  if (!value) return "—";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "—" : date.toLocaleString();
}

async function load() {
  loading.value = true;
  errorText.value = "";
  try {
    rows.value = await getMedicalRecordMetadata();
  } catch (error) {
    errorText.value = describeAdminApiError(error, "病历元数据查看");
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<style scoped>
.meta-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--medical-border);
}

.meta-toolbar .medical-toolbar {
  margin-bottom: 0;
  gap: 10px;
}

.status-select {
  width: 180px;
}

.count {
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
  white-space: nowrap;
  padding: 0 4px;
}

.muted {
  color: var(--medical-text-secondary);
}

.block-gap {
  margin-bottom: 16px;
}
</style>
