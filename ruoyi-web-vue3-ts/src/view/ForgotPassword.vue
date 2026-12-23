<template>
  <animated-background>
    <div class="forgot-password medical-auth">
      <div class="is-forgot-password auth-card auth-card--register">
        <h3 class="title">云链·医问</h3>
        <h4 class="subtitle">忘记密码</h4>
        <el-form ref="formRef" :model="forgotPasswordItem" :rules="rules" label-position="top" class="forgot-password-form" @submit.prevent="onSubmit">
          <el-form-item label="用户名" prop="userName">
            <el-input
              id="userName"
              v-model.trim="forgotPasswordItem.userName"
              type="text"
              class="form-control"
              placeholder="请输入用户名"
              autocomplete="off"
            ></el-input>
          </el-form-item>
          <el-form-item label="用户类型" prop="userType">
            <el-radio-group v-model="forgotPasswordItem.userType">
              <el-radio :value="1">患者</el-radio>
              <el-radio :value="2">医生</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="邮箱" prop="email">
            <el-input
              id="email"
              v-model.trim="forgotPasswordItem.email"
              type="email"
              class="form-control"
              placeholder="请输入邮箱"
              autocomplete="off"
              @blur="handleEmailBlur"
            ></el-input>
          </el-form-item>
          <el-form-item label="验证码" prop="inputCode">
            <div class="verification-code-container">
              <el-input
                id="verification-code"
                v-model.trim="forgotPasswordItem.inputCode"
                type="text"
                class="form-control"
                placeholder="请输入验证码"
                autocomplete="off"
              ></el-input>
            </div>
          </el-form-item>
          <el-form-item label="新密码" prop="password">
            <el-input
              id="password"
              v-model.trim="forgotPasswordItem.password"
              type="password"
              class="form-control"
              placeholder="请输入新密码"
              autocomplete="off"
            ></el-input>
          </el-form-item>
          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input
              id="confirmPassword"
              v-model.trim="forgotPasswordItem.confirmPassword"
              type="password"
              class="form-control"
              placeholder="请确认新密码"
              autocomplete="off"
            ></el-input>
          </el-form-item>
        </el-form>
        <div class="form-group">
          <el-button
            type="primary"
            class="submit-btn"
            :loading="loading"
            @click="onSubmit"
          >
            重置密码
          </el-button>
          <el-button
            class="reset-btn"
            plain
            @click="clearForm"
          >
            重置
          </el-button>
        </div>
        <div class="login-link">
          <p>
            想起密码？
            <router-link to="/login">点击登录</router-link>
          </p>
        </div>
      </div>
    </div>
  </animated-background>
</template>

<script setup lang="ts">
import { reactive, ref } from "vue";
import type { FormInstance, FormRules } from "element-plus";
import router from "../router";
import { sendCode, forgetPassword } from "../api/medical"; // 导入具体的API函数
import { ElMessage } from "element-plus";
import AnimatedBackground from "../components/AnimatedBackground.vue";

const formRef = ref<FormInstance | null>(null);
const loading = ref(false);
const codeSending = ref(false);
const codeButtonText = ref("发送验证码");
// 添加验证码图片URL
const verificationImageUrl = ref("");

// 表单验证规则
const validatePass2 = (rule: any, value: any, callback: any) => {
  if (value === "") {
    callback(new Error("请再次输入密码"));
  } else if (value !== forgotPasswordItem.password) {
    callback(new Error("两次输入密码不一致!"));
  } else {
    callback();
  }
};

const rules = reactive<FormRules>({
  userName: [
    { required: true, message: "请输入用户名", trigger: "blur" },
    { min: 1, max: 10, message: "用户名长度应在1到10个字符之间", trigger: "blur" },
  ],
  password: [
    { required: true, message: "请输入新密码", trigger: "blur" },
    { min: 6, max: 12, message: "密码长度应在6到12个字符之间", trigger: "blur" },
  ],
  confirmPassword: [
    { required: true, message: "请确认新密码", trigger: "blur" },
    { validator: validatePass2, trigger: "blur" },
  ],
  userType: [{ required: true, message: "请选择用户类型", trigger: "change" }],
  email: [
    { required: true, message: "请输入邮箱", trigger: "blur" },
    { type: "email", message: "请输入正确的邮箱地址", trigger: "blur" },
  ],
  inputCode: [{ required: true, message: "请输入验证码", trigger: "blur" }],
});

