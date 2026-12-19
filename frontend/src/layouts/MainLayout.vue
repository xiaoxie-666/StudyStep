<script setup lang="ts">
import { computed } from 'vue';
import { useRouter } from 'vue-router';
import { Collection, Document, EditPen, Grid, House, Reading, Tickets, TrendCharts, User } from '@element-plus/icons-vue';
import { useAuthStore } from '../stores/auth';

const auth = useAuthStore();
const router = useRouter();
const student = computed(() => auth.user?.role === 'STUDENT');
const links = computed(() => student.value ? [
  { to: '/courses', label: '课程广场', icon: House },
  { to: '/my-courses', label: '我的课程', icon: Reading },
  { to: '/my-coupons', label: '我的课券', icon: Tickets },
  { to: '/candidate', label: '在线考试', icon: EditPen },
  { to: '/results', label: '我的成绩', icon: TrendCharts },
] : [
  { to: '/dashboard', label: '数据总览', icon: Grid },
  { to: '/learning-admin', label: '课程运营', icon: Reading },
  { to: '/questions', label: '题库管理', icon: Collection },
  { to: '/exams', label: '考试管理', icon: Document },
  { to: '/grading', label: '人工阅卷', icon: EditPen },
  { to: '/statistics', label: '成绩统计', icon: TrendCharts },
  ...(auth.user?.role === 'ADMIN' ? [{ to: '/users', label: '用户管理', icon: User }] : []),
]);
function logout() {
  auth.logout();
  void router.replace('/login');
}
</script>

<template>
  <div class="shell">
    <aside class="sidebar">
      <RouterLink class="app-wordmark" :to="student ? '/courses' : '/dashboard'">
        <img alt="" src="/studystep.svg" width="36" height="36" />
        <span>研阶 <small>StudyStep</small></span>
      </RouterLink>
      <nav :aria-label="student ? '学员导航' : '管理导航'">
        <RouterLink v-for="link in links" :key="link.to" :to="link.to" :aria-label="link.label" :title="link.label">
          <el-icon><component :is="link.icon" /></el-icon><span>{{ link.label }}</span>
        </RouterLink>
      </nav>
    </aside>
    <div class="main-area">
      <header class="topbar">
        <span class="workspace-label">{{ student ? '学习空间' : '教学工作台' }}</span>
        <div class="user-info"><span>{{ auth.user?.displayName }}</span><el-button size="small" @click="logout">退出</el-button></div>
      </header>
      <router-view />
    </div>
  </div>
</template>
