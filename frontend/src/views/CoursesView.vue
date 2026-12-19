<script setup lang="ts">
import { ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ArrowRight, Reading } from '@element-plus/icons-vue';
import { learning, type Course } from '../api/learning';

const route = useRoute();
const courses = ref<Course[]>([]);
const loading = ref(true);
const error = ref(false);
let revision = 0;
async function load() {
  const request = ++revision;
  loading.value = true;
  error.value = false;
  try {
    const result = await learning.list(route.path === '/my-courses');
    if (request === revision) courses.value = result;
  } catch {
    if (request === revision) error.value = true;
  } finally {
    if (request === revision) loading.value = false;
  }
}
watch(() => route.path, load, { immediate: true });
</script>

<template>
  <div class="page learning-page">
    <header class="learning-heading">
      <h1>{{ route.path === '/my-courses' ? '我的课程' : '课程广场' }}</h1>
      <p>{{ route.path === '/my-courses' ? '继续学习已解锁的课程。' : '选择感兴趣的课程，领取限量体验券。' }}</p>
    </header>
    <el-skeleton :loading="loading" animated :rows="5">
      <el-result v-if="error" icon="warning" title="课程加载失败">
        <template #extra><el-button @click="load">重试</el-button></template>
      </el-result>
      <div v-else-if="courses.length" class="course-grid">
        <RouterLink v-for="(course, index) in courses" :key="course.id" :to="`/courses/${course.id}`"
                    class="course-card" :class="{ 'course-card--sage': index % 2 === 1 }">
          <div class="course-cover"><el-icon><Reading /></el-icon><span>{{ course.category }}</span></div>
          <div class="course-card-body">
            <h2>{{ course.title }}</h2><p>{{ course.summary }}</p>
            <span class="text-action">查看课程 <el-icon><ArrowRight /></el-icon></span>
          </div>
        </RouterLink>
      </div>
      <el-empty v-else description="暂无已解锁的课程"><RouterLink to="/courses">前往课程广场</RouterLink></el-empty>
    </el-skeleton>
  </div>
</template>
