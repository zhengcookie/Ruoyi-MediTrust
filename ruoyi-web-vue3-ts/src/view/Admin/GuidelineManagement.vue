<template>
  <section class="guideline-page">
    <h2>指南管理</h2>
    <el-alert title="演示原型，非临床决策工具。指南仅保存在当前服务进程内，重启后丢失。" type="warning" :closable="false" show-icon />
    <p>同来源、同标题的新版本导入后自动启用并停用其他版本；相同版本不可重复导入。启用旧版本会停用当前版本。</p>
    <el-card class="panel">
      <template #header>导入指南文本</template>
      <el-form label-position="top" :disabled="saving" @submit.prevent="submit">
        <el-form-item label="标题"><el-input v-model="form.title" /></el-form-item>
        <el-form-item label="来源"><el-input v-model="form.source" /></el-form-item>
        <el-form-item label="版本"><el-input v-model="form.version" /></el-form-item>
        <el-form-item label="指南原文"><el-input v-model="form.content" type="textarea" :rows="6" /></el-form-item>
        <el-button type="primary" native-type="submit" :loading="saving">导入</el-button>
      </el-form>
    </el-card>
    <el-card class="panel">
      <template #header><div class="heading"><span>已导入指南</span><el-button @click="load">刷新</el-button></div></template>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <el-table v-loading="loading" :data="documents" empty-text="暂无指南">
        <el-table-column prop="title" label="标题" />
        <el-table-column prop="source" label="来源" />
        <el-table-column prop="version" label="版本" />
        <el-table-column label="状态"><template #default="{ row }"><el-tag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '已停用' }}</el-tag></template></el-table-column>
        <el-table-column label="操作"><template #default="{ row }"><el-button v-if="row.enabled" link type="danger" :disabled="disabling" @click="disable(row)">停用</el-button><el-button v-else link type="primary" :disabled="disabling" @click="enable(row)">启用</el-button></template></el-table-column>
      </el-table>
    </el-card>
  </section>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { disableGuideline, enableGuideline, importGuideline, listGuidelines, type GuidelineDocument } from "@/api/guideline";

const form = reactive({ title: "", source: "", version: "", content: "" });
const documents = ref<GuidelineDocument[]>([]);
const loading = ref(false);
const saving = ref(false);
const disabling = ref(false);
const error = ref("");

async function load() {
  loading.value = true;
  error.value = "";
  try {
    const result = await listGuidelines();
    if (!Array.isArray(result.data)) throw new Error("invalid response");
    documents.value = result.data;
  } catch {
    documents.value = [];
    error.value = "无法加载指南，请检查服务或权限后重试。";
  } finally { loading.value = false; }
}

function failureText(err: unknown, prefix: string, fallback: string) {
  const message = err instanceof Error ? err.message.trim() : "";
  return message ? `${prefix}：${message}` : fallback;
}

async function submit() {
  if (saving.value) return;
  if (Object.values(form).some((value) => !value.trim())) { ElMessage.warning("请填写所有字段"); return; }
  saving.value = true;
  try {
    await importGuideline({ ...form });
    Object.assign(form, { title: "", source: "", version: "", content: "" });
    ElMessage.success("指南已导入");
    await load();
  } catch (err) { ElMessage.error(failureText(err, "导入失败", "导入失败，请重试。")); }
  finally { saving.value = false; }
}

async function disable(document: GuidelineDocument) {
  try { await ElMessageBox.confirm(`停用“${document.title}”后，它将不再用于问答。`, "确认停用", { type: "warning" }); }
  catch { return; }
  disabling.value = true;
  try { await disableGuideline(document.id); await load(); }
  catch (err) {
    ElMessage.error(failureText(err, "停用失败", "停用失败，请重试。"));
    await load();
  }
  finally { disabling.value = false; }
}
async function enable(document: GuidelineDocument) {
  try { await ElMessageBox.confirm(`启用“${document.title}”的 ${document.version} 版本将停用同来源同标题的其他版本。`, "确认启用", { type: "warning" }); }
  catch { return; }
  disabling.value = true;
  try { await enableGuideline(document.id); await load(); }
  catch (err) {
    ElMessage.error(failureText(err, "启用失败", "启用失败，请重试。"));
    await load();
  }
  finally { disabling.value = false; }
}
onMounted(load);
</script>

<style scoped>
.guideline-page { padding: 20px; }
.panel { margin-top: 20px; }
.heading { display: flex; justify-content: space-between; align-items: center; }
</style>
