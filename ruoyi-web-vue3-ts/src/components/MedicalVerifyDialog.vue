<template>
  <el-dialog
    :model-value="modelValue"
    title="病历验真结果"
    width="min(880px, 92%)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <template v-if="verifyResult">
      <el-alert
        class="verification-outcome"
        :title="view.title"
        :type="view.tone"
        :closable="false"
        show-icon
      />
      <p class="verification-summary">{{ view.summary }}</p>
      <template v-if="view.outcome !== 'REQUEST_FAILED'">
        <el-alert
          v-if="verifyResult.chainError"
          :title="'链上节点错误详情：' + verifyResult.chainError"
          type="warning"
          :closable="false"
          show-icon
          style="margin-top: 8px"
        />
        <section v-if="reasonLines.length" class="verification-reasons" aria-label="验真原因">
          <div class="verification-reasons__title">{{ view.outcome === "CHAIN_UNAVAILABLE" ? "未完成原因" : "未通过原因" }}</div>
          <ul>
            <li v-for="reason in reasonLines" :key="reason.code">
              <code>{{ reason.code }}</code>
              <span>{{ reason.text }}</span>
            </li>
          </ul>
        </section>
        <el-descriptions :column="1" border style="margin-top: 16px">
          <el-descriptions-item label="canonical 版本">{{ verifyResult.canonicalVersion ?? "—" }}{{ (verifyResult.canonicalVersion ?? 1) <= 1 ? "（旧版 v1）" : "（v2）" }}</el-descriptions-item>
          <el-descriptions-item label="模板版本">{{ verifyResult.templateVersion || ((verifyResult.canonicalVersion ?? 1) <= 1 ? "旧版病历，无结构化诊断字段" : "—") }}</el-descriptions-item>
          <el-descriptions-item label="哈希一致">
            <el-tag :type="checkTag(verifyResult.hashMatch).type" size="small">{{ checkTag(verifyResult.hashMatch).label }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="签名有效">
            <el-tag :type="checkTag(verifyResult.signatureValid).type" size="small">{{ checkTag(verifyResult.signatureValid).label }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="链上存证">
            <el-tag :type="checkTag(verifyResult.chainReceipt, 'CHAIN_').type" size="small">{{ checkTag(verifyResult.chainReceipt, 'CHAIN_').label }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="链上公钥一致">
            <el-tag :type="checkTag(verifyResult.pubKeyChainMatch, 'CHAIN_PUBKEY_').type" size="small">{{ checkTag(verifyResult.pubKeyChainMatch, 'CHAIN_PUBKEY_').label }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="交易回执">
            <el-tag :type="checkTag(verifyResult.txReceiptVerified, 'TX_').type" size="small">{{ checkTag(verifyResult.txReceiptVerified, 'TX_').label }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item v-if="showRecomputedHash" label="当前内容哈希"><span class="hash-text">{{ verifyResult.recomputedHash || "—" }}</span></el-descriptions-item>
          <el-descriptions-item label="存证哈希"><span class="hash-text">{{ verifyResult.contentHash || "—" }}</span></el-descriptions-item>
          <el-descriptions-item label="交易哈希"><span class="hash-text">{{ verifyResult.txHash || "—" }}</span></el-descriptions-item>
          <el-descriptions-item label="区块高度">{{ verifyResult.blockNumber || "—" }}</el-descriptions-item>
          <el-descriptions-item label="机构存证合约"><span class="hash-text">{{ verifyResult.anchorContractAddress || verifyResult.contractAddress || "—" }}</span></el-descriptions-item>
          <el-descriptions-item label="存证时间">
            {{ verifyResult.evidenceTime ? formatEvidenceTime(verifyResult.evidenceTime) : "—" }}
          </el-descriptions-item>
        </el-descriptions>
      </template>
    </template>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from "vue";
import type { MedicalVerifyResult } from "../api/medical";
import { resolveVerificationPresentation, verificationReasonLines } from "../utils/evidenceVerification";

/** 医生/患者共用的病历验真结果弹窗：可信、明确不匹配、链上不可用三种结论在这里统一呈现。 */
const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    verifyResult: MedicalVerifyResult | null;
    showRecomputedHash?: boolean;
  }>(),
  { showRecomputedHash: false }
);

const emit = defineEmits<{ (e: "update:modelValue", value: boolean): void }>();

const view = computed(() => resolveVerificationPresentation(props.verifyResult));
const reasonLines = computed(() => verificationReasonLines(props.verifyResult));

type TagType = "success" | "warning" | "danger";
/**
 * 只有尚未取得确定结果且受节点错误影响的检查才标为“不可用”。
 * 后端可能同时发现确定不一致与节点异常；此时已知不一致的检查仍是“不通过”。
 */
const checkTag = (passed: boolean | undefined, failurePrefix?: string): { type: TagType; label: string } => {
  if (passed === true) return { type: "success", label: "通过" };
  if (failurePrefix) {
    if (view.value.outcome === "CHAIN_UNAVAILABLE") return { type: "warning", label: "不可用" };
    const reasons = props.verifyResult?.reasonCodes ?? [];
    const knownFailure = reasons.some((code) => code !== "CHAIN_UNAVAILABLE" && code.startsWith(failurePrefix));
    if (props.verifyResult?.chainError && !knownFailure) return { type: "warning", label: "不可用" };
  }
  return { type: "danger", label: "不通过" };
};

const formatEvidenceTime = (ts: number) => new Date(ts * 1000).toLocaleString();
</script>

<style scoped>
.verification-summary {
  margin: 10px 0 0;
  color: var(--el-text-color-regular);
  line-height: 1.6;
}
.verification-reasons {
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
}
.verification-reasons__title {
  margin-bottom: 6px;
  font-weight: 600;
}
.verification-reasons ul {
  margin: 0;
  padding: 0;
  list-style: none;
}
.verification-reasons li {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  padding: 3px 0;
}
.verification-reasons code {
  color: var(--el-color-danger);
  font-size: 12px;
}
.hash-text {
  word-break: break-all;
  overflow-wrap: anywhere;
}
</style>
