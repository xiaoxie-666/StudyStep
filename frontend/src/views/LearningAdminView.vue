<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { learning, type Activity, type ActivityInput, type Course, type CourseInput } from '../api/learning';

const courses = ref<Course[]>([]);
const activities = ref<Activity[]>([]);
const tab = ref('activities');
const courseDialog = ref(false);
const activityDialog = ref(false);
const busy = ref(false);
const loading = ref(true);
const loadError = ref(false);
const editing = ref<number>();
const course = reactive<CourseInput>({ title: '', category: '', summary: '', lesson: '' });
const activity = reactive<ActivityInput>({ courseId: undefined, title: '', stock: 100, startsAt: '', endsAt: '', redeemBy: '' });
const local = (offset: number) => new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
}).format(new Date(Date.now() + offset)).replace(' ', 'T');

async function load() {
  loading.value = true;
  loadError.value = false;
  try { [courses.value, activities.value] = await Promise.all([learning.adminCourses(), learning.activities()]); }
  catch { loadError.value = true; }
  finally { loading.value = false; }
}
async function openCourse(row?: Course) {
  editing.value = row?.id;
  if (row) Object.assign(course, row, { lesson: await learning.adminLesson(row.id) });
  else Object.assign(course, { title: '', category: '', summary: '', lesson: '' });
  courseDialog.value = true;
}
async function saveCourse() {
  if (busy.value) return;
  busy.value = true;
  try {
    const { title, category, summary, lesson } = course;
    await learning.saveCourse({ title, category, summary, lesson }, editing.value);
    courseDialog.value = false;
    ElMessage.success('课程已保存');
    await load();
  } finally { busy.value = false; }
}
function newActivity() {
  Object.assign(activity, {
    courseId: courses.value[0]?.id, title: '', stock: 100, startsAt: local(-60000),
    endsAt: local(86400000), redeemBy: local(604800000),
  });
  activityDialog.value = true;
}
async function saveActivity() {
  if (busy.value) return;
  busy.value = true;
  try {
    await learning.createActivity(activity);
    activityDialog.value = false;
    ElMessage.success('活动已发布');
    await load();
  } finally { busy.value = false; }
}
async function close(id: number) {
  try { await ElMessageBox.confirm('结束后将停止受理，本活动已领课券仍可核销。', '结束活动'); }
  catch { return; }
  await learning.closeActivity(id);
  await load();
}
const displayTime = (value: string) => value.replace('T', ' ').slice(0, 16);
onMounted(load);
</script>

<template>
  <div class="page learning-page">
    <header class="learning-heading"><h1>课程运营</h1><p>维护课程内容、发布课券并跟踪发券进度。</p></header>
    <div class="content-card" v-loading="loading">
      <el-alert v-if="loadError" type="warning" title="运营数据加载失败" :closable="false">
        <el-button text @click="load">重新加载</el-button>
      </el-alert>
      <el-tabs v-model="tab">
        <el-tab-pane label="课券活动" name="activities">
          <div class="toolbar"><el-button type="primary" :disabled="!courses.length" @click="newActivity">发布活动</el-button>
            <el-button @click="load">刷新状态</el-button></div>
          <el-table :data="activities" style="width:100%">
            <el-table-column prop="title" label="活动" min-width="190" />
            <el-table-column prop="courseTitle" label="课程" min-width="145" />
            <el-table-column label="剩余 / 总量" min-width="110"><template #default="{row}">{{ row.stockLeft }} / {{ row.stockTotal }}</template></el-table-column>
            <el-table-column prop="pending" label="发券中" width="90" /><el-table-column prop="issued" label="已发券" width="90" />
            <el-table-column label="领取截止" min-width="150"><template #default="{row}">{{ displayTime(row.endsAt) }}</template></el-table-column>
            <el-table-column label="操作" width="100"><template #default="{row}">
              <el-button v-if="row.status === 'OPEN' && row.serverTime < row.endsAt" link type="danger" @click="close(row.id)">结束</el-button>
              <span v-else class="muted">已结束</span>
            </template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="课程管理" name="courses">
          <div class="toolbar"><el-button type="primary" @click="openCourse()">新建课程</el-button></div>
          <el-table :data="courses" style="width:100%">
            <el-table-column prop="id" label="课程 ID" width="90" /><el-table-column prop="title" label="课程" min-width="175" />
            <el-table-column prop="category" label="分类" width="120" /><el-table-column prop="summary" label="摘要" min-width="170" />
            <el-table-column label="操作" width="100"><template #default="{row}"><el-button link type="primary" @click="openCourse(row)">编辑</el-button></template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>
    <el-dialog v-model="courseDialog" :title="editing ? '编辑课程' : '新建课程'" width="min(570px, 94vw)">
      <el-form label-position="top" @submit.prevent="saveCourse">
        <el-form-item label="课程名称"><el-input v-model="course.title" maxlength="100" /></el-form-item>
        <el-form-item label="分类"><el-input v-model="course.category" maxlength="40" /></el-form-item>
        <el-form-item label="摘要"><el-input v-model="course.summary" type="textarea" :rows="2" maxlength="500" /></el-form-item>
        <el-form-item label="课程讲义"><el-input v-model="course.lesson" type="textarea" :rows="6" maxlength="10000"
          placeholder="可用 ## 小节标题 分段，学员解锁后可以阅读及下载。" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="courseDialog = false">取消</el-button><el-button type="primary" :loading="busy" @click="saveCourse">保存课程</el-button></template>
    </el-dialog>
    <el-dialog v-model="activityDialog" title="发布课券活动" width="min(530px, 94vw)">
      <el-form label-position="top" @submit.prevent="saveActivity">
        <el-form-item label="课程"><el-select v-model="activity.courseId"><el-option v-for="row in courses" :key="row.id" :label="row.title" :value="row.id" /></el-select></el-form-item>
        <el-form-item label="活动名称"><el-input v-model="activity.title" maxlength="100" /></el-form-item>
        <el-form-item label="发券数量"><el-input-number v-model="activity.stock" :min="1" :max="1000000" /></el-form-item>
        <el-form-item label="领取开始（北京时间）"><input v-model="activity.startsAt" class="date-input" type="datetime-local"></el-form-item>
        <el-form-item label="领取截止（北京时间）"><input v-model="activity.endsAt" class="date-input" type="datetime-local"></el-form-item>
        <el-form-item label="核销截止（北京时间）"><input v-model="activity.redeemBy" class="date-input" type="datetime-local"></el-form-item>
      </el-form>
      <template #footer><el-button @click="activityDialog = false">取消</el-button><el-button type="primary" :loading="busy" @click="saveActivity">发布活动</el-button></template>
    </el-dialog>
  </div>
</template>
