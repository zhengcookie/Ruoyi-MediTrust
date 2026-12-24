<template>
  <div class="admin-summary medical-page">
    <MedicalPageHeader title="运营汇总">
      <template #description>
        存证统计来自 <code>medical_record_evidence</code> 聚合查询，不加载病历正文。成功率口径：<b>EVIDENCED / (EVIDENCED + FAILED)</b>，FAILED 不计入成功率，PENDING 不进分母。
      </template>
    </MedicalPageHeader>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />

    <el-alert v-if="summary && !summary.available" type="info" :closable="false" show-icon title="链上服务当前不可用：已展示本地聚合数据，存证回执可能延迟" class="block-gap" />

    <template v-if="summary">
      <div class="stat-row">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">待上链<span class="stat-code">PENDING</span></div>
          <div class="stat-value">{{ summary?.evidence?.pending ?? 0 }}</div>
        </el-card>
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">已存证<span class="stat-code">EVIDENCED</span></div>
          <div class="stat-value success">{{ summary?.evidence?.evidenced ?? 0 }}</div>
        </el-card>
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">存证失败<span class="stat-code">FAILED</span></div>
          <div class="stat-value danger">{{ summary?.evidence?.failed ?? 0 }}</div>
        </el-card>
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">存证成功率<span class="stat-code">EVIDENCED 占比</span></div>
          <div class="stat-value">{{ summary?.evidence?.successRate ?? 0 }}<span class="stat-unit">%</span></div>
        </el-card>
      </div>

      <el-card shadow="never" class="medical-panel evidence-detail">
        <template #header>存证概况</template>
        <el-descriptions :column="3" border>
          <el-descriptions-item label="存证总数">{{ summary?.evidence?.total ?? 0 }}</el-descriptions-item>
          <el-descriptions-item label="最近存证时间">
            {{ formatTime(summary?.evidence?.latestEvidenceTime, "seconds") }}
          </el-descriptions-item>
          <el-descriptions-item label="链服务">
            <el-tag :type="summary.available ? 'success' : 'warning'" size="small">{{ summary.available ? "可用" : "不可用（降级）" }}</el-tag>
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <div class="distribution-row">
          <el-card shadow="never" class="medical-panel distribution-card">
            <template #header>用户角色分布</template>
            <el-table :data="userRows" border class="medical-data">
              <el-table-column prop="label" label="角色" />
              <el-table-column prop="count" label="人数" width="100" />
            </el-table>
          </el-card>
          <el-card shadow="never" class="medical-panel distribution-card">
            <template #header>挂号状态分布</template>
            <el-table :data="appointmentRows" border class="medical-data">
              <el-table-column prop="status" label="状态" />
              <el-table-column prop="count" label="数量" width="100" />
            </el-table>
          </el-card>
          <el-card shadow="never" class="medical-panel distribution-card">
            <template #header>病历状态分布</template>
            <el-table :data="recordRows" border class="medical-data">
              <el-table-column prop="status" label="状态" />
              <el-table-column prop="count" label="数量" width="100" />
            </el-table>
          </el-card>
      </div>
    </template>

    <el-empty v-else-if="!loading && !errorText" description="暂无运营数据" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { getEvidenceSummary } from "@/api/medical";
import type { EvidenceSummary } from "@/api/medical";
import { describeAdminApiError } from "./errorText";

const summary = ref<EvidenceSummary | null>(null);
const loading = ref(false);
const errorText = ref("");

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function toNumber(value: unknown, fallback = 0): number {
  return typeof value === "number" && Number.isFinite(value) ? value : fallback;
}

function normalizeStatusMap(value: unknown): Record<string, number> {
  if (!isRecord(value)) return {};
  const out: Record<string, number> = {};
  for (const [key, count] of Object.entries(value)) {
    out[key] = toNumber(count, 0);
  }
  return out;
}

function normalizeSummary(payload: unknown): EvidenceSummary {
  if (!isRecord(payload)) {
    throw new Error("运营汇总返回了无效数据");
  }
  const evidenceRaw = isRecord(payload.evidence) ? payload.evidence : {};
  const operationsRaw = isRecord(payload.operations) ? payload.operations : {};
  const usersRaw = isRecord(operationsRaw.users) ? operationsRaw.users : {};
  return {
    code: toNumber(payload.code, 200),
    available: typeof payload.available === "boolean" ? payload.available : false,
    evidence: {
      pending: toNumber(evidenceRaw.pending),
      evidenced: toNumber(evidenceRaw.evidenced),
      failed: toNumber(evidenceRaw.failed),
      total: toNumber(evidenceRaw.total),
      successRate: toNumber(evidenceRaw.successRate),
      latestEvidenceTime: typeof evidenceRaw.latestEvidenceTime === "number" ? evidenceRaw.latestEvidenceTime : undefined,
    },
    operations: {
      users: {
        patient: toNumber(usersRaw.patient),
        doctor: toNumber(usersRaw.doctor),
        admin: toNumber(usersRaw.admin),
      },
      appointmentStatus: normalizeStatusMap(operationsRaw.appointmentStatus),
      medicalRecordStatus: normalizeStatusMap(operationsRaw.medicalRecordStatus),
    },
  };
}

const userRows = computed(() => {
  const users = summary.value?.operations?.users;
  return [
    { label: "患者", count: users?.patient ?? 0 },
    { label: "医生", count: users?.doctor ?? 0 },
    { label: "管理员", count: users?.admin ?? 0 },
  ];
});

function statusRows(source?: Record<string, number>) {
  if (!source || typeof source !== "object") return [];
  return Object.entries(source).map(([status, count]) => ({ status, count: toNumber(count, 0) }));
}

const appointmentRows = computed(() => statusRows(summary.value?.operations?.appointmentStatus));
const recordRows = computed(() => statusRows(summary.value?.operations?.medicalRecordStatus));

function formatTime(value?: number, unit: "seconds" | "millis" = "millis") {
  if (!value) return "—";
  const date = new Date(unit === "seconds" ? value * 1000 : value);
  return Number.isNaN(date.getTime()) ? "—" : date.toLocaleString();
}

async function load() {
  loading.value = true;
  errorText.value = "";
  try {
    summary.value = normalizeSummary(await getEvidenceSummary());
  } catch (error) {
    summary.value = null;
    errorText.value = describeAdminApiError(error, "运营汇总");
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<style scoped>
.stat-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}

.stat-card.el-card {
  min-width: 0;
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-lg);
  box-shadow: var(--medical-shadow-card);
}

.stat-card :deep(.el-card__body) {
  padding: 18px 20px;
}

.stat-label {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 8px;
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
  font-weight: 500;
}

.stat-code {
  color: var(--medical-text-secondary);
  font-size: 11px;
  font-weight: 400;
  letter-spacing: 0.02em;
}

.stat-value {
  margin-top: 8px;
  color: var(--medical-text-strong);
  font-size: 30px;
  font-weight: 600;
  line-height: 38px;
  font-variant-numeric: tabular-nums;
}

.stat-value.success {
  color: var(--el-color-success);
}

.stat-value.danger {
  color: var(--el-color-danger);
}

.stat-unit {
  margin-left: 2px;
  font-size: 16px;
  font-weight: 500;
}

.distribution-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.distribution-card {
  min-width: 0;
}

.distribution-card :deep(.el-card__body) {
  padding: 0;
}

@media (max-width: 1100px) {
  .distribution-row {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 820px) {
  .stat-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 460px) {
  .stat-row {
    grid-template-columns: 1fr;
  }
}
</style>
