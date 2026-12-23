<template>
  <div class="admin-audit medical-page">
    <MedicalPageHeader title="审计日志">
      <template #description>
        登录、改密、敏感数据查看与管理写操作的结构化审计。操作者已脱敏（如「王*」），资源只含业务 ID，<b>不含病历正文、明文密码或验证码</b>。
      </template>
    </MedicalPageHeader>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />

    <el-card shadow="never" class="medical-panel audit-panel">
    <el-form :inline="true" class="filters medical-search" label-position="top" @submit.prevent>
      <el-form-item label="动作">
        <el-select v-model="query.action" placeholder="全部动作" clearable class="filter-input">
          <el-option v-for="item in actions" :key="item" :label="item" :value="item" />
        </el-select>
      </el-form-item>
      <el-form-item label="操作者">
        <el-input v-model.trim="query.actor" placeholder="脱敏姓名，支持模糊" clearable class="filter-input" />
      </el-form-item>
      <el-form-item label="时间范围">
        <el-date-picker v-model="range" type="datetimerange" range-separator="至" start-placeholder="开始" end-placeholder="结束" value-format="x" class="range-input" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="loading" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="rows" border class="medical-data">
      <el-table-column prop="createTime" label="时间" width="180">
        <template #default="scope">{{ formatTime(scope.row.createTime) }}</template>
      </el-table-column>
      <el-table-column prop="action" label="动作" width="150">
        <template #default="scope">
          <el-tag :type="actionTagType(scope.row.action)">{{ scope.row.action }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="actor" label="操作者" width="110" />
      <el-table-column prop="role" label="角色" width="90" />
      <el-table-column prop="resource" label="资源" min-width="150" show-overflow-tooltip />
      <el-table-column prop="operation" label="操作" width="160" />
      <el-table-column prop="result" label="结果" width="100">
        <template #default="scope">
          <el-tag :type="scope.row.result === 'SUCCESS' ? 'success' : 'danger'">
            {{ scope.row.result }}
          </el-tag>
        </template>
      </el-table-column>
    </el-table>

    <el-empty v-if="!loading && !rows.length && !errorText" description="没有符合条件的审计记录" />

    <el-pagination
      v-if="total > 0"
      class="pager"
      background
      layout="total, sizes, prev, pager, next"
      :total="total"
      :current-page="query.pageNum"
      :page-size="query.pageSize"
      :page-sizes="[10, 20, 50, 100]"
      @current-change="onPageChange"
      @size-change="onSizeChange"
    />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { getAuditLogs } from "@/api/medical";
import type { AuditLogItem, AuditLogQuery } from "@/api/medical";
import { describeAdminApiError } from "./errorText";

const actions = [
  "LOGIN",
  "PASSWORD_RESET",
  "PASSWORD_UPGRADED",
  "SENSITIVE_VIEW",
  "RECORD_WRITE",
  "AUTHORIZATION_CHANGE",
  "APPOINTMENT_STATUS",
  "ADMIN_WRITE",
  "ACCESS_DENIED",
];

const query = reactive<Required<Pick<AuditLogQuery, "action" | "actor" | "pageNum" | "pageSize">>>({
  action: "",
  actor: "",
  pageNum: 1,
  pageSize: 20,
});
const range = ref<[string, string] | null>(null);
const rows = ref<AuditLogItem[]>([]);
const total = ref(0);
const loading = ref(false);
const errorText = ref("");

function actionTagType(action: string) {
  if (action === "ACCESS_DENIED") return "danger";
  if (action === "ADMIN_WRITE") return "warning";
  if (action === "SENSITIVE_VIEW") return "info";
  return "success";
}

function formatTime(value?: number) {
  if (!value) return "—";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "—" : date.toLocaleString();
}

function buildParams(): AuditLogQuery {
  return {
    action: query.action || undefined,
    actor: query.actor || undefined,
    from: range.value ? Number(range.value[0]) : undefined,
    to: range.value ? Number(range.value[1]) : undefined,
    pageNum: query.pageNum,
    pageSize: query.pageSize,
  };
}

async function load() {
  loading.value = true;
  errorText.value = "";
  try {
    const page = await getAuditLogs(buildParams());
    rows.value = page.rows || [];
    total.value = page.total || 0;
  } catch (error) {
    errorText.value = describeAdminApiError(error, "审计日志查询");
  } finally {
    loading.value = false;
  }
}

function search() {
  query.pageNum = 1;
  load();
}

function reset() {
  query.action = "";
  query.actor = "";
  query.pageNum = 1;
  range.value = null;
  load();
}

function onPageChange(page: number) {
  query.pageNum = page;
  load();
}

function onSizeChange(size: number) {
  query.pageSize = size;
  query.pageNum = 1;
  load();
}

onMounted(load);
</script>

<style scoped>
.filters {
  margin-bottom: 16px;
  padding: 16px 20px;
  box-shadow: none;
  border-radius: 0;
  border-color: transparent;
  border-bottom-color: var(--medical-border);
}

.filters :deep(.el-form-item__label) {
  margin-bottom: 4px;
  line-height: 20px;
  color: var(--medical-text-secondary);
  font-size: 13px;
}

.filter-input {
  width: 200px;
}

.range-input {
  width: 360px;
  max-width: 100%;
}

.pager {
  margin: 0;
  padding: 14px 20px;
  border-top: 1px solid var(--medical-border);
  justify-content: flex-end;
}

.audit-panel :deep(.el-empty) {
  padding: 28px 16px;
}

.block-gap {
  margin-bottom: 16px;
}
</style>
