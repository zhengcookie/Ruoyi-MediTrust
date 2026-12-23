import { createApp } from "vue";
import "@/style.css";
import ElementPlus from "element-plus";
import "element-plus/dist/index.css";
import "@/assets/styles/medical-tokens.css";
import OperationSummary from "@/view/Admin/OperationSummary.vue";

// Browser-only rendering harness: Playwright supplies the API response.
createApp(OperationSummary).use(ElementPlus).mount("#app");
