<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, nextTick } from 'vue';
import * as echarts from 'echarts';
import { api } from '../api';

const d = ref<any>({
  users: 0,
  questions: 0,
  exams: 0,
  attempts: 0,
  pendingGrades: 0,
});

const chartEl = ref<HTMLDivElement | null>(null);
let chart: echarts.ECharts | null = null;

function draw() {
  if (!chartEl.value) return;
  if (!chart) chart = echarts.init(chartEl.value);

  chart.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 35, right: 20, top: 25, bottom: 30 },
    xAxis: {
      type: 'category',
      data: ['用户', '题目', '考试', '考试人次'],
    },
    yAxis: { type: 'value', minInterval: 1 },
    series: [{
      type: 'bar',
      barWidth: 42,
      data: [d.value.users, d.value.questions, d.value.exams, d.value.attempts],
      itemStyle: { borderRadius: [6, 6, 0, 0] },
    }],
  });
}

function resize() {
  chart?.resize();
}

onMounted(async () => {
  d.value = await api.dashboard();
  await nextTick();
  draw();
  window.addEventListener('resize', resize);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', resize);
  chart?.dispose();
  chart = null;
});
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">数据总览</h2>
        <p class="muted">考试与教学概况</p>
      </div>
    </div>

    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-label">用户总数</div>
        <div class="stat-value">{{ d.users }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">题库题目</div>
        <div class="stat-value">{{ d.questions }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">考试场次</div>
        <div class="stat-value">{{ d.exams }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">考试人次</div>
        <div class="stat-value">{{ d.attempts }}</div>
      </div>
    </div>

    <div class="content-card" style="margin-top: 18px">
      <h3>业务数据统计</h3>
      <div ref="chartEl" style="height: 280px; width: 100%" />
    </div>

    <div class="content-card" style="margin-top: 18px">
      <h3>待办</h3>
      <div class="listing-row">
        <span>待人工阅卷 <strong>{{ d.pendingGrades }}</strong> 份</span>
        <RouterLink class="text-action" to="/grading">进入阅卷</RouterLink>
      </div>
      <div class="listing-row">
        <span>查看发券进度和剩余库存</span>
        <RouterLink class="text-action" to="/learning-admin">课程运营</RouterLink>
      </div>
    </div>
  </div>
</template>
