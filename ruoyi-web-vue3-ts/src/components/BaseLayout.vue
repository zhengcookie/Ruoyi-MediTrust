<template>
  <div id="base" class="medical-shell" :class="currentTheme">
    <aside class="sidebar" aria-label="MediTrust 侧边导航">
      <router-link :to="brandHome" class="brand" aria-label="云链·医问 MediTrust">
        <img src="@/assets/images/首页/u12.png" alt="" width="34" height="34" />
        <span class="brand-copy">
          <span class="brand-name">云链·医问</span>
          <span class="brand-product">MediTrust</span>
        </span>
      </router-link>
      <div class="nav-caption">工作空间</div>
      <slot name="sidebar"></slot>
    </aside>

    <header class="header">
      <h1>{{ workspace }}</h1>
      <div class="user-info">
        <el-dropdown trigger="click" @command="handleThemeChange">
          <el-button class="theme-button" aria-label="主题设置">
            <el-icon><Brush /></el-icon>
            <span>主题设置</span>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu class="theme-dropdown" aria-label="选择界面主题">
              <el-dropdown-item
                v-for="theme in themes"
                :key="theme.name"
                :command="theme.name"
                class="theme-item"
                :class="{ 'is-current': currentTheme === theme.name }"
                :aria-current="currentTheme === theme.name ? 'true' : undefined"
              >
                <span class="theme-swatch" :style="{ background: theme.primary }">
                  <span :style="{ background: theme.secondary }"></span>
                </span>
                <span>{{ theme.label }}</span>
                <el-icon v-if="currentTheme === theme.name" class="theme-check"><Check /></el-icon>
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <!-- 主题与账号菜单共用顶部右侧区域，页面内容保持独立。 -->
        <UserInfo @settings="showSettings" />
      </div>
    </header>

    <main class="main-content">
      <slot></slot>
    </main>

    <SettingsDialog v-model:visible="settingsVisible" @save="handleSettingsSave" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRoute } from "vue-router";
import { Brush, Check } from "@element-plus/icons-vue";
import { themes, defaultTheme } from "../constants/themes";
import { applyTheme } from "../utils/theme";
import UserInfo from "./UserInfo.vue";
import SettingsDialog from "./SettingsDialog.vue";

withDefaults(
  defineProps<{
    /** 任务区名称由用户角色决定，不参与路由或权限判断。 */
    workspace?: string;
  }>(),
  { workspace: "工作台" }
);

const currentTheme = ref(defaultTheme.name);
const settingsVisible = ref(false);
const route = useRoute();
const brandHome = computed(() => {
  if (route.path.startsWith("/patient/")) return "/patient/personalInformation";
  if (route.path.startsWith("/admin/")) return "/admin/index";
  return "/doctor/index";
});

const handleThemeChange = (themeName: string) => {
  const theme = themes.find((t) => t.name === themeName);
  if (theme) {
    currentTheme.value = theme.name;
    applyTheme(theme.name);
    localStorage.setItem("theme", themeName);
  }
};

const showSettings = () => {
  settingsVisible.value = true;
};

const handleSettingsSave = (settings: unknown) => {
  console.log("Settings saved:", settings);
};

onMounted(() => {
  const savedTheme = localStorage.getItem("theme");
  if (savedTheme) {
    const theme = themes.find((t) => t.name === savedTheme);
    if (theme) {
      currentTheme.value = theme.name;
      applyTheme(theme.name);
    }
  }
});
</script>

<style>
/* Layout chrome only. Palette tokens live in assets/styles/medical-tokens.css. */
.medical-shell {
  --medical-sidebar-bg: #fbfdff;
  box-sizing: border-box;
  min-width: 0;
  min-height: 100vh;
  padding-top: var(--medical-header-height);
  background: var(--medical-canvas);
  font-family: var(--medical-font-sans);
}

.medical-shell .sidebar {
  box-sizing: border-box;
  position: fixed;
  inset: 0 auto 0 0;
  z-index: 20;
  width: var(--medical-sidebar-width);
  overflow-y: auto;
  padding-bottom: 16px;
  background: var(--medical-sidebar-bg);
  border-right: 1px solid var(--medical-border);
}

.medical-shell .brand {
  display: flex;
  align-items: center;
  gap: 10px;
  height: var(--medical-header-height);
  padding: 0 20px;
  border-bottom: 1px solid var(--medical-border);
  color: var(--medical-text-strong);
  text-decoration: none;
}

.medical-shell .brand:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -3px;
}

.medical-shell .brand img {
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  object-fit: contain;
}

.medical-shell .brand-copy {
  display: flex;
  flex-direction: column;
  gap: 1px;
  white-space: nowrap;
}

