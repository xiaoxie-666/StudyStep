import http from './http';

export interface Course { id: number; title: string; category: string; summary: string }
export interface Activity {
  id: number; courseId: number; title: string; courseTitle: string; status: string;
  stockTotal: number; stockLeft: number; pending: number; issued: number;
  startsAt: string; endsAt: string; redeemBy: string; serverTime: string;
}
export interface Detail { course: Course; unlocked: boolean; lesson: string | null; activities: Activity[] }
export interface Claim { id: number; activityId: number; status: 'PENDING' | 'ISSUED'; createdAt: string; issuedAt: string | null }
export interface Coupon { id: number; courseId: number; courseTitle: string; status: 'UNUSED' | 'REDEEMED' | 'EXPIRED'; expiresAt: string }
export interface CourseInput { title: string; category: string; summary: string; lesson: string }
export interface ActivityInput { courseId: number | undefined; title: string; stock: number; startsAt: string; endsAt: string; redeemBy: string }
export interface CourseExam { id: number; title: string; description: string; durationMinutes: number; questionCount: number }
export const venueTime = (value: string) => Date.parse(value.replace(' ', 'T') + '+08:00');

export const learning = {
  list: (mine: boolean) => http.get<unknown, Course[]>('/courses', { params: { mine } }),
  detail: (id: number) => http.get<unknown, Detail>(`/courses/${id}`),
  exams: (id: number) => http.get<unknown, CourseExam[]>(`/candidate/courses/${id}/exams`),
  claim: (id: number) => http.post<unknown, Claim>(`/coupon-activities/${id}/claims`),
  claimStatus: (id: number) => http.get<unknown, Claim | null>(`/coupon-activities/${id}/my-claim`),
  coupons: () => http.get<unknown, Coupon[]>('/my-coupons'),
  redeem: (id: number) => http.post<unknown, {courseId: number; unlocked: boolean}>(`/my-coupons/${id}/redeem`),
  adminCourses: () => http.get<unknown, Course[]>('/admin/learning/courses'),
  adminLesson: (id: number) => http.get<unknown, string>(`/admin/learning/courses/${id}/lesson`),
  saveCourse: (input: CourseInput, id?: number) => id
    ? http.put<unknown, Course>(`/admin/learning/courses/${id}`, input)
    : http.post<unknown, Course>('/admin/learning/courses', input),
  activities: () => http.get<unknown, Activity[]>('/admin/learning/activities'),
  createActivity: (input: ActivityInput) => http.post<unknown, Activity>('/admin/learning/activities', input),
  closeActivity: (id: number) => http.put(`/admin/learning/activities/${id}/close`),
};
