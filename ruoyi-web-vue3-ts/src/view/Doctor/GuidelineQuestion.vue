<template>
  <section class="guideline-page">
    <h2>指南问答</h2>
    <el-alert title="仅供演示，非临床决策工具。请勿输入患者个人信息，也不要依据本页面进行诊疗。" type="warning" :closable="false" show-icon />
    <el-card class="panel preset-panel">
      <h3>预置虚构案例问答</h3>
      <p>固定案例：{{ presetCaseId }}（服务端固定问题、证据快照与模型参数，不可修改问题或附加文本）。</p>
      <p>固定问题：{{ presetQuestion }}</p>
      <el-button type="primary" :loading="presetLoading" :disabled="presetLoading" @click="submitPreset">运行预置案例</el-button>
      <div v-if="presetResult || presetError" class="panel preset-result" aria-live="polite">
        <el-alert v-if="presetError" :title="presetError" type="error" :closable="false" />
        <template v-else-if="presetResult">
          <el-alert v-if="presetResult.status !== 'SUCCESS'" :title="presetStatusText[presetResult.status] || '预置问答未返回可展示结果。'" type="warning" :closable="false" />
          <template v-else-if="isValidAnswer(presetResult)">
            <h3>回答</h3><p class="verbatim">{{ presetResult.answer }}</p>
            <h3>原文引用</h3>
            <div v-for="(citation, index) in presetResult.citations" :key="index" class="citation">
              <div>指南：{{ citation.title }}（{{ citation.version }}）</div><div>指南 ID：{{ citation.documentId }}，片段：{{ citation.fragmentId }}</div><blockquote class="verbatim">{{ citation.exactText }}</blockquote>
            </div>
          </template>
          <el-alert v-else title="回答或引用缺失，未显示结果。" type="error" :closable="false" />
        </template>
      </div>
    </el-card>
    <el-card class="panel">
      <el-form label-position="top" @submit.prevent="submit">
        <el-form-item label="问题"><el-input v-model="question" type="textarea" :rows="4" placeholder="输入原文中连续出现的文本" /></el-form-item>
        <el-form-item><el-checkbox v-model="demo">使用演示回答（仅展示匹配原文，不是模型生成）</el-checkbox></el-form-item>
        <el-button type="primary" native-type="submit" :loading="loading">查询</el-button>
      </el-form>
    </el-card>
    <el-card v-if="result || error" class="panel" aria-live="polite">
      <h3>提交的问题</h3><p class="verbatim">{{ submittedQuestion }}</p>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <template v-else-if="result">
        <el-alert v-if="result.status !== 'SUCCESS'" :title="statusText[result.status] || '未知状态，未显示回答。'" type="warning" :closable="false" />
        <template v-else-if="isValidAnswer(result)">
          <el-tag v-if="result.demo" type="warning">演示回答</el-tag>
          <h3>回答</h3><p class="verbatim">{{ result.answer }}</p>
          <h3>原文引用</h3>
          <div v-for="(citation, index) in result.citations" :key="index" class="citation">
            <div>指南：{{ citation.title }}（{{ citation.version }}）</div><div>指南 ID：{{ citation.documentId }}，片段：{{ citation.fragmentId }}</div><blockquote class="verbatim">{{ citation.exactText }}</blockquote>
          </div>
        </template>
        <el-alert v-else title="回答或引用缺失，未显示结果。" type="error" :closable="false" />
      </template>
    </el-card>
  </section>
</template>

<script setup lang="ts">
import { ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { askGuideline, askPresetGuideline, type GuidelineAnswer } from "@/api/guideline";

const presetCaseId = "blue-starflower-basic";
const presetQuestion = "蓝星花是什么？";
const presetLoading = ref(false);
const presetResult = ref<GuidelineAnswer | null>(null);
const presetError = ref("");
let presetRevision = 0;
const presetStatusText: Record<string, string> = {
  NO_EVIDENCE: "预置证据已停用或没有可用证据，无法提供回答。",
  MODEL_UNAVAILABLE: "模型不可用、超时或调用失败，无法提供回答。",
  INVALID_CITATION: "引用校验未通过，回答已拒绝。",
  OUTBOUND_DISABLED: "预置模型外发未开启或服务端配置缺失，未发送模型请求。",
  OVERLOADED: "模型并发已满，请稍后重试。",
};

function isValidAnswer(value: GuidelineAnswer | null) {
  return !!value && typeof value.answer === "string" && value.answer.trim().length > 0
    && Array.isArray(value.citations) && value.citations.length > 0
    && value.citations.every(c => !!c && [c.documentId, c.title, c.version, c.fragmentId, c.exactText].every(v => typeof v === "string" && v.trim().length > 0));
}

async function submitPreset() {
  if (presetLoading.value) return;
  const revision = ++presetRevision;
  presetLoading.value = true;
  presetResult.value = null;
  presetError.value = "";
  try {
    const response = await askPresetGuideline(presetCaseId);
    if (revision !== presetRevision) return;
    if (!response.data || typeof response.data.status !== "string") throw new Error("invalid preset response");
    presetResult.value = response.data;
  } catch {
    if (revision === presetRevision) presetError.value = "预置查询失败，请检查服务或权限后重试。";
  } finally {
    if (revision === presetRevision) presetLoading.value = false;
  }
}

const question = ref("");
const demo = ref(false);
const loading = ref(false);
const result = ref<GuidelineAnswer | null>(null);
const error = ref("");
const submittedQuestion = ref("");
let revision = 0;
watch(question, () => { revision++; result.value = null; error.value = ""; }, { flush: "sync" });
const statusText: Record<string, string> = {
  NO_EVIDENCE: "没有匹配的启用指南，无法提供回答。",
  MODEL_UNAVAILABLE: "模型不可用，无法提供回答。可选择演示回答查看匹配原文。",
  INVALID_CITATION: "引用校验未通过，回答已拒绝。",
};

async function submit() {
  if (loading.value) return;
  if (!question.value.trim()) { ElMessage.warning("请输入问题"); return; }
  const submitted = question.value.trim();
  const requestRevision = revision;
  submittedQuestion.value = submitted;
  loading.value = true;
  result.value = null;
  error.value = "";
  try {
    const response = await askGuideline(submitted, demo.value);
    if (revision !== requestRevision) return;
    if (!response.data || typeof response.data.status !== "string") throw new Error("invalid response");
    result.value = response.data;
  } catch { if (revision === requestRevision) error.value = "查询失败，请检查服务或权限后重试。"; }
  finally { loading.value = false; }
}
</script>

<style scoped>
.guideline-page { padding: 20px; }
.panel { margin-top: 20px; }
.verbatim { white-space: pre-wrap; overflow-wrap: anywhere; }
.citation { border-left: 3px solid #409eff; padding-left: 12px; margin: 16px 0; }
blockquote { margin: 8px 0; }
</style>
