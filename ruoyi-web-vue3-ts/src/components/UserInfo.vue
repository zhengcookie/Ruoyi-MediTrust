<template>
  <el-dropdown trigger="click" @command="handleCommand">
    <div class="avatar-container">
      <img :src="savedPreview || '/images/default-avatar.png'" alt="avatar" class="avatar" />
      <span class="username">{{ username }}</span>
    </div>
    <template #dropdown>
      <el-dropdown-menu>
        <el-dropdown-item command="profile">
          <el-icon><User /></el-icon>
          个人主页
        </el-dropdown-item>
        <el-dropdown-item command="settings">
          <el-icon><Setting /></el-icon>
          设置
        </el-dropdown-item>
        <el-dropdown-item divided command="logout">
          <el-icon><SwitchButton /></el-icon>
          退出登录
        </el-dropdown-item>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<script setup lang="ts">
import router from "@/router";
import { logout as requestLogout } from "@/api/login";
import { removeToken } from "@/utils/auth";
import { User, Setting, SwitchButton } from "@element-plus/icons-vue";

const username = localStorage.getItem("name") || "";
const savedPreview = localStorage.getItem("avatarPreview") || "";

const emit = defineEmits(["settings"]);

const handleCommand = (command: string) => {
  switch (command) {
    case "profile":
      // 仅决定账号菜单的展示去向，不改变路由守卫或身份判定。
      if (router.currentRoute.value.path.startsWith("/patient/")) {
        router.push("/patient/personalInformation");
      } else if (router.currentRoute.value.path.startsWith("/admin/")) {
        router.push("/admin/index");
      } else {
        router.push("/doctor/info");
      }
      break;
    case "settings":
      emit("settings");
      break;
    case "logout":
      logout();
      break;
  }
};

let logoutPending = false;
const logout = async () => {
  if (logoutPending) return;
  logoutPending = true;
  try {
    try {
      // 沿用现有退出请求，避免服务端会话仍然有效。
      await requestLogout();
    } catch {
      console.warn("退出登录请求失败，已清理本地会话");
    }
  } finally {
    removeToken();
    ["accountAddress", "name", "userId", "medicalRole", "sysUserId", "userType", "avatarPreview", "avatar"].forEach((key) =>
      localStorage.removeItem(key)
    );
    logoutPending = false;
    await router.replace("/login");
  }
};

defineExpose({
  username,
  savedPreview,
  handleCommand,
  logout,
});
</script>

<style scoped>
.avatar-container {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  padding: 5px 10px;
  border-radius: 20px;
  transition: background-color 0.3s;
}

.avatar-container:hover {
  background-color: rgba(0, 0, 0, 0.05);
}

.username {
  font-size: 14px;
  color: var(--text-color);
}

.avatar {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  border: 2px solid var(--primary-color);
}

.el-dropdown-menu__item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.el-dropdown-menu__item .el-icon {
  font-size: 16px;
}
</style>
