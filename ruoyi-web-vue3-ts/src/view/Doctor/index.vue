<template>
  <div class="overview">
    <header class="overview-heading">
      <h2>工作概览</h2>
      <p>查看预约、病历与可信存证概况。</p>
    </header>

    <!-- 医疗业务指标优先；两组数据仍分别来自原有统计接口。 -->
    <section class="medical-section" aria-labelledby="medical-title">
      <div class="section-heading">
        <h3 id="medical-title"><el-icon><FirstAidKit /></el-icon>医疗服务</h3>
        <span class="section-note">预约与病历</span>
      </div>
      <div class="medical-grid">
        <el-card shadow="never" class="panel metric-panel">
          <template #header>
            <div class="panel-heading">
              <el-icon><Calendar /></el-icon>
              <h4>预约数量</h4>
            </div>
          </template>
          <div class="metric">
            <span class="metric-value">{{ systemStats.appointments }}</span>
            <span class="metric-label">当前预约总数</span>
          </div>
        </el-card>
        <el-card shadow="never" class="panel metric-panel">
          <template #header>
            <div class="panel-heading">
              <el-icon><Document /></el-icon>
              <h4>病历数量</h4>
            </div>
          </template>
          <div class="metric">
            <span class="metric-value">{{ systemStats.medicalRecords }}</span>
            <span class="metric-label">当前病历总数</span>
          </div>
        </el-card>
        <el-card shadow="never" class="panel chart-panel">
          <template #header>
            <div class="panel-heading">
              <el-icon><Histogram /></el-icon>
              <h4>业务数据统计</h4>
            </div>
          </template>
          <div
            ref="barChartRef"
            class="chart chart-bar"
            role="img"
            :aria-label="`预约数量 ${systemStats.appointments}，病历数量 ${systemStats.medicalRecords}`"
          ></div>
          <p v-if="systemStatsError" class="chart-message" role="alert">统计加载失败，请稍后刷新。</p>
          <p v-else-if="systemStatsLoading && !systemStatsLoaded" class="chart-message">正在加载统计数据…</p>
        </el-card>
      </div>
    </section>

    <!-- 链上数据是辅助信息：沿用原饼图的两项原始数值，不与医疗业务数量直接比较。 -->
    <section class="chain-section" aria-labelledby="chain-title">
      <div class="section-heading">
        <h3 id="chain-title"><el-icon><Connection /></el-icon>可信存证</h3>
        <span class="section-note">链上信息</span>
      </div>
      <el-card shadow="never" class="panel chain-panel">
        <div class="chain-metrics">
          <div class="chain-metric">
            <span class="metric-label">区块高度</span>
            <span class="chain-value">{{ blockchainStats.blockNumber }}</span>
          </div>
          <div class="chain-metric">
            <span class="metric-label">交易总数</span>
            <span class="chain-value">{{ blockchainStats.transactionCount }}</span>
          </div>
        </div>
        <div class="chain-chart">
          <div
            ref="pieChartRef"
            class="chart chart-pie"
            role="img"
            :aria-label="`区块链数据：区块高度 ${blockchainStats.blockNumber}，交易总数 ${blockchainStats.transactionCount}`"
          ></div>
          <p v-if="blockchainStatsError" class="chart-message" role="alert">存证数据加载失败，请稍后刷新。</p>
          <p v-else-if="blockchainStatsLoading && !blockchainStatsLoaded" class="chart-message">正在加载存证数据…</p>
        </div>
      </el-card>
    </section>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import * as echarts from "echarts";
import { Connection, FirstAidKit, Calendar, Document, Histogram } from "@element-plus/icons-vue";
import { getBlockchainInfo, getUserStatistics } from "../../api/medical";

type ChartInstance = ReturnType<typeof echarts.init>;

const pieChartRef = ref<HTMLElement | null>(null);
const barChartRef = ref<HTMLElement | null>(null);
const charts: Partial<Record<"bar" | "pie", ChartInstance>> = {};
const systemStatsLoading = ref(true);
const systemStatsLoaded = ref(false);
const systemStatsError = ref(false);
const blockchainStatsLoading = ref(true);
const blockchainStatsLoaded = ref(false);
const blockchainStatsError = ref(false);
let unmounted = false;

const blockchainStats = reactive({
  blockNumber: 0,
  transactionCount: 0,
  query: 0,
  queryCount: 0,
});

const systemStats = reactive({
  appointments: 0,
  medicalRecords: 0,
  doctors: 0,
  records: 0,
});

