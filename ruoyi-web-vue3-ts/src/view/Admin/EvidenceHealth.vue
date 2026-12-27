<template>
  <div class="admin-evidence-health medical-page">
    <MedicalPageHeader title="历史存证体检" description="对存量已存证（EVIDENCED）记录做只读三摞摸底；仅「仅缺回执」记录可补登链上原交易哈希，全程绝不新发交易。">
      <template #actions>
        <el-button type="primary" :loading="loading" @click="load">重新体检</el-button>
      </template>
    </MedicalPageHeader>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />

    <div class="summary-grid">
      <el-card
        v-for="card in summaryCards"
        :key="card.key"
        shadow="never"
        class="summary-card medical-panel"
        :class="{ active: activeTab === card.key }"
        @click="selectTab(card.key)"
      >
        <div class="summary-label">{{ card.label }}</div>
        <div class="summary-count">{{ summary[card.key] ?? 0 }}</div>
        <div class="summary-desc">{{ card.desc }}</div>
      </el-card>
    </div>

    <el-card shadow="never" class="medical-panel medical-panel--table">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <el-tab-pane label="仅缺回执（可补登）" name="MISSING_RECEIPT_ONLY" />
        <el-tab-pane label="锚定异常（待重锚定）" name="ANCHOR_INVALID" />
        <el-tab-pane label="健康（原样保留）" name="HEALTHY" />
      </el-tabs>

      <el-table v-loading="loading" :data="rows" border class="medical-data">
        <el-table-column prop="evidenceId" label="证据ID" width="90" />
        <el-table-column prop="recordId" label="病历ID" width="90" />
        <el-table-column prop="versionNo" label="版本" width="70" />
        <el-table-column label="分类" width="170">
          <template #default="scope">
            <el-tag :type="tagType(scope.row.category)">{{ scope.row.category }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="anchorContractAddress" label="锚定合约地址" min-width="200" show-overflow-tooltip />
        <el-table-column prop="txHash" label="本地交易哈希" min-width="200" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.txHash || "（空）" }}</template>
        </el-table-column>
        <el-table-column label="原因码" min-width="220" show-overflow-tooltip>
          <template #default="scope">{{ (scope.row.reasonCodes || []).join(", ") || "—" }}</template>
        </el-table-column>
        <el-table-column label="操作" width="160" fixed="right">
          <template #default="scope">
            <el-button
              v-if="scope.row.category === 'MISSING_RECEIPT_ONLY'"
              type="primary"
              size="small"
              :loading="backfillingId === scope.row.evidenceId"
              @click="confirmBackfill(scope.row)"
            >
              补登原回执
            </el-button>
            <span v-else-if="scope.row.category === 'ANCHOR_INVALID'" class="muted">待人工重锚定工具</span>
            <span v-else class="muted">无需处理</span>
          </template>
        </el-table-column>
      </el-table>

      <el-empty v-if="!loading && !rows.length && !errorText" description="当前分类下没有记录" />

      <el-pagination
        v-if="total > 0"
        class="pager"
        background
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="pageNum"
        :page-size="pageSize"
        :page-sizes="[10, 20, 50, 100]"
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { backfillEvidenceReceipt, getEvidenceHealth } from "@/api/medical";
import type { EvidenceHealthCategory, EvidenceHealthItem, EvidenceHealthSummary } from "@/api/medical";
import { describeAdminApiError } from "./errorText";

const summaryCards: Array<{ key: EvidenceHealthCategory; label: string; desc: string }> = [
  { key: "MISSING_RECEIPT_ONLY", label: "仅缺回执", desc: "链上记录干净有效，仅本地 tx_hash 缺失或格式不合规" },
  { key: "ANCHOR_INVALID", label: "锚定异常", desc: "链上空签名抢占或哈希/签名/公钥不一致，不能自动补登" },
  { key: "HEALTHY", label: "健康记录", desc: "链上哈希/签名/公钥一致且回执核验通过，原样保留" },
];

const activeTab = ref<EvidenceHealthCategory>("MISSING_RECEIPT_ONLY");
const summary = ref<Partial<EvidenceHealthSummary>>({ HEALTHY: 0, MISSING_RECEIPT_ONLY: 0, ANCHOR_INVALID: 0 });
const rows = ref<EvidenceHealthItem[]>([]);
const total = ref(0);
const pageNum = ref(1);
const pageSize = ref(20);
const loading = ref(false);
const backfillingId = ref<number | null>(null);
const errorText = ref("");

function tagType(category: EvidenceHealthCategory) {
  if (category === "HEALTHY") return "success";
  if (category === "MISSING_RECEIPT_ONLY") return "warning";
  return "danger";
}

async function load() {
  loading.value = true;
  errorText.value = "";
  try {
    const res = await getEvidenceHealth({
      category: activeTab.value,
      pageNum: pageNum.value,
      pageSize: pageSize.value,
    });
    if (res.code !== 200) {
      errorText.value = res.msg || "体检查询失败";
      return;
    }
    summary.value = res.summary || {};
    rows.value = res.rows || [];
    total.value = res.total || 0;
  } catch (error) {
    errorText.value = describeAdminApiError(error, "历史存证体检");
  } finally {
    loading.value = false;
  }
}

function selectTab(key: EvidenceHealthCategory) {
  activeTab.value = key;
  onTabChange();
}

function onTabChange() {
  pageNum.value = 1;
  load();
}

function onPageChange(page: number) {
  pageNum.value = page;
  load();
}

function onSizeChange(size: number) {
  pageSize.value = size;
  pageNum.value = 1;
  load();
}

async function confirmBackfill(row: EvidenceHealthItem) {
  try {
    await ElMessageBox.confirm(
      `确认为病历 #${row.recordId} 版本 ${row.versionNo} 补登链上原始交易哈希？系统将回扫事件找回原交易，绝不发送新交易。`,
      "确认补登原回执",
      { type: "warning", confirmButtonText: "确认补登", cancelButtonText: "取消" }
    );
  } catch {
    return;
  }
  backfillingId.value = row.evidenceId;
  try {
    const res = await backfillEvidenceReceipt(row.evidenceId, "管理员体检页面人工确认");
    if (res.code !== 200) {
      ElMessage.error(res.msg || "补登失败");
      return;
    }
    ElMessage.success(res.msg || "补登成功");
    await load();
  } catch (error) {
    ElMessage.error(describeAdminApiError(error, "原交易回执补登"));
  } finally {
    backfillingId.value = null;
  }
}

onMounted(load);
</script>

<style scoped>
.block-gap {
  margin-bottom: 16px;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}

.summary-card {
  cursor: pointer;
  transition: border-color 0.2s;
}

.summary-card.active {
  border-color: var(--el-color-primary);
}

.summary-label {
  font-size: 14px;
  color: var(--medical-text-secondary);
}

.summary-count {
  font-size: 28px;
  font-weight: 600;
  line-height: 36px;
  margin: 6px 0;
}

.summary-desc {
  font-size: 12px;
  color: var(--medical-text-secondary);
}

.pager {
  margin: 0;
  padding: 14px 20px;
  border-top: 1px solid var(--medical-border);
  justify-content: flex-end;
}

.muted {
  color: var(--medical-text-secondary);
  font-size: 12px;
}

@media (max-width: 900px) {
  .summary-grid {
    grid-template-columns: 1fr;
  }
}
</style>
