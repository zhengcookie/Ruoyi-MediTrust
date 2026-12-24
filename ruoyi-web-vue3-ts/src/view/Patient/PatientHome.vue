<template>
  <BaseLayout workspace="患者服务台">
    <template #sidebar>
      <WorkspaceNav :items="patientMenu" aria-label="患者服务台导航" />
    </template>
    <router-view></router-view>
  </BaseLayout>
</template>

<script setup lang="ts">
import BaseLayout from "@/components/BaseLayout.vue";
import WorkspaceNav from "@/components/WorkspaceNav.vue";
import { Document, Tickets, User } from "@element-plus/icons-vue";

// 保留原患者工作台的入口与地址，仅统一展示方式。
const patientMenu = [
  { path: "/patient/personalInformation", label: "个人信息", icon: User },
  { path: "/patient/reserveinfo", label: "数据管理", icon: Tickets },
  { path: "/patient/myMedical", label: "病历管理", icon: Document },
];
</script>