const chartTextStyle = {
  fontFamily: "'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif",
  color: "#526b82",
};

const axisLabel = {
  ...chartTextStyle,
  fontSize: 13,
};

function resizeCharts() {
  charts.bar?.resize();
  charts.pie?.resize();
}

function renderBarChart() {
  if (!barChartRef.value) return;
  charts.bar = echarts.init(barChartRef.value);
  charts.bar.setOption({
    animation: false,
    aria: { enabled: true },
    textStyle: chartTextStyle,
    tooltip: {
      trigger: "axis",
      axisPointer: { type: "shadow", shadowStyle: { color: "rgba(2, 119, 189, 0.04)" } },
      backgroundColor: "#ffffff",
      borderColor: "#dce7f0",
      borderWidth: 1,
      padding: [10, 12],
      textStyle: { color: "#1c354d", fontSize: 13 },
    },
    grid: { top: 20, left: 14, right: 16, bottom: 10, containLabel: true },
    xAxis: {
      type: "category",
      data: ["预约数量", "病历数量"],
      axisTick: { show: false },
      axisLine: { lineStyle: { color: "#d9e4ee" } },
      axisLabel: { ...axisLabel, margin: 14 },
    },
    yAxis: {
      type: "value",
      minInterval: 1,
      axisLabel,
      splitLine: { lineStyle: { color: "#e7eef5", type: "dashed" } },
    },
    series: [
      {
        name: "业务数据",
        type: "bar",
        barWidth: 52,
        data: [
          { value: systemStats.appointments, itemStyle: { color: "#0277bd" } },
          { value: systemStats.medicalRecords, itemStyle: { color: "#3d9ac4" } },
        ],
        itemStyle: { borderRadius: [4, 4, 0, 0] },
        emphasis: { disabled: true },
      },
    ],
  });
}

function renderPieChart() {
  if (!pieChartRef.value) return;
  charts.pie = echarts.init(pieChartRef.value);
  charts.pie.setOption({
    animation: false,
    aria: { enabled: true },
    textStyle: chartTextStyle,
    tooltip: {
      trigger: "item",
      backgroundColor: "#ffffff",
      borderColor: "#dce7f0",
      borderWidth: 1,
      padding: [10, 12],
      textStyle: { color: "#1c354d", fontSize: 13 },
    },
    legend: {
      bottom: 2,
      left: "center",
      icon: "circle",
      itemWidth: 8,
      itemHeight: 8,
      itemGap: 18,
      textStyle: { ...chartTextStyle, fontSize: 12 },
    },
    series: [
      {
        name: "区块链数据",
        type: "pie",
        radius: ["42%", "65%"],
        center: ["50%", "43%"],
        color: ["#9dbbd0", "#cbdbe6"],
        padAngle: 2,
        itemStyle: { borderRadius: 3 },
        label: { show: false },
        labelLine: { show: false },
        emphasis: { scale: true, scaleSize: 3 },
        data: [
          { value: blockchainStats.blockNumber, name: "区块高度" },
          { value: blockchainStats.transactionCount, name: "交易总数" },
        ],
      },
    ],
  });
}

async function initPieChart() {
  try {
    const response = await getBlockchainInfo();
    if (unmounted) return;
    if (!response) {
      console.error("Blockchain data response is empty");
      blockchainStatsError.value = true;
      return;
    }
    const blockNumber = response.blockNumber || 0;
    const transactionCount = response.transactionCount || 0;
    blockchainStats.blockNumber = blockNumber;
    blockchainStats.transactionCount = transactionCount;
    blockchainStatsLoaded.value = true;
    await nextTick();
    if (!unmounted) renderPieChart();
  } catch (error) {
    if (!unmounted) blockchainStatsError.value = true;
    console.error("Failed to load blockchain data:", error);
  } finally {
    if (!unmounted) blockchainStatsLoading.value = false;
  }
}

async function initBarChart() {
  try {
    const response = await getUserStatistics();
    if (unmounted) return;
    if (!response) {
      console.error("System data response is empty");
      systemStatsError.value = true;
      return;
    }
    const appointments = response.appointment || 0;
    const medicalRecords = response.medicalRecord || 0;
    systemStats.appointments = appointments;
    systemStats.medicalRecords = medicalRecords;
    systemStatsLoaded.value = true;
    await nextTick();
    if (!unmounted) renderBarChart();
  } catch (error) {
    if (!unmounted) systemStatsError.value = true;
    console.error("Failed to load system data:", error);
  } finally {
    if (!unmounted) systemStatsLoading.value = false;
  }
}