const forgotPasswordItem = reactive({
  userName: "",
  password: "",
  confirmPassword: "",
  userType: 1, // 默认选择患者
  email: "",
  code: "",
  inputCode: "",
});

// 生成验证码图片的函数
const generateVerificationCodeImage = (code: string) => {
  // 创建Canvas元素
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");

  // 设置Canvas大小
  canvas.width = 120;
  canvas.height = 40;

  if (ctx) {
    // 设置背景色
    ctx.fillStyle = "#f0f2f5";
    ctx.fillRect(0, 0, canvas.width, canvas.height);

    // 绘制干扰线
    for (let i = 0; i < 3; i++) {
      ctx.strokeStyle = `rgb(${Math.floor(Math.random() * 200)}, ${Math.floor(Math.random() * 200)}, ${Math.floor(Math.random() * 200)})`;
      ctx.beginPath();
      ctx.moveTo(Math.random() * canvas.width, Math.random() * canvas.height);
      ctx.lineTo(Math.random() * canvas.width, Math.random() * canvas.height);
      ctx.stroke();
    }

    // 绘制干扰点
    for (let i = 0; i < 30; i++) {
      ctx.fillStyle = `rgb(${Math.floor(Math.random() * 200)}, ${Math.floor(Math.random() * 200)}, ${Math.floor(Math.random() * 200)})`;
      ctx.beginPath();
      ctx.arc(Math.random() * canvas.width, Math.random() * canvas.height, 1, 0, 2 * Math.PI);
      ctx.fill();
    }

    // 绘制验证码文字
    ctx.fillStyle = "#4a9e5c";
    ctx.font = "bold 24px Arial";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(code, canvas.width / 2, canvas.height / 2);

    // 返回Canvas数据URL
    return canvas.toDataURL("image/png");
  }

  return "";
};

// 当邮箱输入完毕时自动获取验证码
const handleEmailBlur = () => {
  // 当邮箱输入完毕并且格式正确时，自动获取验证码
  if (forgotPasswordItem.email && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(forgotPasswordItem.email)) {
    getVerificationCode();
  }
};

// 获取验证码函数
const getVerificationCode = () => {
  if (!forgotPasswordItem.email) {
    ElMessage.warning("请先输入邮箱");
    return;
  }

  codeSending.value = true;

  // 调用后端API发送验证码：验证码只发到邮箱，响应体不再回传（CODE-01）
  sendCode(forgotPasswordItem.email)
    .then((res: any) => {
      if (res.code == 200) {
        ElMessage.success(res.msg || "验证码已发送，请查收邮箱");
      } else {
        ElMessage.error(res.msg || "验证码发送失败");
      }
      codeSending.value = false;
    })
    .catch((error: any) => {
      console.log(error);
      ElMessage.error("验证码发送失败，请稍后再试");
      codeSending.value = false;
    });
};

// 刷新验证码
const refreshVerificationCode = () => {
  getVerificationCode();
};

const onSubmit = () => {
  if (!formRef.value) {
    console.log("formRef is null");
    return;
  }

  formRef.value.validate((valid) => {
    if (valid) {
      loading.value = true;
      // 验证码由后端校验（一次性、5 次失败作废），前端不再做本地比对
      forgetPassword(forgotPasswordItem.userName, forgotPasswordItem.userType, forgotPasswordItem.inputCode, forgotPasswordItem.password)
        .then((res: any) => {
          if (res.code == 200) {
            ElMessage.success("密码重置成功!");
            router.push("/login");
          } else {
            ElMessage.error(res.msg || "密码重置失败");
          }
          loading.value = false;
        })
        .catch((error: any) => {
          console.log(error);
          ElMessage.error("密码重置失败，请稍后再试");
          loading.value = false;
        });
    }
  });
};

const clearForm = () => {
  forgotPasswordItem.userName = "";
  forgotPasswordItem.password = "";
  forgotPasswordItem.confirmPassword = "";
  forgotPasswordItem.userType = 1;
  forgotPasswordItem.email = "";
  forgotPasswordItem.inputCode = "";
  forgotPasswordItem.code = "";
};
</script>

<style scoped>
/* Auth surface styles are shared in assets/styles/medical-tokens.css. */
</style>