.medical-shell .brand-name {
  font-size: 19px;
  font-weight: 700;
  line-height: 25px;
  letter-spacing: 0.02em;
}

.medical-shell .brand-product {
  color: var(--medical-text-secondary);
  font-size: 11px;
  font-weight: 600;
  line-height: 15px;
  letter-spacing: 0.09em;
}

.medical-shell .nav-caption {
  padding: 22px 26px 8px;
  color: var(--medical-text-muted);
  font-size: 12px;
  font-weight: 600;
  line-height: 18px;
  letter-spacing: 0.04em;
}

.medical-shell .header {
  box-sizing: border-box;
  position: fixed;
  inset: 0 0 auto var(--medical-sidebar-width);
  z-index: 30;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  height: var(--medical-header-height);
  padding: 0 28px;
  background: var(--medical-surface);
  border-bottom: 1px solid var(--medical-border);
}

.medical-shell .header h1 {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: var(--medical-text-strong);
  font-size: 18px;
  font-weight: 600;
  line-height: 26px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.medical-shell .user-info {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  gap: 14px;
}

.medical-shell .user-info .theme-button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 11px;
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-md);
  background: var(--medical-surface);
  color: var(--medical-text-secondary);
  font-size: 13px;
  font-weight: 500;
  white-space: nowrap;
  box-shadow: none;
}

.medical-shell .user-info .theme-button:hover,
.medical-shell .user-info .theme-button:focus-visible {
  border-color: var(--el-color-primary-light-5);
  background: var(--medical-primary-soft);
  color: var(--el-color-primary-dark-2);
}

.medical-shell .user-info .theme-button .el-icon {
  font-size: 15px;
}

.medical-shell .user-info .avatar-container {
  gap: 8px;
  padding: 4px 6px;
  border-radius: var(--medical-radius-md);
}

.medical-shell .user-info .avatar-container:hover {
  background: var(--medical-surface-subtle);
}

.medical-shell .user-info .avatar {
  width: 30px;
  height: 30px;
  border: 1px solid var(--medical-border-strong);
}

.medical-shell .user-info .username {
  max-width: 140px;
  overflow: hidden;
  color: var(--medical-text);
  font-size: 14px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.medical-shell .main-content {
  box-sizing: border-box;
  min-width: 0;
  min-height: calc(100vh - var(--medical-header-height));
  margin-left: var(--medical-sidebar-width);
  padding: 24px 28px;
  background: var(--medical-canvas);
}

/* Theme picker is teleported to body by Element Plus, so these rules stay global. */
.theme-dropdown.el-dropdown-menu {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px;
  min-width: 246px;
  padding: 10px;
  border-radius: var(--medical-radius-lg);
}

.theme-dropdown .el-dropdown-menu__item.theme-item {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 38px;
  margin: 0;
  padding: 7px 9px;
  border-radius: var(--medical-radius-sm);
  color: var(--medical-text);
  font-size: 13px;
}

.theme-dropdown .el-dropdown-menu__item.theme-item.is-current {
  background: var(--medical-primary-soft);
  color: var(--el-color-primary-dark-2);
  font-weight: 600;
}

.theme-dropdown .theme-swatch {
  position: relative;
  display: inline-block;
  width: 20px;
  height: 20px;
  flex-shrink: 0;
  border: 1px solid rgba(20, 55, 85, 0.1);
  border-radius: 6px;
}

.theme-dropdown .theme-swatch span {
  position: absolute;
  right: -3px;
  bottom: -3px;
  width: 9px;
  height: 9px;
  border: 1.5px solid #ffffff;
  border-radius: 50%;
}

.theme-dropdown .theme-check {
  margin-left: auto;
  font-size: 14px;
}

@media (max-width: 960px) {
  .medical-shell {
    --medical-sidebar-width: 72px;
  }

  .medical-shell .brand {
    justify-content: center;
    padding: 0;
  }

  .medical-shell .brand-copy,
  .medical-shell .nav-caption {
    display: none;
  }

  .medical-shell .header {
    padding: 0 20px;
  }

  .medical-shell .main-content {
    padding-right: 20px;
    padding-left: 20px;
  }

  .theme-dropdown.el-dropdown-menu {
    min-width: 210px;
    grid-template-columns: 1fr;
  }
}

@media (max-width: 600px) {
  .medical-shell .user-info {
    gap: 8px;
  }

  .medical-shell .user-info .username {
    display: none;
  }
}

@media (max-width: 360px) {
  .medical-shell .header {
    gap: 8px;
    padding: 0 12px;
  }

  .medical-shell .header h1 {
    font-size: 16px;
  }

  .medical-shell .user-info .theme-button {
    width: 34px;
    justify-content: center;
    padding: 0;
  }

  .medical-shell .user-info .theme-button span {
    display: none;
  }
}
</style>