onMounted(() => {
  window.addEventListener("resize", resizeCharts);
  initBarChart();
  initPieChart();
});

onBeforeUnmount(() => {
  unmounted = true;
  window.removeEventListener("resize", resizeCharts);
  charts.bar?.dispose();
  charts.pie?.dispose();
});
</script>

<style scoped>
.overview {
  width: 100%;
  max-width: var(--medical-content-max);
  margin: 0 auto;
  color: var(--medical-text);
}

.overview-heading {
  margin-bottom: 20px;
}

.overview-heading h2 {
  margin: 0 0 6px;
  color: var(--medical-text-strong);
  font-size: 26px;
  font-weight: 650;
  line-height: 36px;
  letter-spacing: -0.02em;
}

.overview-heading p {
  margin: 0;
  color: var(--medical-text-secondary);
  font-size: 14px;
  line-height: 22px;
}

.section-heading {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}

.section-heading h3 {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  color: var(--medical-text-strong);
  font-size: 17px;
  font-weight: 600;
  line-height: 24px;
}

.section-heading h3 .el-icon {
  color: var(--el-color-primary);
  font-size: 19px;
}

.section-note {
  margin-left: 2px;
  color: var(--medical-text-muted);
  font-size: 13px;
}

.chain-section {
  margin-top: 20px;
}

.medical-grid {
  display: grid;
  grid-template-columns: minmax(172px, 0.29fr) minmax(172px, 0.29fr) minmax(0, 1fr);
  gap: 20px;
  align-items: stretch;
}

.panel {
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-lg);
  background: var(--medical-surface);
  box-shadow: var(--medical-shadow-card);
}

.panel :deep(.el-card__header) {
  padding: 15px 22px;
  border-bottom-color: var(--medical-border);
}

.panel :deep(.el-card__body) {
  padding: 0;
}

.panel-heading {
  display: flex;
  align-items: center;
  gap: 8px;
}

.panel-heading .el-icon {
  color: var(--medical-text-secondary);
  font-size: 17px;
}

.panel-heading h4 {
  margin: 0;
  color: var(--medical-text);
  font-size: 15px;
  font-weight: 600;
  line-height: 22px;
}

.metric-panel {
  background: var(--medical-surface);
}

.metric-panel :deep(.el-card__header) {
  background: var(--medical-surface-subtle);
}

.metric {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 24px 22px 27px;
}

.metric-value {
  color: var(--el-color-primary-dark-2);
  font-size: 42px;
  font-variant-numeric: tabular-nums;
  font-weight: 650;
  line-height: 52px;
  letter-spacing: -0.025em;
}

.metric-label {
  color: var(--medical-text-secondary);
  font-size: 13px;
  font-weight: 500;
  line-height: 22px;
}

.chart-panel :deep(.el-card__body) {
  position: relative;
}

.chart {
  width: 100%;
}

.chart-bar {
  height: 210px;
}

.chart-pie {
  height: 164px;
}

.chart-message {
  margin: 0;
  padding: 16px 22px;
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 20px;
}

.chain-panel {
  background: var(--medical-surface);
}

.chain-panel :deep(.el-card__body) {
  display: flex;
  align-items: center;
  padding: 18px 22px;
  gap: 32px;
}

.chain-metrics {
  display: flex;
  flex-shrink: 0;
  flex-direction: column;
  gap: 16px;
  padding-left: 14px;
  border-left: 2px solid #cbdbe6;
}

.chain-metric {
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.chain-value {
  color: var(--medical-text);
  font-size: 22px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  line-height: 29px;
}

.chain-chart {
  position: relative;
  flex: 1;
  min-width: 0;
}

.chain-chart .chart-message {
  position: absolute;
  inset: 48px 0 auto;
  text-align: center;
}

@media (max-width: 1180px) {
  .medical-grid {
    grid-template-columns: minmax(156px, 0.3fr) minmax(156px, 0.3fr) minmax(0, 1fr);
    gap: 16px;
  }

  .metric-value {
    font-size: 38px;
  }
}

@media (max-width: 960px) {
  .medical-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .metric-panel {
    grid-column: span 1;
  }

  .chart-panel {
    grid-column: 1 / -1;
  }
}

@media (max-width: 600px) {
  .medical-grid {
    grid-template-columns: 1fr;
  }

  .chain-panel :deep(.el-card__body) {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
  }

  .chain-metrics {
    flex-direction: row;
    gap: 28px;
  }
}
</style>
