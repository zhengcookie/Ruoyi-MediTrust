<template>
  <div class="animated-background" :class="currentTheme">
    <div class="background-decoration before"></div>
    <div class="background-decoration after"></div>
    <div class="theme-switcher">
      <el-popover placement="bottom" :width="300" trigger="click">
        <template #reference>
          <el-button>
            <el-icon><Brush /></el-icon>
            主题颜色
          </el-button>
        </template>
        <div class="color-picker">
          <div v-for="theme in themes" :key="theme.name" class="color-option" :class="{ active: currentTheme === theme.name }" @click="switchTheme(theme.name)">
            <div
              class="color-preview"
              :style="{
                background: theme.primary,
              }"
            ></div>
            <span>{{ theme.label }}</span>
          </div>
        </div>
      </el-popover>
    </div>
    <slot :theme="currentTheme" :theme-colors="currentThemeColors"></slot>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from "vue";
import { Brush } from "@element-plus/icons-vue";
import { defaultTheme, themes } from "@/constants/themes";
import { applyTheme } from "@/utils/theme";

const currentTheme = ref(defaultTheme.name);

const currentThemeColors = computed(() => {
  const theme = themes.find((t) => t.name === currentTheme.value);
  return theme || defaultTheme;
});

const switchTheme = (themeName: string) => {
  const theme = themes.find((t) => t.name === themeName) || defaultTheme;
  currentTheme.value = theme.name;
  applyTheme(theme.name);
  localStorage.setItem("theme", theme.name);
};

onMounted(() => {
  const savedTheme = themes.find((theme) => theme.name === localStorage.getItem("theme"));
  switchTheme(savedTheme?.name || defaultTheme.name);
});
</script>

<style scoped>
/* Reuse the saved workspace palette on a flat authentication surface. */
.animated-background {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  width: 100%;
  min-height: 100vh;
  padding: 68px 24px 36px;
  overflow: auto;
  background: var(--medical-canvas);
}

.background-decoration {
  display: none;
}

.theme-switcher {
  position: fixed;
  top: 20px;
  right: 24px;
  z-index: 10;
}

.theme-switcher .el-button {
  background: var(--medical-surface);
  border-color: var(--medical-border);
  color: var(--medical-text);
}

.color-picker {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
  padding: 4px;
}

.color-option {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px;
  border-radius: var(--medical-radius-sm);
  color: var(--medical-text);
  font-size: 13px;
  cursor: pointer;
}

.color-option:hover,
.color-option.active {
  background: var(--medical-primary-soft);
}

.color-option.active {
  color: var(--el-color-primary);
  font-weight: 600;
}

.color-preview {
  width: 20px;
  height: 20px;
  flex-shrink: 0;
  border: 1px solid var(--medical-border);
  border-radius: 4px;
}

@media (max-width: 640px) {
  .animated-background {
    align-items: flex-start;
    padding: 68px 16px 24px;
  }

  .theme-switcher {
    top: 16px;
    right: 16px;
  }
}
</style>
