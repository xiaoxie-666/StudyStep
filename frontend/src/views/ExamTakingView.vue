<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { api } from '../api';
import { venueTime } from '../api/learning';

interface Question { questionId: number; type: string; content: string; options: string[]; answer: string; version: number }
interface Attempt {
  attemptId: number; examTitle: string; status: string; deadlineAt: string; serverTime?: string; questions: Question[];
}
const route = useRoute();
const router = useRouter();
const attempt = ref<Attempt>();
const index = ref(0);
const answers = reactive<Record<number, string>>({});
const versions = reactive<Record<number, number>>({});
const multi = reactive<Record<number, string[]>>({});
const pending = reactive(new Map<number, string>());
const conflicts = reactive(new Set<number>());
const remaining = ref(0);
const saving = ref(false);
const saveText = ref('自动保存已开启');
const submitting = ref(false);
const loadFailed = ref(false);
let timer: number | undefined;
let debounce: number | undefined;
let running: Promise<boolean> | undefined;
let clockOffset = 0;
let retryAfter = 0;
let active = true;
const current = computed(() => attempt.value?.questions[index.value]);
const timeText = computed(() => [Math.floor(remaining.value / 3600), Math.floor(remaining.value % 3600 / 60), remaining.value % 60]
  .map(value => String(value).padStart(2, '0')).join(':'));
const id = () => Number(route.params.id);

function code(option: string) {
  const separator = option.indexOf('.');
  return separator > 0 ? option.slice(0, separator).trim() : option;
}
function tick() {
  if (!attempt.value || attempt.value.status !== 'IN_PROGRESS') return;
  remaining.value = Math.max(0, Math.ceil((venueTime(attempt.value.deadlineAt) - Date.now() - clockOffset) / 1000));
  if (remaining.value === 0 && Date.now() >= retryAfter) {
    retryAfter = Date.now() + 5000;
    void submit(true);
  }
}
async function load() {
  loadFailed.value = false;
  try {
    attempt.value = await api.attempt(id());
    if (!active || !attempt.value) return;
    for (const question of attempt.value.questions) {
      answers[question.questionId] = question.answer || '';
      versions[question.questionId] = question.version || 0;
      multi[question.questionId] = (question.answer || '').split(',').filter(Boolean);
    }
    if (attempt.value.serverTime) clockOffset = venueTime(attempt.value.serverTime) - Date.now();
    tick();
    window.clearInterval(timer);
    if (attempt.value.status === 'IN_PROGRESS') timer = window.setInterval(tick, 500);
  } catch {
    loadFailed.value = true;
  }
}
function scheduleSave(question: Question) {
  if (!attempt.value || attempt.value.status !== 'IN_PROGRESS') return;
  pending.set(question.questionId, answers[question.questionId] ?? '');
  saveText.value = conflicts.size ? '存在版本冲突，请确认是否覆盖' : '答案待保存';
  window.clearTimeout(debounce);
  debounce = window.setTimeout(() => void flush(), 320);
}
function onMultiChange(values: unknown[], question: Question) {
  const chosen = values.map(String).sort();
  multi[question.questionId] = chosen;
  answers[question.questionId] = chosen.join(',');
  scheduleSave(question);
}
function flush(): Promise<boolean> {
  if (running) return running;
  running = drain().finally(() => { running = undefined; });
  return running;
}
async function drain(): Promise<boolean> {
  if (pending.size === 0) return true;
  saving.value = true;
  try {
    while (active) {
      const entry = [...pending].find(([questionId]) => !conflicts.has(questionId));
      if (!entry) break;
      const [questionId, answer] = entry;
      try {
        const reply = await api.saveAnswer(id(), { questionId, answer, version: versions[questionId] ?? 0 });
        versions[questionId] = reply.version;
        if (pending.get(questionId) === answer) pending.delete(questionId);
      } catch (error: any) {
        if (error.response?.status === 409) {
          const latest: Attempt | undefined = await api.attempt(id()).catch(() => undefined);
          if (latest?.status === 'IN_PROGRESS') {
            const saved = latest.questions.find(question => question.questionId === questionId);
            if (saved) versions[questionId] = saved.version;
            if (saved?.answer === pending.get(questionId)) pending.delete(questionId);
            else conflicts.add(questionId);
            continue;
          }
          if (latest) {
            attempt.value = latest;
            saveText.value = '考试已结束，待保存内容未提交';
            return false;
          }
        }
        saveText.value = '保存失败，等待重试';
        return false;
      }
    }
    saveText.value = conflicts.size ? '存在版本冲突，请确认是否覆盖' : '答案已保存';
    return pending.size === 0;
  } finally {
    saving.value = false;
  }
}
async function retry() {
  if (conflicts.size) {
    try { await ElMessageBox.confirm('确认用当前页面的答案覆盖服务器上的对应题目？', '答案版本冲突'); }
    catch { return; }
  }
  conflicts.clear();
  await flush();
}
async function submit(auto = false) {
  if (!attempt.value || attempt.value.status !== 'IN_PROGRESS' || submitting.value) return;
  submitting.value = true;
  try {
    if (!auto) {
      try { await ElMessageBox.confirm('确认交卷？交卷后不能再修改答案。', '交卷确认'); }
      catch { return; }
      window.clearTimeout(debounce);
      if (!(await flush())) {
        ElMessage.warning('请先处理未保存的答案');
        return;
      }
    }
    await api.submitExam(id());
    window.clearInterval(timer);
    ElMessage.success(auto ? '考试时间结束，已自动交卷' : '交卷成功');
    await router.push('/results');
  } catch {
    // Keep the deadline timer running and allow a retry.
  } finally {
    submitting.value = false;
  }
}
function warnUnsaved(event: BeforeUnloadEvent) {
  if (pending.size && attempt.value?.status === 'IN_PROGRESS') event.preventDefault();
}
onMounted(() => { window.addEventListener('beforeunload', warnUnsaved); void load(); });
onUnmounted(() => {
  active = false;
  window.clearInterval(timer);
  window.clearTimeout(debounce);
  window.removeEventListener('beforeunload', warnUnsaved);
});
</script>

