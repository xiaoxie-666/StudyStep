<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { api } from '../api';
import { learning, venueTime, type Activity, type Claim, type CourseExam, type Detail } from '../api/learning';

const route = useRoute();
const router = useRouter();
const detail = ref<Detail>();
const exams = ref<CourseExam[]>([]);
const claims = ref<Record<number, Claim | null>>({});
const active = ref<Record<number, boolean>>({});
const loading = ref(true);
const error = ref(false);
const examError = ref(false);
const clock = ref(Date.now());
const materialSections = computed(() => {
  const lesson = detail.value?.unlocked ? detail.value.lesson?.trim() : '';
  if (!lesson) return [];
  return lesson.split(/(?=^##[ \t]+)/m).map(section => {
    const heading = /^##[ \t]+(.+)\n?/.exec(section);
    return {
      title: heading?.[1].trim() ?? '学习讲义',
      text: (heading ? section.slice(heading[0].length) : section).trim(),
    };
  }).filter(section => section.text);
});
let epoch = 0;
const timers = new Map<number, number>();
const clockTimer = window.setInterval(() => { clock.value = Date.now(); }, 1000);
let clockOffset = 0;

function clearPolls() {
  timers.forEach(timer => window.clearTimeout(timer));
  timers.clear();
}
async function load() {
  const currentEpoch = ++epoch;
  const courseId = Number(route.params.id);
  clearPolls();
  detail.value = undefined;
  exams.value = [];
  claims.value = {};
  active.value = {};
  error.value = false;
  examError.value = false;
  loading.value = true;
  try {
    const result = await learning.detail(courseId);
    if (currentEpoch !== epoch) return;
    detail.value = result;
    if (result.activities[0]) clockOffset = venueTime(result.activities[0].serverTime) - Date.now();
    if (result.unlocked) {
      try {
        const available = await learning.exams(courseId);
        if (currentEpoch === epoch) exams.value = available;
      } catch {
        if (currentEpoch === epoch) examError.value = true;
      }
    } else {
      await Promise.all(result.activities.map(activity => query(activity.id, currentEpoch)));
    }
  } catch {
    if (currentEpoch === epoch) error.value = true;
  } finally {
    if (currentEpoch === epoch) loading.value = false;
  }
}
async function query(id: number, revision = epoch, attempt = 0) {
  if (timers.has(id)) window.clearTimeout(timers.get(id));
  try {
    const status = await learning.claimStatus(id);
    if (revision !== epoch) return;
    claims.value[id] = status;
    if (status?.status === 'PENDING' && attempt < 10) {
      timers.set(id, window.setTimeout(() => void query(id, revision, attempt + 1), Math.min(6000, 800 + attempt * 600)));
    }
  } catch {
    // The request error is shown by the API interceptor. The card still offers a manual query.
  }
}
async function take(activity: Activity) {
  const revision = epoch;
  active.value[activity.id] = true;
  try {
    const claim = await learning.claim(activity.id);
    if (revision === epoch) {
      claims.value[activity.id] = claim;
      if (claim.status === 'PENDING') void query(activity.id, revision);
    }
  } catch {
    if (revision === epoch) void query(activity.id, revision);
  } finally {
    if (revision === epoch) active.value[activity.id] = false;
  }
}
function activityState(activity: Activity) {
  const now = clock.value + clockOffset;
  if (activity.status === 'CLOSED' || now >= venueTime(activity.endsAt)) return '已结束';
  if (now < venueTime(activity.startsAt)) return '未开始';
  return activity.stockLeft > 0 ? '领取课券' : '已领完';
}
function expired(activity: Activity) {
  return clock.value + clockOffset >= venueTime(activity.redeemBy);
}
async function unlock(activity: Activity) {
  const revision = epoch;
  active.value[activity.id] = true;
  try {
    const coupons = await learning.coupons();
    if (revision !== epoch) return;
    const coupon = coupons.find(row => row.courseId === activity.courseId && row.status === 'UNUSED');
    if (!coupon) {
      await load();
      if (!detail.value?.unlocked) ElMessage.warning('暂无可核销课券，请查看我的课券');
      return;
    }
    await learning.redeem(coupon.id);
    if (revision === epoch) {
      await load();
      if (detail.value?.unlocked) ElMessage.success('课程资料和测验已解锁');
    }
  } finally {
    if (revision === epoch) active.value[activity.id] = false;
  }
}
function downloadMaterial() {
  const current = detail.value;
  if (!current?.unlocked || !current.lesson) return;
  const file = new Blob(['\uFEFF', current.course.title, '\r\n\r\n', current.lesson.replace(/\r?\n/g, '\r\n')],
    { type: 'text/plain;charset=utf-8' });
  const url = URL.createObjectURL(file);
  const link = document.createElement('a');
  link.href = url;
  link.download = 'studystep-course-' + current.course.id + '-notes.txt';
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
const format = (time: string) => time.replace('T', ' ').slice(0, 16);
async function start(exam: CourseExam) {
  const attempt = await api.startExam(exam.id);
  if (attempt.status === 'IN_PROGRESS') await router.push(`/candidate/attempt/${attempt.attemptId}`);
  else {
    ElMessage.info('这场测验已交卷');
    await router.push('/results');
  }
}
watch(() => route.params.id, load, { immediate: true });
onUnmounted(() => { epoch++; clearPolls(); window.clearInterval(clockTimer); });
</script>

<template>
  <div class="page learning-page">
    <RouterLink class="back-link" to="/courses">← 课程广场</RouterLink>
    <el-skeleton v-if="loading" animated :rows="7" />
    <el-result v-else-if="error" icon="warning" title="课程加载失败">
      <template #extra><el-button @click="load">重试</el-button></template>
    </el-result>
    <template v-else-if="detail">
      <header class="learning-heading"><p class="course-kicker">{{ detail.course.category }}</p>
        <h1>{{ detail.course.title }}</h1><p>{{ detail.course.summary }}</p></header>
      <template v-if="detail.unlocked">
        <section class="content-card lesson-card">
          <div class="material-header">
            <h2>课程资料</h2>
            <el-button v-if="materialSections.length" @click="downloadMaterial">下载讲义</el-button>
          </div>
          <div v-for="(section, index) in materialSections" :key="index" class="material-section">
            <h3>{{ section.title }}</h3>
            <p>{{ section.text }}</p>
          </div>
          <el-empty v-if="!materialSections.length" description="暂未发布课程资料" />
        </section>
        <section class="content-card lesson-card">
          <h2>课程测验</h2>
          <el-button v-if="examError" @click="load">重新加载测验</el-button>
          <p v-else-if="!exams.length" class="muted">当前没有开放的测验。</p>
          <div v-for="exam in exams" :key="exam.id" class="listing-row">
            <div><strong>{{ exam.title }}</strong><p>{{ exam.questionCount }} 道题 · {{ exam.durationMinutes }} 分钟</p></div>
            <el-button type="primary" @click="start(exam)">进入测验</el-button>
          </div>
        </section>
      </template>
      <section v-else class="content-card lesson-card">
        <h2>课程资料与测验</h2>
        <p>领取课券并核销后，即可阅读和下载讲义、参加本课程测验。</p>
      </section>
      <section v-if="!detail.unlocked" class="content-card lesson-card">
        <h2>课券活动</h2>
        <el-empty v-if="!detail.activities.length" description="当前暂无课券活动" />
        <div v-for="activity in detail.activities" :key="activity.id" class="listing-row">
          <div><strong>{{ activity.title }}</strong><p>{{ format(activity.startsAt) }} 至 {{ format(activity.endsAt) }}（北京时间）</p></div>
          <div class="action-group">
            <el-button v-if="claims[activity.id]?.status === 'ISSUED' && !expired(activity)" type="primary"
                       :loading="active[activity.id]" @click="unlock(activity)">核销并解锁</el-button>
            <el-tag v-else-if="claims[activity.id]?.status === 'ISSUED'" type="info">课券已过期</el-tag>
            <el-button v-else-if="claims[activity.id]?.status === 'PENDING'" @click="query(activity.id)">发券中 · 查询</el-button>
            <template v-else>
              <el-button text @click="query(activity.id)">查询领取状态</el-button>
              <el-button type="primary" :loading="active[activity.id]" :disabled="activityState(activity) !== '领取课券'"
                         @click="take(activity)">{{ activityState(activity) }}</el-button>
            </template>
          </div>
        </div>
      </section>
    </template>
  </div>
</template>
