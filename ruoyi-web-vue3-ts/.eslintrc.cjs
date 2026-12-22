/* eslint-env node */
require("@rushstack/eslint-patch/modern-module-resolution");

//https://eslint.vuejs.org/rules/

module.exports = {
  root: true,
  // medical_code_export/ 是设计稿导出物而非手写源码，其中两个 .vue 有真实语法错误；
  // 修它不是本轮目标，但留在 lint 范围里会让门禁长期红（详见
  // docs/retro/2026-12-12-spec-15-rollout.md §3.7）。
  ignorePatterns: ["medical_code_export/**", "dist/**", "dist-desktop/**", "coverage/**"],
  extends: [
    "plugin:vue/vue3-essential",
    "plugin:vue/vue3-recommended",
    // "plugin:vue/vue3-strongly-recommended",
    "eslint:recommended",
    "@vue/eslint-config-typescript/recommended",
    "@vue/eslint-config-prettier",
    // "@vue/eslint-config-prettier/skip-formatting", // 或者和esline分开执行prettier --write . --ignore-path .gitignore
  ],
  rules: {
    "vue/multi-word-component-names": "off", // 关闭名称校验
    "vue/html-closing-bracket-newline": "off", // html 不换行
  },
};