<template>
  <div class="page exam-page" v-if="attempt && current">
    <header class="page-header exam-sticky">
      <div><h1 class="page-title">{{ attempt.examTitle }}</h1><div class="exam-meta">共 {{ attempt.questions.length }} 道题</div></div>
      <div class="action-group"><strong class="exam-clock">{{ timeText }}</strong><el-button type="primary" :loading="submitting"
        :disabled="attempt.status !== 'IN_PROGRESS'" @click="submit()">交卷</el-button></div>
    </header>
    <div class="exam-layout">
      <section class="question-card">
        <el-tag effect="plain">{{ ({SINGLE:'单选',MULTIPLE:'多选',JUDGE:'判断',FILL:'填空',SUBJECTIVE:'问答'} as Record<string,string>)[current.type] || current.type }}</el-tag>
        <h2>{{ index + 1 }}. {{ current.content }}</h2>
        <div class="answer-options">
          <el-radio-group v-if="current.type === 'SINGLE' || current.type === 'JUDGE'" v-model="answers[current.questionId]"
                          :disabled="submitting || attempt.status !== 'IN_PROGRESS'" @change="scheduleSave(current!)">
            <el-radio v-for="option in current.options" :key="option" :value="code(option)">{{ option }}</el-radio>
          </el-radio-group>
          <el-checkbox-group v-else-if="current.type === 'MULTIPLE'" :model-value="multi[current.questionId] || []"
                             :disabled="submitting || attempt.status !== 'IN_PROGRESS'" @change="onMultiChange($event, current!)">
            <el-checkbox v-for="option in current.options" :key="option" :value="code(option)">{{ option }}</el-checkbox>
          </el-checkbox-group>
          <el-input v-else v-model="answers[current.questionId]" type="textarea" :rows="5" placeholder="请输入答案"
                    :disabled="submitting || attempt.status !== 'IN_PROGRESS'" @input="scheduleSave(current!)" />
        </div>
        <div class="listing-row exam-controls">
          <el-button :disabled="index === 0" @click="index--">上一题</el-button>
          <div class="action-group"><span aria-live="polite">{{ saving ? '保存中…' : saveText }}</span>
            <el-button v-if="pending.size && !saving && attempt.status === 'IN_PROGRESS'" text @click="retry">重试保存</el-button></div>
          <el-button :disabled="index === attempt.questions.length - 1" @click="index++">下一题</el-button>
        </div>
      </section>
      <aside class="question-nav"><h3>答题卡</h3>
        <p class="muted">已答 {{ Object.values(answers).filter(Boolean).length }} / {{ attempt.questions.length }}</p>
        <div class="q-grid"><button v-for="(q, i) in attempt.questions" :key="q.questionId"
          :class="{ active: i === index, answered: !!answers[q.questionId], unsaved: pending.has(q.questionId) }"
          :aria-label="'第 ' + (i + 1) + ' 题'" @click="index = i">{{ i + 1 }}</button></div>
      </aside>
    </div>
  </div>
  <el-result v-else-if="loadFailed" icon="warning" title="考试加载失败">
    <template #extra><el-button @click="load">重试</el-button></template>
  </el-result>
  <el-skeleton v-else animated :rows="7" class="page" />
</template>
