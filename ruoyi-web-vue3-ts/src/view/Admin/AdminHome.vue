<template>
  <BaseLayout workspace="管理控制台">
    <template #sidebar>
      <WorkspaceNav :items="menus" aria-label="管理控制台导航" />
    </template>
    <router-view></router-view>
  </BaseLayout>
</template>

<script setup lang="ts">
import { computed } from "vue";
import type { RouteRecordRaw } from "vue-router";
import constantRoutes from "@/router/constantRoutes";
import BaseLayout from "@/components/BaseLayout.vue";
import WorkspaceNav, { type WorkspaceMenuItem } from "@/components/WorkspaceNav.vue";
import { DataAnalysis, Document, OfficeBuilding, Tickets, TrendCharts, User } from "@element-plus/icons-vue";

/** 图标按路由名绑定，菜单文本来自路由 meta，避免两处维护 */
const ICONS: Record<string, unknown> = {
  adminIndex: DataAnalysis,
  adminUserRole: User,
  adminHospitalDict: OfficeBuilding,
  adminRecordMetadata: Document,
  adminAuditLog: Tickets,
  adminOperationSummary: TrendCharts,
  adminEvidenceHealth: DataAnalysis,
};

/**
 * 管理台导航。
 *
 * 菜单项直接由 adminHome 的子路由生成，入口的增删只在 constantRoutes.ts 一处发生。
 */
const menus = computed<WorkspaceMenuItem[]>(() => {
  // 直接读路由表而不是另抄一份菜单。
  const adminRoute = constantRoutes.find((route: RouteRecordRaw) => route.name === "adminHome");
  const children = adminRoute?.children || [];
  return children.map((child) => ({
    path: "/admin/" + child.path,
    label: child.meta?.title || String(child.name || ""),
    icon: ICONS[String(child.name)] || DataAnalysis,
  }));
});
</script>
