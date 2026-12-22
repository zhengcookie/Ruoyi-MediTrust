import { createRouter, createWebHistory } from "vue-router";
import constantRoutes from "./constantRoutes";
import { getToken } from "@/utils/auth";
import { getUserDetails } from "@/api/medical";

// 创建 Vue Router 实例
const router = createRouter({
  history: createWebHistory("/"), // 使用固定的base路径
  routes: constantRoutes,
});

// 会话守卫：患者/医生工作台与管理台都必须有 token。
// 服务端仍然独立鉴权，这里只是避免未登录页面发出注定 401 的请求。
const AUTH_REQUIRED_PREFIXES = ["/patient", "/doctor", "/admin"];
// 在线演示构建关闭自助注册与找回密码：即使直接输入 URL 也回到登录页。
const DEMO_MODE = import.meta.env.VITE_ONLINE_DEMO === "true";

// 管理台额外要求医疗角色为 admin。前端这一层只是「别让明显不该进来的人进来」，
// 真正的权限判定在服务端（BlockController 的 @ss.hasRole('admin') 等）。
const ADMIN_PREFIX = "/admin";
const ADMIN_MEDICAL_ROLE = "admin";

// 同一 token 只向服务端核验一次身份，避免每次导航都多打一次 /getInfo
let verifiedToken = "";
let verifiedAdmin = false;

/**
 * 判定当前会话能否进入管理台。
 *
 * 以服务端 /getInfo 返回的 medicalRole 为准，不把 localStorage 当权限依据
 * （它可以被随手改掉）。localStorage 只在后端没回 medicalRole 时做兜底，
 * 且只用于「服务端说不是 admin」之后的补充判断。
 */
async function isAdminSession(): Promise<boolean> {
  const token = getToken();
  if (!token) {
    return false;
  }
  if (verifiedToken === token) {
    return verifiedAdmin;
  }
  try {
    const res = await getUserDetails();
    const role = res.medicalRole || localStorage.getItem("medicalRole") || "";
    if (res.medicalRole) {
      localStorage.setItem("medicalRole", res.medicalRole);
    }
    verifiedToken = token;
    verifiedAdmin = role === ADMIN_MEDICAL_ROLE;
    return verifiedAdmin;
  } catch (error) {
    // 核验失败（token 失效、网络异常）一律不放行；这里不清 token，
    // 避免一次网络抖动就把管理员的会话删掉——失效的 token 会在下一次
    // 请求上被后端的 401 分支清理。
    verifiedToken = "";
    verifiedAdmin = false;
    return false;
  }
}

router.beforeEach(async (to: any, _from: any, next: any) => {
  if (DEMO_MODE && (to.path === "/register" || to.path === "/forgot-password")) {
    next("/login");
    return;
  }
  const needAuth = AUTH_REQUIRED_PREFIXES.some((prefix) => to.path.startsWith(prefix));
  if (needAuth && !getToken()) {
    next("/login");
    return;
  }
  if (to.path.startsWith(ADMIN_PREFIX)) {
    const allowed = await isAdminSession();
    if (!allowed) {
      // 已登录的患者/医生进 /admin 是「没权限」，不是「没登录」：
      // 送去登录页只会让人以为会话丢了，还会把有效 token 绕一圈。
      // 票 #19 允许回登录页或首页，这里选首页（未登录的情况在上面已被拦下）。
      next(getToken() ? "/" : "/login");
      return;
    }
  }
  next();
});

export default router;
