<template>
  <animated-background>
    <div class="is-login auth-card medical-auth">
      <h3 class="title">云链·医问</h3>
      <p v-if="demoMode" class="demo-hint">在线演示环境 · 仅开放预置演示账号，已关闭自助注册</p>
      <div v-if="demoMode" class="demo-accounts">
        <span><b>患者</b> demo_patient / DemoPatient@2026</span>
        <span><b>医生</b> demo_doctor / DemoDoctor@2026</span>
        <span><b>管理员</b> demo_admin / DemoAdmin@2026</span>
      </div>
      <!-- 使用 ref 获取表单实例 -->
      <el-form ref="formRef" :model="loginItem" :rules="rules" label-position="top" class="login-form" @submit.prevent="onLogin">
        <el-form-item label="用户名称" prop="name">
          <el-input id="name" v-model.trim="loginItem.name" type="text" placeholder="请输入用户名称" autocomplete="off"></el-input>
        </el-form-item>

        <el-form-item label="登录密码" prop="password">
          <el-input
            id="password"
            v-model.trim="loginItem.password"
            type="password"
            class="form-control"
            placeholder="请输入登录密码"
            autocomplete="off"
          ></el-input>
        </el-form-item>

        <el-form-item v-if="captchaEnabled" label="验证码" prop="code">
          <div class="captcha-row">
            <el-input
              id="code"
              v-model.trim="loginItem.code"
              type="text"
              class="form-control"
              placeholder="请输入验证码"
              autocomplete="off"
              @keyup.enter="onLogin"
            ></el-input>
            <img :src="codeUrl" alt="验证码" title="点击刷新验证码" class="captcha-image" @click="refreshCaptcha" />
          </div>
        </el-form-item>

        <el-form-item label="用户类型" prop="userType">
          <el-radio-group v-model="loginItem.userType">
            <el-radio value="1">病人</el-radio>
            <el-radio value="2">医生</el-radio>
            <el-radio value="3">管理员</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <!-- 登录按钮 -->
      <div class="form-group">
        <!-- 点击时触发表单验证 -->
        <el-button
          type="primary"
          class="login-btn"
          :loading="loading"
          @click.stop="onLogin"
        >
          登录
        </el-button>
        <el-button
          class="reset-btn"
          plain
          @click.stop="clearLogin"
        >
          重置
        </el-button>
      </div>
      <div class="check">
        <template v-if="!demoMode">
          <p><router-link to="/register" class="register-link">立即注册</router-link></p>
          <p><router-link to="/forgot-password" class="forgot-password">忘记密码？</router-link></p>
        </template>
      </div>
    </div>
  </animated-background>
</template>

<script setup lang="ts">
import { reactive, ref } from "vue";
import type { FormInstance } from "element-plus"; // 引入FormInstance类型
import { ElMessage } from "element-plus";
import router from "@/router";
import { login } from "../api/medical"; // 导入登录API函数
import { getCodeImg } from "../api/login"; // 图形验证码：认证链恢复后登录必须带 code+uuid
import { setToken } from "../utils/auth"; // 会话 token 统一由后端签发
import AnimatedBackground from "../components/AnimatedBackground.vue";

// 响应式对象，存储登录信息
// 在线演示构建（vite build --mode online-demo）不展示注册/找回密码入口，仅展示预置演示账号。
const demoMode = import.meta.env.VITE_ONLINE_DEMO === "true";

const loginItem = reactive({
  name: "",
  password: "",
  userType: "1", // 默认为病人登录
  code: "",
  uuid: "",
});

// 表单验证规则
const rules = {
  name: [{ required: true, message: "请输入用户名称", trigger: "blur" }],
  password: [
    { required: true, message: "请输入登录密码", trigger: "blur" },
    // 与后端 UserConstants.PASSWORD_MIN_LENGTH / PASSWORD_MAX_LENGTH（5 / 32）保持一致；
    // 前端一旦比后端更严，演示种子账号（15 位密码）会被表单直接拦下。
    // 与后端 UserConstants.PASSWORD_MIN_LENGTH / PASSWORD_MAX_LENGTH（5 / 32）保持一致；
    // 前端一旦比后端更严，演示种子账号（15 位密码）会被表单直接拦下。
    { min: 5, max: 32, message: "密码长度应在 5 到 32 个字符之间", trigger: "blur" },
  ],
  userType: [{ required: true, message: "请选择用户类型", trigger: "change" }],
  code: [] as any[], // 验证码关闭时不能成为必填项，由 refreshCaptcha 动态维护
};

