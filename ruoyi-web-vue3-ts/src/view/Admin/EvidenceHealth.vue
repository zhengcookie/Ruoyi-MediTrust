<template>
  <div class="admin-evidence-health medical-page">
    <MedicalPageHeader title="历史存证体检" description="对存量已存证（EVIDENCED）记录做三摞摸底；支持合约写入目标切换/回滚与 ANCHOR_INVALID 逐条确认重锚定，验真严格规则不放松。">
      <template #actions>
        <el-button type="primary" :loading="loading" @click="load">重新体检</el-button>
      </template>
    </MedicalPageHeader>

    <el-alert v-if="errorText" type="warning" :closable="false" show-icon :title="errorText" class="block-gap" />
    <el-alert v-if="actionError" type="error" :closable="false" show-icon :title="actionError" class="block-gap" />

    <el-card shadow="never" class="medical-panel contract-card block-gap" v-loading="contractsLoading">
      <div class="contract-card-head">
        <div>
          <div class="contract-card-title">合约写入目标（仅新存证写当前 ACTIVE_WRITE，历史证据按自身锚定地址验真）</div>
          <div class="contract-current">
            当前写入合约：
            <el-tag type="success" size="small">{{ activeWriteVersionLabel || "未加载" }}</el-tag>
            <span v-if="activeWrite?.contractAddress" class="contract-address">{{ activeWrite.contractAddress }}</span>
          </div>
        </div>
        <div class="contract-actions">
          <el-button
            v-if="v2Contract"
            type="primary"
            size="small"
            :disabled="isCurrentWrite(v2Contract) || switching"
            :loading="switching"
            @click="confirmSwitchTarget(v2Contract)"
          >
            切换到 V2
          </el-button>
          <el-button
            v-if="v1Contract"
            type="warning"
            size="small"
            :disabled="isCurrentWrite(v1Contract) || switching"
            :loading="switching"
            @click="confirmRollbackV1"
          >
            一键回滚到 V1
          </el-button>
        </div>
      </div>
      <div class="contract-list">
        <div v-for="c in contracts" :key="c.id" class="contract-item">
          <span class="contract-name">{{ c.contractVersion || "—" }} · {{ c.contractName || ("#" + c.id) }}</span>
          <span class="contract-addr">{{ c.contractAddress || "（无地址）" }}</span>
          <el-tag :type="c.role === 'ACTIVE_WRITE' ? 'success' : 'info'" size="small">{{ c.role || "—" }}</el-tag>
        </div>
      </div>
    </el-card>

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
        <el-tab-pane label="链暂不可达（待复查）" name="CHAIN_UNAVAILABLE" />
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
        <el-table-column label="操作" width="220" fixed="right">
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
            <template v-else-if="scope.row.category === 'ANCHOR_INVALID'">
              <el-button
                v-if="canReanchor(scope.row)"
                type="warning"
                size="small"
                :loading="reanchoringId === scope.row.evidenceId"
                @click="confirmReanchor(scope.row)"
              >
                {{ reanchorButtonLabel }}
              </el-button>
              <span v-else class="muted">本地原始签名缺失或无效，需由责任医生重新签署后再存证</span>
            </template>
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
import { computed, onMounted, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import {
  backfillEvidenceReceipt,
  getActiveWriteContract,
  getContractRegistryList,
  getEvidenceHealth,
  reanchorEvidence,
  rollbackContractWriteToV1,
  switchContractWriteTarget,
} from "@/api/medical";
import type {
  ContractRegistryItem,
  EvidenceHealthCategory,
  EvidenceHealthItem,
  EvidenceHealthSummary,
} from "@/api/medical";
import { describeAdminApiError } from "./errorText";

const summaryCards: Array<{ key: EvidenceHealthCategory; label: string; desc: string }> = [
  { key: "MISSING_RECEIPT_ONLY", label: "仅缺回执", desc: "链上记录干净有效，仅本地 tx_hash 缺失或格式不合规" },
  { key: "ANCHOR_INVALID", label: "锚定异常", desc: "链上空签名抢占或哈希/签名/公钥不一致，不能自动补登" },
  { key: "HEALTHY", label: "健康记录", desc: "链上哈希/签名/公钥一致且回执核验通过，原样保留" },
  { key: "CHAIN_UNAVAILABLE", label: "链暂不可达", desc: "体检时链节点暂不可达，暂不判定锚定损坏，待恢复后复查" },
];

const activeTab = ref<EvidenceHealthCategory>("MISSING_RECEIPT_ONLY");
const summary = ref<Partial<EvidenceHealthSummary>>({ HEALTHY: 0, MISSING_RECEIPT_ONLY: 0, ANCHOR_INVALID: 0, CHAIN_UNAVAILABLE: 0 });
const rows = ref<EvidenceHealthItem[]>([]);
const total = ref(0);
const pageNum = ref(1);
const pageSize = ref(20);
const loading = ref(false);
const backfillingId = ref<number | null>(null);
const reanchoringId = ref<number | null>(null);
const errorText = ref("");
const actionError = ref("");
const contracts = ref<ContractRegistryItem[]>([]);
const activeWrite = ref<ContractRegistryItem | null>(null);
const contractsLoading = ref(false);
const switching = ref(false);

const activeGroupId = computed(() => activeWrite.value?.groupId ?? contracts.value.find((c) => c.role === "ACTIVE_WRITE")?.groupId);
function inActiveGroup(c: ContractRegistryItem) {
  return activeGroupId.value == null || c.groupId == null || c.groupId === activeGroupId.value;
}
const v1Contract = computed(() =>
  contracts.value.find((c) => inActiveGroup(c) && (c.contractVersion || "").trim().toUpperCase() === "V1")
);
const v2Contract = computed(() =>
  contracts.value.find((c) => inActiveGroup(c) && (c.contractVersion || "").trim().toUpperCase() === "V2")
);
const activeWriteVersionLabel = computed(() => {
  if (activeWrite.value?.contractVersion) return activeWrite.value.contractVersion;
  const activeFromList = contracts.value.find((c) => c.role === "ACTIVE_WRITE");
  return activeFromList?.contractVersion || "";
});
const reanchorButtonLabel = computed(() =>
  activeWriteVersionLabel.value ? `重锚定到当前写入合约（${activeWriteVersionLabel.value}）` : "重锚定到当前写入合约"
);

function isCurrentWrite(row: ContractRegistryItem) {
  if (activeWrite.value?.id != null) return activeWrite.value.id === row.id;
  return row.role === "ACTIVE_WRITE";
}

function canReanchor(row: EvidenceHealthItem) {
  return row.reanchorable !== false && row.localFactsClean !== false;
}

function tagType(category: EvidenceHealthCategory) {
  if (category === "HEALTHY") return "success";
  if (category === "MISSING_RECEIPT_ONLY") return "warning";
  if (category === "CHAIN_UNAVAILABLE") return "info";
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

async function loadContracts() {
  contractsLoading.value = true;
  try {
    const [listRes, activeRes] = await Promise.all([getContractRegistryList(), getActiveWriteContract()]);
    if (listRes.code === 200) {
      contracts.value = listRes.contracts || [];
    }
    if (activeRes.code === 200) {
      activeWrite.value = activeRes.activeWrite || null;
    }
  } catch (error) {
    actionError.value = describeAdminApiError(error, "合约写入目标查询");
  } finally {
    contractsLoading.value = false;
  }
}

async function confirmSwitchTarget(target: ContractRegistryItem) {
  actionError.value = "";
  try {
    await ElMessageBox.confirm(
      `确认将当前群组的写入合约从 ${activeWriteVersionLabel.value || "当前值"} 切换到 ${target.contractVersion || target.id}（${target.contractAddress || ""}）？原 ACTIVE_WRITE 将自动降为 READ_ONLY，历史已存证记录仍去各自原锚定地址验真。`,
      "确认切换写入合约",
      { type: "warning", confirmButtonText: "确认切换", cancelButtonText: "取消" }
    );
  } catch {
    return;
  }
  switching.value = true;
  try {
    const res = await switchContractWriteTarget(target.id);
    if (res.code !== 200) {
      actionError.value = res.msg || "切换写入合约失败";
      ElMessage.error(actionError.value);
      return;
    }
    ElMessage.success("写入合约已切换");
    await Promise.all([loadContracts(), load()]);
  } catch (error) {
    actionError.value = describeAdminApiError(error, "写入合约切换");
    ElMessage.error(actionError.value);
  } finally {
    switching.value = false;
  }
}

async function confirmRollbackV1() {
  actionError.value = "";
  try {
    await ElMessageBox.confirm(
      "确认一键回滚当前写入合约到 V1？回滚后新存证写回 V1，已写入 V2 的证据仍去 V2 验真且严格规则不放松。",
      "确认回滚到 V1",
      { type: "warning", confirmButtonText: "确认回滚", cancelButtonText: "取消" }
    );
  } catch {
    return;
  }
  switching.value = true;
  try {
    const res = await rollbackContractWriteToV1();
    if (res.code !== 200) {
      actionError.value = res.msg || "回滚到 V1 失败";
      ElMessage.error(actionError.value);
      return;
    }
    ElMessage.success("已回滚当前写入合约到 V1");
    await Promise.all([loadContracts(), load()]);
  } catch (error) {
    actionError.value = describeAdminApiError(error, "回滚到 V1");
    ElMessage.error(actionError.value);
  } finally {
    switching.value = false;
  }
}

async function confirmReanchor(row: EvidenceHealthItem) {
  actionError.value = "";
  const targetLabel = activeWriteVersionLabel.value || "当前写入合约";
  try {
    await ElMessageBox.confirm(
      `确认将病历 #${row.recordId}（证据 #${row.evidenceId}，版本 ${row.versionNo}）重锚定到当前写入合约（${targetLabel}）？系统会先核验本地原始医生签名并写入回读目标合约，核验一致后更新当前锚定凭据并完整归档原锚定历史。`,
      "确认重锚定到当前写入合约",
      { type: "warning", confirmButtonText: "确认重锚定", cancelButtonText: "取消" }
    );
  } catch {
    return;
  }
  reanchoringId.value = row.evidenceId;
  try {
    const res = await reanchorEvidence(row.evidenceId, "管理员体检页面逐条确认重锚定到当前写入合约");
    if (res.code !== 200) {
      const codes = res.reasonCodes && res.reasonCodes.length ? `（${res.reasonCodes.join(", ")}）` : "";
      actionError.value = (res.msg || "重锚定失败") + codes;
      ElMessage.error(actionError.value);
      return;
    }
    ElMessage.success(res.msg || "重锚定成功");
    await Promise.all([load(), loadContracts()]);
  } catch (error) {
    actionError.value = describeAdminApiError(error, "重锚定");
    ElMessage.error(actionError.value);
  } finally {
    reanchoringId.value = null;
  }
}

onMounted(() => {
  load();
  loadContracts();
});
</script>

<style scoped>
.block-gap {
  margin-bottom: 16px;
}

.contract-card-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}

.contract-card-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 8px;
}

.contract-current {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}

.contract-address {
  font-family: monospace;
  color: var(--medical-text-secondary);
}

.contract-list {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.contract-item {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  font-size: 12px;
}

.contract-addr {
  font-family: monospace;
  color: var(--medical-text-secondary);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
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
