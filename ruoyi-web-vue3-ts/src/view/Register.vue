<template>
  <animated-background>
    <div class="is-register auth-card auth-card--register medical-auth">
      <h3 class="title">云链·医问</h3>
      <el-form ref="formRef" :model="registerItem" :rules="rules" label-position="top" class="register-form" @submit.prevent="onRegister">
        <el-form-item label="邮箱" prop="email">
          <el-input
            id="email"
            v-model.trim="registerItem.email"
            type="email"
            class="form-control"
            placeholder="请输入邮箱"
            maxlength="50"
            autocomplete="off"
            @blur="handleEmailBlur"
          ></el-input>
        </el-form-item>
        <el-form-item label="验证码" prop="inputCode">
          <div class="verification-code-container">
            <el-input
              id="verification-code"
              v-model.trim="registerItem.inputCode"
              type="text"
              class="form-control"
              placeholder="请输入验证码"
              autocomplete="off"
            ></el-input>
            <el-button :loading="codeSending" @click="getVerificationCode">发送验证码</el-button>
          </div>
        </el-form-item>
        <el-form-item label="注册名称" prop="name">
          <el-input id="name" v-model.trim="registerItem.name" type="text" placeholder="请输入注册名称" autocomplete="off"></el-input>
        </el-form-item>
        <el-form-item label="注册密码" prop="password">
          <el-input
            id="password"
            v-model.trim="registerItem.password"
            type="password"
            class="form-control"
            placeholder="请输入注册密码"
            autocomplete="off"
          ></el-input>
        </el-form-item>
        <el-form-item label="年龄" prop="age">
          <el-input-number v-model="registerItem.age" :min="1" :max="100" />
        </el-form-item>
        <el-form-item label="性别" prop="gender">
          <el-radio-group v-model="sex">
            <el-radio :value="1">男</el-radio>
            <el-radio :value="2">女</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="用户类型" prop="userType">
          <el-radio-group v-model="registerItem.userType">
            <el-radio :value="1">患者</el-radio>
            <el-radio :value="2">医生</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <div class="form-group">
        <el-button
          type="primary"
          class="register-btn"
          :loading="loading"
          @click="onRegister"
        >
          注册
        </el-button>
        <el-button
          class="reset-btn"
          plain
          @click="clearRegister"
        >
          重置
        </el-button>
      </div>
      <div class="login-link">
        <p>
          已有账号？
          <router-link to="/login">点击登录</router-link>
        </p>
      </div>
    </div>
  </animated-background>
</template>

<script setup lang="ts">
import { reactive, ref } from "vue";
import type { FormInstance } from "element-plus";
import router from "../router";
import { register, sendCode } from "../api/medical"; // 导入具体的API函数
import { ElMessage } from "element-plus";
import AnimatedBackground from "../components/AnimatedBackground.vue";

const formRef = ref<FormInstance | null>(null);
const sex = ref(1);
const loading = ref(false);

const rules = {
  name: [
    { required: true, message: "请输入用户名", trigger: "blur" },
    { min: 1, max: 10, message: "用户名长度应在3到10个字符之间", trigger: "blur" },
  ],
  password: [
    { required: true, message: "请输入密码", trigger: "blur" },
    { min: 8, max: 32, message: "密码长度应在8到32个字符之间", trigger: "blur" },
    { pattern: /^(?=.*[A-Za-z])(?=.*\d).+$/, message: "密码必须同时包含字母和数字", trigger: "blur" },
  ],
  age: [{ required: true, message: "请输入年龄", trigger: "blur" }],
  userType: [{ required: true, message: "请选择用户类型", trigger: "change" }],
  email: [
    { required: true, message: "请输入邮箱", trigger: "blur" },
    { type: "email", message: "请输入正确的邮箱地址", trigger: "blur" },
    { max: 50, message: "邮箱长度不能超过50个字符", trigger: "blur" },
  ],
  inputCode: [{ required: true, message: "请输入验证码", trigger: "blur" }],
};

const registerItem = reactive({
  password: "",
  gender: "男",
  age: 0,
  name: "",
  userType: 1, // 默认选择患者
  email: "",
  inputCode: "",
});

const codeSending = ref(false);

const handleEmailBlur = () => {
  // 当邮箱输入完毕并且格式正确时，自动获取验证码
  if (registerItem.email && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(registerItem.email)) {
    getVerificationCode();
  }
};

// 重命名函数，更符合当前功能
const getVerificationCode = () => {
  if (!registerItem.email) {
    ElMessage.warning("请先输入邮箱");
    return;
  }

  codeSending.value = true;

  // 调用后端API发送验证码
  sendCode(registerItem.email)
    .then((res: any) => {
      if (res.code == 200) {
        // 验证码只通过邮箱送达，前端不再持有明文（CODE-01）
        ElMessage.success(res.msg || "验证码已发送，请查收邮箱");
      } else {
        ElMessage.error(res.msg || "验证码发送失败");
      }
      codeSending.value = false;
    })
    .catch((error: any) => {
      console.log(error);
      codeSending.value = false;
    });
};

const onRegister = () => {
  if (sex.value == 1) registerItem.gender = "男";
  else registerItem.gender = "女";

  if (!formRef.value) {
    console.log("formRef is null");
    return;
  }
  formRef.value.validate((valid) => {
    if (valid) {
      loading.value = true;
      // 验证码交给服务端校验：前端本地比对等于没有校验
      register(registerItem.name, registerItem.gender, registerItem.age, registerItem.password, registerItem.userType, registerItem.email, registerItem.inputCode)
        .then((res: any) => {
          setTimeout(() => {
            if (res.code == 200) {
              alert("注册成功!");
              router.push("/login");
            } else {
              alert(res.msg);
            }
            loading.value = false;
          }, 1000);
        })
        .catch((error: any) => {
          console.log(error);
          loading.value = false;
        });
    }
  });
};

const clearRegister = () => {
  (registerItem.name = ""),
    (registerItem.gender = "男"),
    (registerItem.age = 0),
    (registerItem.password = ""),
    (registerItem.userType = 1),
    (registerItem.email = ""),
    (registerItem.inputCode = "");
};
</script>

<style scoped>
/* Auth surface styles are shared in assets/styles/medical-tokens.css. */
</style>
