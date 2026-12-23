<template>
  <div class="personal-info medical-page">
    <MedicalPageHeader title="个人信息" description="查看当前医生账号的基本资料。" />
    <el-card shadow="never" class="medical-panel profile-card">
      <template #header>
        <div class="info-header">
          <span class="header-text">基本信息</span>
        </div>
      </template>
      <el-descriptions :column="compact ? 1 : 2" border>
        <!-- <el-descriptions-item label="账户ID">
                    {{ PersonalInformation.id }}
                </el-descriptions-item> -->
        <el-descriptions-item label="性别">
          {{ PersonalInformation.gender }}
        </el-descriptions-item>
        <el-descriptions-item label="姓名">
          {{ PersonalInformation.username }}
        </el-descriptions-item>
        <el-descriptions-item label="年龄">
          {{ PersonalInformation.age }}
        </el-descriptions-item>
        <el-descriptions-item label="邮箱">
          {{ PersonalInformation.email }}
        </el-descriptions-item>
      </el-descriptions>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { getUserDetails } from "../../api/medical";
import { useMediaQuery } from "@/utils/responsive";

const compact = useMediaQuery("(max-width: 720px)");

const doctorId = ref(0);
const PersonalInformation = reactive({
  id: "",
  username: "",
  gender: "",
  age: "",
  email: "",
});

onMounted(() => {
  // 获取医生ID - 从localStorage中获取用户ID
  doctorId.value = parseInt(localStorage.getItem("userId") || "0");

  // 如果有userId则直接获取信息
  if (doctorId.value) {
    getUserInfo();
  } else {
    console.log("未找到用户ID信息");
  }
});

const getUserInfo = async () => {
  try {
    const response = await getUserDetails();
    if (response.code == 200) {
      PersonalInformation.email = response.email || "";
      PersonalInformation.username = response.name || "";
      PersonalInformation.gender = response.gender || "";
      PersonalInformation.age = response.age?.toString() || "";
    }
  } catch (error) {
    console.error("获取用户信息失败", error);
  }
};
</script>

<style scoped>
.profile-card {
  max-width: 920px;
}

.profile-card :deep(.el-descriptions__label) {
  width: 132px;
}

.profile-card :deep(.el-descriptions__label),
.profile-card :deep(.el-descriptions__content) {
  overflow-wrap: anywhere;
}

@media (max-width: 720px) {
  .profile-card :deep(.el-descriptions__label) {
    width: 76px;
    white-space: nowrap;
  }
}

.info-header {
  line-height: 22px;
}
</style>