// 图形验证码：后端 /captchaImage 下发 uuid + base64 图片
const captchaEnabled = ref(true);
const codeUrl = ref("");
const refreshCaptcha = () => {
  getCodeImg()
    .then((res: any) => {
      captchaEnabled.value = res.captchaEnabled === undefined ? true : res.captchaEnabled;
      if (captchaEnabled.value) {
        codeUrl.value = "data:image/gif;base64," + res.img;
        loginItem.uuid = res.uuid;
      }
      // 验证码关闭时清空必填规则，避免隐藏字段卡住表单校验
      rules.code = captchaEnabled.value ? [{ required: true, message: "请输入验证码", trigger: "blur" }] : [];
    })
    .catch(() => {
      // 验证码拉取失败不阻断页面，提交时后端会给出明确错误
      console.warn("验证码加载失败");
      if (captchaEnabled.value) {
        rules.code = [{ required: true, message: "请输入验证码", trigger: "blur" }];
      }
    });
};
refreshCaptcha();

// 使用ref创建表单实例
const formRef = ref<FormInstance | null>(null);

// loading状态
const loading = ref(false);

// 登录逻辑
const onLogin = () => {
  // 获取表单实例
  if (!formRef.value) {
    console.log("formRef is null");
    return; // 确保formRef有效
  }

  // 执行表单验证
  formRef.value.validate((valid) => {
    if (!valid) {
      console.log("表单验证失败");
      return;
    }
    loading.value = true;

    // 身份声明来自后端已认证主体；前端不做任何身份推断
    login(loginItem.name, parseInt(loginItem.userType), loginItem.password, loginItem.code, loginItem.uuid)
      .then((res: any) => {
        console.log("登录响应:", res);
        // 会话以服务端签发的 token 为准；缺 token 说明登录状态未建立，不能放行
        if (!res.token || !res.sysUserId) {
          ElMessage.error(res.msg || "登录状态建立失败，请联系管理员");
          return;
        }

        setToken(res.token);
        // 认证主体标识（sys_user）：后端判权一律从 token 解析，此处仅用于展示与缓存
        localStorage.setItem("sysUserId", String(res.sysUserId));
        // 兼容字段：旧页面用它对照 legacy 医疗档案编号（info id），不参与任何判权
        localStorage.setItem("userId", String(res.legacyMedicalUserId ?? ""));
        localStorage.setItem("name", res.displayName || res.username || "");
        localStorage.setItem("accountAddress", "");
        localStorage.setItem("medicalRole", res.medicalRole || res.medicalUserType || "");

        // 根据用户类型跳转：1 患者 / 2 医生 / 3 管理员
        // 管理员进管理台（/admin），不再被送进患者端。
        if (loginItem.userType === "3") {
          localStorage.setItem("userType", "3");
          router.push("/admin");
        } else if (loginItem.userType === "2") {
          localStorage.setItem("userType", "2");
          router.push("/doctor");
        } else {
          localStorage.setItem("userType", "1");
          router.push("/patient");
        }
        ElMessage.success("登录成功");
      })
      .catch((error: any) => {
        console.error("登录错误:", error);
        // 具体原因由响应拦截器统一提示（验证码错误、密码错误、身份不匹配等）
        refreshCaptcha();
      })
      .finally(() => {
        loading.value = false;
      });
  });
};

// 重置登录信息
const clearLogin = () => {
  loginItem.name = "";
  loginItem.password = "";
  loginItem.userType = "1";
  loginItem.code = "";
  refreshCaptcha();
};
</script>

<style scoped>
/* Auth surface styles are shared in assets/styles/medical-tokens.css. */
</style>
