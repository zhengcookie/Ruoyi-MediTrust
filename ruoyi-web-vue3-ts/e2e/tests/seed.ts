import { request as playwrightRequest, type APIRequestContext } from "@playwright/test";

const API = "/dev-api";

async function login(api: APIRequestContext, userName: string, userType: 1 | 2) {
  const res = await api.post(API + "/login?userName=" + userName + "&userType=" + userType + "&password=Test123456");
  const body = await res.json();
  if (body.code !== 200 || !body.token) {
    throw new Error("登录失败: " + JSON.stringify(body));
  }
  return body.token as string;
}

async function post(api: APIRequestContext, token: string, url: string, data?: unknown) {
  const res = await api.post(API + url, {
    headers: { Authorization: "Bearer " + token },
    data,
  });
  const body = await res.json();
  if (body.code !== 200) {
    throw new Error(url + " 失败: " + JSON.stringify(body));
  }
  return body;
}

/**
 * 通过接口准备一条「已完成、未签署」的病历：
 * 患者挂号 -> 医生写病历 -> 医生完成病历。
 * 签署/上链/验真这三步留给浏览器里的界面操作，那才是这次要验证的行为。
 */
export async function seedCompletedRecord(): Promise<number> {
  const api = await playwrightRequest.newContext({ baseURL: "http://localhost:5173" });
  try {
    const patientToken = await login(api, "zheng", 1);
    const appointment = await post(api, patientToken, "/createAppointment", {
      doctorName: "testdoc",
      hospitalName: "MediTrust 测试医院",
      department: "内科",
      remark: "e2e 自动准备",
    });

    const doctorToken = await login(api, "testdoc", 2);
    const record = await post(api, doctorToken, "/createMedicalRecord", {
      appointmentId: appointment.appointmentId,
      registrationInfo: "门诊",
      pastMedicalHistory: "无",
      currentMedicalHistory: "咳嗽三天，无发热",
    });
    await post(api, doctorToken, "/completeMedicalRecord?recordId=" + record.recordId);
    return record.recordId as number;
  } finally {
    await api.dispose();
  }
}

/** 准备一条已经签署并上链存证的病历，用来验证「别人能验真」。 */
export async function seedEvidencedRecord(): Promise<number> {
  const recordId = await seedCompletedRecord();
  const api = await playwrightRequest.newContext({ baseURL: "http://localhost:5173" });
  try {
    const doctorToken = await login(api, "testdoc", 2);
    await post(api, doctorToken, "/signMedicalRecord?recordId=" + recordId);
    await post(api, doctorToken, "/evidenceMedicalRecord?recordId=" + recordId);
    return recordId;
  } finally {
    await api.dispose();
  }
}
