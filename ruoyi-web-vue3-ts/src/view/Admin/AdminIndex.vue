<template>
  <div class="admin-index medical-page">
    <MedicalPageHeader title="管理台概览" description="查看当前管理员账号与可以进入的管理模块。" />

    <el-alert v-if="loadError" type="warning" :closable="false" show-icon :title="loadError" class="block-gap" />

    <el-card shadow="never" class="medical-panel profile-panel">
      <template #header>
        <div class="card-header">当前登录管理员</div>
      </template>
      <el-descriptions :column="2" border>
      <el-descriptions-item label="账号名称">{{ profile.name || "—" }}</el-descriptions-item>
      <el-descriptions-item label="医疗角色">{{ profile.medicalRole || "—" }}</el-descriptions-item>
      <el-descriptions-item label="账号类型">{{ userTypeText }}</el-descriptions-item>
      <el-descriptions-item label="会话凭据">
        {{ hasToken ? "已建立（JWT）" : "未建立" }}
      </el-descriptions-item>
      </el-descriptions>
    </el-card>

    <el-card shadow="never" class="medical-panel medical-panel--table modules-panel">
      <template #header>
        <div class="card-header">功能模块</div>
      </template>
      <el-table :data="modules" border class="medical-data">
        <el-table-column prop="name" label="模块" width="160" />
        <el-table-column prop="ticket" label="实施票" width="110" />
        <el-table-column prop="summary" label="说明" />
      </el-table>
      <p class="footnote">管理模块使用后端接口数据，不使用前端示例数据。</p>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { getUserDetails } from "@/api/medical";
import { getToken } from "@/utils/auth";

const profile = ref<{ name?: string; medicalRole?: string; userType?: number }>({});
const loadError = ref("");
const hasToken = computed(() => Boolean(getToken()));
const userTypeText = computed(() => {
  const type = profile.value.userType;
  if (type === 3) return "管理员（userType=3）";
  if (type === 2) return "医生（userType=2）";
  if (type === 1) return "患者（userType=1）";
  return "—";
});

const modules = [
  { name: "用户与角色", ticket: "本票（#19）", summary: "复用 RuoYi 的 /system/user、/system/role 接口" },
  { name: "机构字典", ticket: "T5", summary: "医院与科室字典的维护" },
  { name: "病历元数据", ticket: "T7", summary: "病历版本、内容哈希与上链状态（不含正文）" },
  { name: "审计日志", ticket: "T8", summary: "授权与访问审计记录的检索（已脱敏，可过滤分页）" },
  { name: "运营汇总", ticket: "T9", summary: "存证统计 + 用户/挂号/病历状态分布" },
  { name: "历史体检", ticket: "T09（#127）", summary: "存量 EVIDENCED 三摞摸底与仅缺回执原交易补登（不发新交易）" },
];

onMounted(async () => {
  try {
    // 用后端自己的 /getInfo 复述身份，而不是只信 localStorage：
    // 这既是「我是谁」的展示，也是守卫结论的旁证。
    const res = await getUserDetails();
    if (res.code === 200) {
      profile.value = { name: res.name, medicalRole: res.medicalRole, userType: res.userType };
    } else {
      loadError.value = res.msg || "读取当前账号信息失败";
    }
  } catch (error) {
    loadError.value = "读取当前账号信息失败：" + String(error);
  }
});
</script>

<style scoped>
.block-gap {
  margin-bottom: 16px;
}

.footnote {
  margin: 0;
  padding: 14px 20px;
  border-top: 1px solid var(--medical-border);
  background: var(--medical-surface);
  font-size: 13px;
  line-height: 22px;
  color: var(--medical-text-secondary);
}

.modules-panel :deep(.card-header) {
  margin-bottom: 0;
}

@media (max-width: 720px) {
  .profile-panel :deep(.el-descriptions__body .el-descriptions__table) {
    display: block;
  }
}
</style>
