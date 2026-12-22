<template>
  <el-dialog
    :model-value="modelValue"
    title="病历验真结果"
    width="min(880px, 92%)"
    @update:model-value="emit('update:modelValue', $event)"
  >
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
        <el-descriptions-item v-if="showRecomputedHash" label="当前内容哈希"><span class="hash-text">{{ verifyResult.recomputedHash }}</span></el-descriptions-item>
        <el-descriptions-item label="存证哈希"><span class="hash-text">{{ verifyResult.contentHash }}</span></el-descriptions-item>
        <el-descriptions-item label="交易哈希"><span class="hash-text">{{ verifyResult.txHash || "—" }}</span></el-descriptions-item>
        <el-descriptions-item label="区块高度">{{ verifyResult.blockNumber || "—" }}</el-descriptions-item>
        <el-descriptions-item label="存证合约"><span class="hash-text">{{ verifyResult.contractAddress || "—" }}</span></el-descriptions-item>
        <el-descriptions-item label="存证时间">
          {{ verifyResult.evidenceTime ? formatEvidenceTime(verifyResult.evidenceTime) : "—" }}
        </el-descriptions-item>
      </el-descriptions>
    </template>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import type { MedicalVerifyResult } from "../api/medical";

/** 医生/患者共用的病历验真结果弹窗，链上异常与回执字段的展示只在这里维护。 */
const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    verifyResult: MedicalVerifyResult | null;
    showRecomputedHash?: boolean;
  }>(),
  { showRecomputedHash: false }
);

const emit = defineEmits<{ (e: "update:modelValue", value: boolean): void }>();

const formatEvidenceTime = (ts: number) => new Date(ts * 1000).toLocaleString();
</script>

<style scoped>
.hash-text {
  word-break: break-all;
  overflow-wrap: anywhere;
}
</style>
