<template>
  <el-menu
    router
    class="workspace-menu"
    :default-active="activePath"
    :aria-label="ariaLabel || '工作空间导航'"
  >
    <el-menu-item
      v-for="item in items"
      :key="item.path"
      :index="item.path"
      :aria-label="item.label"
      :title="item.label"
    >
      <el-icon><component :is="item.icon" /></el-icon>
      <span>{{ item.label }}</span>
    </el-menu-item>
  </el-menu>
</template>

<script setup lang="ts">
import { computed, type Component } from "vue";
import { useRoute } from "vue-router";

export interface WorkspaceMenuItem {
  /** 原工作台的菜单入口，由各角色自行配置 */
  path: string;
  label: string;
  icon: Component;
}

const props = defineProps<{
  items: WorkspaceMenuItem[];
  ariaLabel?: string;
}>();

const route = useRoute();

// 既有医生入口存在大小写混用，仅用于匹配高亮，不重写菜单地址或跳转行为。
const activePath = computed(() => {
  const current = route.path.toLowerCase();
  return props.items.find((item) => item.path.toLowerCase() === current)?.path ?? route.path;
});
</script>

<style scoped>
.workspace-menu {
  --el-menu-bg-color: transparent;
  --el-menu-item-height: 44px;
  --el-menu-item-font-size: 14px;
  --el-menu-item-color: var(--medical-text-secondary);
  --el-menu-hover-bg-color: var(--medical-primary-soft);
  --el-menu-active-color: var(--el-color-primary);
  padding: 0 12px;
  border-right: none;
}

.workspace-menu :deep(.el-menu-item) {
  margin-bottom: 4px;
  padding: 0 14px !important;
  border-radius: var(--medical-radius-md);
  line-height: 44px;
  font-weight: 500;
  transition: background-color 0.16s ease, color 0.16s ease;
}

.workspace-menu :deep(.el-menu-item:focus-visible) {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}

.workspace-menu :deep(.el-menu-item .el-icon) {
  width: 18px;
  margin-right: 10px;
  font-size: 18px;
}

.workspace-menu :deep(.el-menu-item.is-active) {
  background: var(--medical-primary-soft);
  color: var(--el-color-primary-dark-2);
  font-weight: 600;
}

@media (max-width: 960px) {
  .workspace-menu {
    padding: 0 10px;
  }

  .workspace-menu :deep(.el-menu-item) {
    justify-content: center;
    padding: 0 !important;
  }

  .workspace-menu :deep(.el-menu-item .el-icon) {
    margin-right: 0;
  }

  .workspace-menu :deep(.el-menu-item span) {
    display: none;
  }
}
</style>
