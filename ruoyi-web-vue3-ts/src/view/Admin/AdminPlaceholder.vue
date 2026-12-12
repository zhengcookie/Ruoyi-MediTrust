<template>
  <div class="admin-placeholder">
    <h2 class="page-title">{{ title }}</h2>
    <el-alert type="info" :closable="false" show-icon title="该模块尚未实施">
      <p>{{ summary }}</p>
      <p class="hint">
        实施票：{{ ticket }}。本页刻意不渲染任何示例数据，避免把「还没做」伪装成「已经能用」。
      </p>
    </el-alert>
    <el-empty :description="title + '（' + ticket + '）待实施'" />
  </div>
</template>

<script setup lang="ts">
defineProps<{
  /** 模块名，例如「机构字典」 */
  title: string
  /** 承接该模块的实施票编号，例如 T5 */
  ticket: string
  /** 一句话说明这个模块将来做什么 */
  summary: string
}>()
</script>

<style scoped>
.admin-placeholder {
  padding: 8px 0;
}

.page-title {
  margin: 0 0 16px;
  font-size: 22px;
  font-weight: 600;
  color: #2c3e50;
}

.hint {
  margin: 8px 0 0;
  font-size: 13px;
  color: #606266;
}

.el-empty {
  margin-top: 24px;
}
</style>
