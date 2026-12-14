<template>
  <div class="admin-summary">
    <h2 class="page-title">运营汇总</h2>
    <p class="subtitle">
      存证统计来自
      <code>medical_record_evidence</code>
      聚合查询，不加载病历正文。 成功率口径：
      <b>EVIDENCED / (EVIDENCED + FAILED)</b>
      ，FAILED 不计入成功率，PENDING 不进分母。
    </p>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />

    <el-alert v-if="summary && !summary.available" type="info" :closable="false" show-icon title="链上服务当前不可用：已展示本地聚合数据，存证回执可能延迟" class="block-gap" />

    <template v-if="summary">
      <el-row :gutter="16" class="stat-row">
        <el-col :span="6">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">待上链（PENDING）</div>
            <div class="stat-value">{{ summary?.evidence?.pending ?? 0 }}</div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">已存证（EVIDENCED）</div>
            <div class="stat-value success">{{ summary?.evidence?.evidenced ?? 0 }}</div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">失败（FAILED）</div>
            <div class="stat-value danger">{{ summary?.evidence?.failed ?? 0 }}</div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">存证成功率</div>
            <div class="stat-value">{{ summary?.evidence?.successRate ?? 0 }}%</div>
          </el-card>
        </el-col>
      </el-row>

      <el-descriptions :column="3" border class="block-gap">
        <el-descriptions-item label="存证总数">{{ summary?.evidence?.total ?? 0 }}</el-descriptions-item>
        <el-descriptions-item label="最近存证时间">
          {{ formatTime(summary?.evidence?.latestEvidenceTime, "seconds") }}
        </el-descriptions-item>
        <el-descriptions-item label="链服务">{{ summary.available ? "可用" : "不可用（降级）" }}</el-descriptions-item>
      </el-descriptions>

      <el-row :gutter="16">
        <el-col :span="8">
          <el-card shadow="never">
            <template #header>用户角色分布</template>
            <el-table :data="userRows" border size="small">
              <el-table-column prop="label" label="角色" />
              <el-table-column prop="count" label="人数" width="100" />
            </el-table>
          </el-card>
        </el-col>
        <el-col :span="8">
          <el-card shadow="never">
            <template #header>挂号状态分布</template>
            <el-table :data="appointmentRows" border size="small">
              <el-table-column prop="status" label="状态" />
              <el-table-column prop="count" label="数量" width="100" />
            </el-table>
          </el-card>
        </el-col>
        <el-col :span="8">
          <el-card shadow="never">
            <template #header>病历状态分布</template>
            <el-table :data="recordRows" border size="small">
              <el-table-column prop="status" label="状态" />
              <el-table-column prop="count" label="数量" width="100" />
            </el-table>
          </el-card>
        </el-col>
      </el-row>
    </template>

    <el-empty v-else-if="!loading && !errorText" description="暂无运营数据" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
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
.admin-summary {
  padding: 8px 0;
}

.page-title {
  margin: 0 0 8px;
  font-size: 22px;
  font-weight: 600;
  color: #2c3e50;
}

.subtitle {
  margin: 0 0 16px;
  color: #606266;
  font-size: 13px;
  line-height: 1.7;
}

.stat-row {
  margin-bottom: 16px;
}

.stat-card {
  text-align: center;
}

.stat-label {
  color: #909399;
  font-size: 13px;
  margin-bottom: 8px;
}

.stat-value {
  font-size: 28px;
  font-weight: 600;
  color: #303133;
}

.stat-value.success {
  color: #67c23a;
}

.stat-value.danger {
  color: #f56c6c;
}

.block-gap {
  margin-bottom: 16px;
}
</style>
