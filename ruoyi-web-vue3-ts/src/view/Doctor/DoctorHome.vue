<template>
  <BaseLayout workspace="医生工作台">
    <template #sidebar>
      <WorkspaceNav :items="doctorMenu" aria-label="医生工作台导航" />
    </template>
    <router-view></router-view>
  </BaseLayout>
</template>

<script setup lang="ts">
import BaseLayout from "@/components/BaseLayout.vue";
import WorkspaceNav from "@/components/WorkspaceNav.vue";
import { Calendar, Document, House, Monitor, User } from "@element-plus/icons-vue";

// 保留原医生工作台的入口与地址，仅统一展示方式。
const doctorMenu = [
  { path: "/doctor/index", label: "首页", icon: House },
  { path: "/doctor/info", label: "个人信息", icon: User },
  { path: "/doctor/appointmentManagement", label: "挂号预约", icon: Calendar },
  { path: "/doctor/records", label: "病历管理", icon: Document },
  { path: "/doctor/guideline", label: "指南问答", icon: Document },
  { path: "/doctor/health-dashboard", label: "健康大屏", icon: Monitor },
];
</script>
