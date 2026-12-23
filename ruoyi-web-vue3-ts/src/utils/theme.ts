import { themes, defaultTheme } from "../constants/themes";

const toRgb = (color: string) => {
  const value = parseInt(color.replace("#", ""), 16);
  return [(value >> 16) & 255, (value >> 8) & 255, value & 255];
};

/** Mix a theme colour with white/black for Element Plus's tint variables. */
const mixColor = (color: string, target: "#ffffff" | "#000000", weight: number) => {
  const rgb = toRgb(color);
  const other = toRgb(target);
  return (
    "#" +
    rgb
      .map((channel, index) =>
        Math.round(channel * (1 - weight) + other[index] * weight)
          .toString(16)
          .padStart(2, "0")
      )
      .join("")
  );
};

// 应用主题
export const applyTheme = (themeName: string) => {
  const theme = themes.find((t) => t.name === themeName) || defaultTheme;
  const root = document.documentElement;

  // Keep both the legacy variables (used by existing pages) and Element Plus in sync.
  const primaryRgb = toRgb(theme.primary).join(", ");
  const secondaryRgb = toRgb(theme.secondary).join(", ");
  root.style.setProperty("--primary-color", theme.primary);
  root.style.setProperty("--secondary-color", theme.secondary);
  root.style.setProperty("--primary-color-rgb", primaryRgb);
  root.style.setProperty("--secondary-color-rgb", secondaryRgb);
  root.style.setProperty("--el-color-primary", theme.primary);
  root.style.setProperty("--el-color-primary-rgb", primaryRgb);
  root.style.setProperty("--el-color-primary-light-3", mixColor(theme.primary, "#ffffff", 0.3));
  root.style.setProperty("--el-color-primary-light-5", mixColor(theme.primary, "#ffffff", 0.5));
  root.style.setProperty("--el-color-primary-light-7", mixColor(theme.primary, "#ffffff", 0.7));
  root.style.setProperty("--el-color-primary-light-8", mixColor(theme.primary, "#ffffff", 0.8));
  root.style.setProperty("--el-color-primary-light-9", mixColor(theme.primary, "#ffffff", 0.9));
  root.style.setProperty("--el-color-primary-dark-2", mixColor(theme.primary, "#000000", 0.2));
  root.style.setProperty("--medical-primary-soft", mixColor(theme.primary, "#ffffff", 0.92));
  root.style.setProperty("--medical-primary-soft-strong", mixColor(theme.primary, "#ffffff", 0.86));
  root.style.setProperty("--background-gradient-start", theme.gradientStart);
  root.style.setProperty("--background-gradient-end", theme.gradientEnd);
  root.style.setProperty("--text-color", theme.textColor);
  root.style.setProperty("--text-color-secondary", theme.textColorSecondary);
  root.style.setProperty("--header-text-color", theme.headerTextColor || theme.textColor);
  root.style.setProperty("--card-background", "rgba(255, 255, 255, 0.95)");
  root.style.setProperty("--header-background", "#ffffff");
  root.style.setProperty("--menu-hover", adjustOpacity(theme.primary, 0.08));
  root.style.setProperty("--table-text-color", "#2c3e50");
  root.style.setProperty("--table-header-color", "#606266");
  root.style.setProperty("--table-row-hover", "#f5f7fa");
};

// 调整颜色亮度的辅助函数
export const adjustColor = (color: string, percent: number) => {
  const num = parseInt(color.replace("#", ""), 16);
  const amt = Math.round(2.55 * percent);
  const R = (num >> 16) + amt;
  const G = ((num >> 8) & 0x00ff) + amt;
  const B = (num & 0x0000ff) + amt;
  return "#" + (0x1000000 + (R < 255 ? (R < 1 ? 0 : R) : 255) * 0x10000 + (G < 255 ? (G < 1 ? 0 : G) : 255) * 0x100 + (B < 255 ? (B < 1 ? 0 : B) : 255)).toString(16).slice(1);
};

// 根据背景色计算对比度最佳的文字颜色
export const getContrastYIQ = (hexcolor: string) => {
  const r = parseInt(hexcolor.substring(1, 3), 16);
  const g = parseInt(hexcolor.substring(3, 5), 16);
  const b = parseInt(hexcolor.substring(5, 7), 16);
  const yiq = (r * 299 + g * 587 + b * 114) / 1000;
  return yiq >= 128 ? "#000000" : "#ffffff";
};

// 调整颜色透明度
export const adjustOpacity = (color: string, opacity: number) => {
  if (color.startsWith("#")) {
    const r = parseInt(color.slice(1, 3), 16);
    const g = parseInt(color.slice(3, 5), 16);
    const b = parseInt(color.slice(5, 7), 16);
    return `rgba(${r}, ${g}, ${b}, ${opacity})`;
  }
  return color;
};
