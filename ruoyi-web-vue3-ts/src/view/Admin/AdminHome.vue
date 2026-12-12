<template>
  <BaseLayout>
    <template #sidebar>
      <div
        v-for="item in menus"
        :key="item.path"
        class="menu-item"
        @click="router.push(item.path)"
      >
        <el-icon size="30"><component :is="item.icon" /></el-icon>
        <router-link :to="item.path">{{ item.label }}</router-link>
        <span v-if="item.pending" class="pending-tag">待实施</span>
      </div>
    </template>
    <router-view></router-view>
  </BaseLayout>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { RouteRecordRaw } from 'vue-router'
import router from '@/router'
import constantRoutes from '@/router/constantRoutes'
import BaseLayout from '@/components/BaseLayout.vue'
import {
  DataAnalysis,
  Document,
  OfficeBuilding,
  Tickets,
  TrendCharts,
  User,
} from '@element-plus/icons-vue'

/** 图标按路由名绑定，菜单文本与「待实施」标记都来自路由 meta，避免两处维护 */
const ICONS: Record<string, unknown> = {
  adminIndex: DataAnalysis,
  adminUserRole: User,
  adminHospitalDict: OfficeBuilding,
  adminRecordMetadata: Document,
  adminAuditLog: Tickets,
  adminOperationSummary: TrendCharts,
}

/**
 * 管理台导航。
 *
 * 四个业务入口由后续实施票填充（T5/T7/T8/T9），这里只登记路由与「待实施」标记：
 * 点进去是明确的待实施说明页，不是假数据表格。
 */
const menus = computed(() => {
  // 直接读路由表而不是另抄一份菜单：入口的增删只在 constantRoutes.ts 一处发生。
  const adminRoute = constantRoutes.find((route: RouteRecordRaw) => route.name === 'adminHome')
  const children = adminRoute?.children || []
  return children.map((child) => ({
    path: '/admin/' + child.path,
    label: child.meta?.title || String(child.name || ''),
    pending: Boolean(child.meta?.pending),
    icon: ICONS[String(child.name)] || DataAnalysis,
  }))
})
</script>

<style scoped>
.menu-item {
  padding: 14px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  border-bottom: 1px solid rgba(255, 255, 255, 0.1);
  transition: all 0.3s ease;
  color: #ffffff;
}

.menu-item:hover {
  background-color: var(--menu-hover);
}

.menu-item :deep(.el-icon) {
  transition: transform 0.3s ease;
}

.menu-item:hover :deep(.el-icon) {
  transform: scale(1.1);
}

.menu-item a {
  font-size: 12px;
  text-decoration: none;
  font-weight: 500;
  transition: color 0.3s ease;
  text-shadow: 0 1px 2px rgba(0, 0, 0, 0.2);
  color: #ffffff;
}

.menu-item a.router-link-active {
  text-decoration: underline;
}

.pending-tag {
  font-size: 10px;
  line-height: 1;
  padding: 2px 4px;
  border: 1px solid rgba(255, 255, 255, 0.6);
  border-radius: 4px;
  color: #ffffff;
  white-space: nowrap;
}
</style>
